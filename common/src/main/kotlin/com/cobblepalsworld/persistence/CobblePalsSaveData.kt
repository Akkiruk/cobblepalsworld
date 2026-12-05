package com.cobblepalsworld.persistence

import com.cobblepalsworld.assignment.TagAssignmentManager
import com.cobblepalsworld.assignment.WorkerAssignmentMode
import com.cobblepalsworld.augment.AugmentSerializer
import com.cobblepalsworld.augment.AugmentSet
import com.cobblepalsworld.crew.CommandPostCrewBinding
import com.cobblepalsworld.crew.CommandPostCrewManager
import com.cobblepalsworld.crew.CommandPostCrewMember
import com.cobblepalsworld.inventory.InventoryManager
import com.cobblepalsworld.inventory.PokemonInventory
import com.cobblepalsworld.mastery.WorkMasteryManager
import com.cobblepalsworld.tag.BoundArea
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.TagSettings
import com.cobblepalsworld.tag.TagSettingsSerializer
import com.cobblepalsworld.tag.TagType
import com.cobblepalsworld.tag.filter.FilterSerializer
import net.minecraft.item.ItemStack
import net.minecraft.nbt.NbtCompound
import net.minecraft.nbt.NbtElement
import net.minecraft.nbt.NbtList
import net.minecraft.nbt.NbtString
import net.minecraft.registry.RegistryWrapper
import net.minecraft.server.MinecraftServer
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.world.PersistentState
import net.minecraft.world.World
import org.apache.logging.log4j.LogManager
import java.util.UUID

/**
 * The world file behind [CobblePalsStore]. Reading fills the store's tables; writing snapshots them.
 * Every section, and every entry within it, is guarded on both read and write, so one bad record
 * never costs the rest of the save.
 */
private val SAVE_LOGGER = LogManager.getLogger("cobblepalsworld/save")

private fun guarded(what: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        SAVE_LOGGER.error("Failed to save CobblePals World {}; the rest of the save is kept", what, e)
    }
}

private fun guardedRead(what: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        SAVE_LOGGER.warn("Failed to load CobblePals World {}", what, e)
    }
}

class CobblePalsSaveData private constructor(
    /** Raw compound of a save from a newer build. Written back untouched, never parsed. */
    private val preservedNewer: NbtCompound?
) : PersistentState() {

    constructor() : this(null)

    val isPreservingNewerSave: Boolean get() = preservedNewer != null

    override fun writeNbt(nbt: NbtCompound, registries: RegistryWrapper.WrapperLookup): NbtCompound {
        preservedNewer?.let { raw ->
            nbt.copyFrom(raw)
            return nbt
        }
        SaveMigrations.stamp(nbt)
        guarded("assignments") { nbt.put("Assignments", writeAssignments(registries)) }
        guarded("worker profiles") { nbt.put("WorkerProfiles", writeProfiles()) }
        guarded("cargo") { nbt.put("Inventories", writeInventories(registries)) }
        guarded("crews") { nbt.put("CommandPostCrews", writeCrews()) }
        guarded("mastery") { WorkMasteryManager.writeNbt(nbt) }
        guarded("pending returns") { nbt.put(PendingReturnCodec.LIST_KEY, PendingReturns.writeNbt()) }
        return nbt
    }

    // write
    private fun writeAssignments(registries: RegistryWrapper.WrapperLookup): NbtCompound {
        val out = NbtCompound()
        TagAssignmentManager.forEachRecord { uuid, tag, worksite, controller, profile ->
            guarded("assignment $uuid") {
                val tagNbt = NbtCompound()
                tagNbt.putString("Type", tag.type.id)
                tagNbt.put("Filter", FilterSerializer.toNbt(tag.filter, registries))
                tagNbt.put("Augments", AugmentSerializer.toNbt(tag.augments))
                tagNbt.put("Settings", TagSettingsSerializer.toNbt(tag.settings))
                tagNbt.putString("AssignmentMode", profile.mode.name)
                tagNbt.putBoolean("AllowFallback", profile.allowFallback)
                tag.boundPos?.let { putPos(tagNbt, "Bound", it) }
                tag.boundArea?.let { area ->
                    putPos(tagNbt, "AreaMin", area.min)
                    putPos(tagNbt, "AreaMax", area.max)
                }
                worksite?.let {
                    tagNbt.putString("WorksiteDimension", it.dimensionId)
                    putPos(tagNbt, "Worksite", it.pos)
                }
                controller?.let {
                    tagNbt.putString("ControllerDimension", it.dimensionId)
                    putPos(tagNbt, "Controller", it.pos)
                }
                out.put(uuid.toString(), tagNbt)
            }
        }
        return out
    }

    private fun writeProfiles(): NbtCompound {
        val out = NbtCompound()
        TagAssignmentManager.forEachCustomProfile { uuid, profile ->
            val profileNbt = NbtCompound()
            profileNbt.putString("Mode", profile.mode.name)
            profileNbt.putBoolean("AllowFallback", profile.allowFallback)
            out.put(uuid.toString(), profileNbt)
        }
        return out
    }

    private fun writeInventories(registries: RegistryWrapper.WrapperLookup): NbtCompound {
        val out = NbtCompound()
        InventoryManager.forEach { uuid, inventory ->
            guarded("cargo $uuid") {
                val invNbt = NbtCompound()
                invNbt.putInt("Size", inventory.size())
                val itemsNbt = NbtList()
                for (slot in 0 until inventory.size()) {
                    // Oversized stacks split into several entries for the same slot; load sends
                    // what does not fit back to the owner.
                    StackCodec.encodeGuarded(inventory.getStack(slot), registries).forEach { encoded ->
                        val slotNbt = NbtCompound()
                        slotNbt.putInt("Slot", slot)
                        slotNbt.put("Item", encoded)
                        itemsNbt.add(slotNbt)
                    }
                }
                invNbt.put("Items", itemsNbt)
                out.put(uuid.toString(), invNbt)
            }
        }
        return out
    }

    private fun writeCrews(): NbtList {
        val out = NbtList()
        CommandPostCrewManager.forEachPost { binding, members ->
            if (members.isEmpty()) return@forEachPost
            val postNbt = NbtCompound()
            postNbt.putString("Dimension", binding.dimensionId)
            postNbt.putInt("X", binding.pos.x)
            postNbt.putInt("Y", binding.pos.y)
            postNbt.putInt("Z", binding.pos.z)
            val idsNbt = NbtList()
            members.forEach { member ->
                val idNbt = NbtCompound()
                idNbt.putUuid("PokemonId", member.pokemonId)
                idNbt.putUuid("OwnerUuid", member.ownerUuid)
                idNbt.putString("SourceType", member.sourceType)
                idNbt.putInt("BoxIndex", member.boxIndex)
                idNbt.putInt("SlotIndex", member.slotIndex)
                idNbt.putString("DisplayName", member.displayName)
                idNbt.putString("Species", member.species)
                idNbt.putString("SpeciesIdentifier", member.speciesIdentifier)
                val aspectsNbt = NbtList()
                member.aspects.forEach { aspect -> aspectsNbt.add(NbtString.of(aspect)) }
                idNbt.put("Aspects", aspectsNbt)
                idNbt.putString("HeldItemId", member.heldItemId)
                idNbt.putInt("Level", member.level)
                idsNbt.add(idNbt)
            }
            postNbt.put("Pokemon", idsNbt)
            out.add(postNbt)
        }
        return out
    }

    companion object {
        private const val DATA_ID = "cobblepalsworld"

        private fun putPos(nbt: NbtCompound, prefix: String, pos: BlockPos) {
            nbt.putInt("${prefix}X", pos.x)
            nbt.putInt("${prefix}Y", pos.y)
            nbt.putInt("${prefix}Z", pos.z)
        }

        private fun getPos(nbt: NbtCompound, prefix: String): BlockPos =
            BlockPos(nbt.getInt("${prefix}X"), nbt.getInt("${prefix}Y"), nbt.getInt("${prefix}Z"))

        /** Returns a preserving instance for a save from a newer build, else null. Pure NBT. */
        internal fun preserveIfNewer(nbt: NbtCompound): CobblePalsSaveData? {
            if (!SaveMigrations.isNewerThanSupported(nbt)) return null
            SaveMigrations.upgrade(nbt) // logs the refusal, changes nothing
            return CobblePalsSaveData(nbt.copy())
        }

        /** What a preserving instance writes, for tests. */
        internal fun preservedCopy(data: CobblePalsSaveData): NbtCompound? = data.preservedNewer?.copy()

        fun fromNbt(nbt: NbtCompound, registries: RegistryWrapper.WrapperLookup): CobblePalsSaveData {
            preserveIfNewer(nbt)?.let { return it }

            SaveMigrations.upgrade(nbt)
            CobblePalsStore.resetWorldState(null)

            guardedRead("mastery") { WorkMasteryManager.readNbt(nbt) }
            guardedRead("crews") { readCrews(nbt) }
            guardedRead("assignments") { readAssignments(nbt, registries) }
            guardedRead("worker profiles") { readProfiles(nbt) }
            guardedRead("pending returns") {
                PendingReturns.readNbt(nbt.getList(PendingReturnCodec.LIST_KEY, NbtElement.COMPOUND_TYPE.toInt()))
            }
            guardedRead("cargo") { readInventories(nbt, registries) }
            return CobblePalsSaveData()
        }

        private fun readCrews(nbt: NbtCompound) {
            val crewsNbt = nbt.getList("CommandPostCrews", NbtElement.COMPOUND_TYPE.toInt())
            for (index in 0 until crewsNbt.size) {
                guardedRead("crew entry $index") {
                    val postNbt = crewsNbt.getCompound(index)
                    val binding = CommandPostCrewBinding(
                        dimensionId = postNbt.getString("Dimension"),
                        pos = BlockPos(postNbt.getInt("X"), postNbt.getInt("Y"), postNbt.getInt("Z"))
                    )
                    val idsNbt = postNbt.getList("Pokemon", NbtElement.COMPOUND_TYPE.toInt())
                    val members = (0 until idsNbt.size).mapNotNull { idIndex ->
                        val idNbt = idsNbt.getCompound(idIndex)
                        if (!idNbt.containsUuid("PokemonId") || !idNbt.containsUuid("OwnerUuid")) return@mapNotNull null
                        CommandPostCrewMember(
                            pokemonId = idNbt.getUuid("PokemonId"),
                            ownerUuid = idNbt.getUuid("OwnerUuid"),
                            binding = binding,
                            sourceType = idNbt.getString("SourceType"),
                            boxIndex = idNbt.getInt("BoxIndex"),
                            slotIndex = idNbt.getInt("SlotIndex"),
                            displayName = idNbt.getString("DisplayName"),
                            species = idNbt.getString("Species"),
                            speciesIdentifier = idNbt.getString("SpeciesIdentifier"),
                            aspects = idNbt.getList("Aspects", NbtElement.STRING_TYPE.toInt()).let { list -> (0 until list.size).map { list.getString(it) }.toSet() },
                            heldItemId = idNbt.getString("HeldItemId"),
                            level = idNbt.getInt("Level")
                        )
                    }
                    CommandPostCrewManager.load(members)
                }
            }
        }

        private fun readAssignments(nbt: NbtCompound, registries: RegistryWrapper.WrapperLookup) {
            val assignmentsNbt = nbt.getCompound("Assignments")
            for (key in assignmentsNbt.keys) {
                guardedRead("assignment $key") {
                    val uuid = UUID.fromString(key)
                    val tagNbt = assignmentsNbt.getCompound(key)
                    if (!tagNbt.contains("ControllerDimension")) {
                        // Manual assignments are retired; the card goes back to the owner.
                        stashManualCard(uuid, tagNbt)
                        return@guardedRead
                    }
                    val type = TagType.fromId(tagNbt.getString("Type")) ?: return@guardedRead
                    val tag = TagInstance(
                        type = type,
                        filter = FilterSerializer.fromNbt(tagNbt.getCompound("Filter"), registries),
                        boundPos = if (tagNbt.contains("BoundX")) getPos(tagNbt, "Bound") else null,
                        boundArea = if (tagNbt.contains("AreaMinX") && tagNbt.contains("AreaMaxX")) {
                            BoundArea(getPos(tagNbt, "AreaMin"), getPos(tagNbt, "AreaMax"))
                        } else null,
                        augments = if (tagNbt.contains("Augments")) AugmentSerializer.fromNbt(tagNbt.getCompound("Augments")) else AugmentSet.EMPTY,
                        settings = if (tagNbt.contains("Settings")) TagSettingsSerializer.fromNbt(tagNbt.getCompound("Settings")) else TagSettings.EMPTY
                    )
                    TagAssignmentManager.assignFromController(uuid, tag, tagNbt.getString("ControllerDimension"), getPos(tagNbt, "Controller"))
                    if (tagNbt.contains("WorksiteDimension")) {
                        TagAssignmentManager.associateWithWorksite(uuid, tagNbt.getString("WorksiteDimension"), getPos(tagNbt, "Worksite"))
                    }
                    TagAssignmentManager.updateProfile(
                        pokemonId = uuid,
                        mode = modeOf(SaveMigrations.readModeName(tagNbt, "AssignmentMode")),
                        allowFallback = if (tagNbt.contains("AllowFallback")) tagNbt.getBoolean("AllowFallback") else true
                    )
                }
            }
        }

        private fun stashManualCard(uuid: UUID, tagNbt: NbtCompound) {
            val owner = CommandPostCrewManager.memberFor(uuid)?.ownerUuid
            val list = NbtList()
            list.add(PendingReturnCodec.entry(uuid, owner, tagNbt, NbtList()))
            PendingReturns.readNbt(list)
        }

        /** Standalone profiles load after per-assignment ones so they win. */
        private fun readProfiles(nbt: NbtCompound) {
            val profilesNbt = nbt.getCompound("WorkerProfiles")
            for (key in profilesNbt.keys) {
                guardedRead("worker profile $key") {
                    val profileNbt = profilesNbt.getCompound(key)
                    TagAssignmentManager.updateProfile(
                        pokemonId = UUID.fromString(key),
                        mode = modeOf(SaveMigrations.readModeName(profileNbt, "Mode")),
                        allowFallback = if (profileNbt.contains("AllowFallback")) profileNbt.getBoolean("AllowFallback") else true
                    )
                }
            }
        }

        /**
         * Cargo of a worker that still has an assignment goes back into its bag. Anything else
         * (no assignment, slot out of range, slot already taken) is queued for its owner. Nothing
         * is deleted.
         */
        private fun readInventories(nbt: NbtCompound, registries: RegistryWrapper.WrapperLookup) {
            val inventoriesNbt = nbt.getCompound("Inventories")
            for (key in inventoriesNbt.keys) {
                guardedRead("cargo $key") {
                    val uuid = UUID.fromString(key)
                    val invNbt = inventoriesNbt.getCompound(key)
                    val owner = CommandPostCrewManager.memberFor(uuid)?.ownerUuid
                    if (!TagAssignmentManager.has(uuid)) {
                        PendingReturns.stashEncoded(uuid, owner, SaveMigrations.inventoryItems(invNbt))
                        return@guardedRead
                    }
                    val size = invNbt.getInt("Size").coerceAtLeast(0)
                    val inventory = PokemonInventory(uuid, size)
                    val leftovers = NbtList()
                    val itemsNbt = invNbt.getList("Items", NbtElement.COMPOUND_TYPE.toInt())
                    for (i in 0 until itemsNbt.size) {
                        val slotNbt = itemsNbt.getCompound(i)
                        val itemNbt = slotNbt.get("Item") ?: continue
                        val slot = slotNbt.getInt("Slot")
                        val decoded = ItemStack.fromNbt(registries, itemNbt)
                        if (slot in 0 until size && decoded.isPresent && inventory.getStack(slot).isEmpty) {
                            inventory.setStack(slot, decoded.get())
                        } else {
                            leftovers.add(itemNbt.copy())
                        }
                    }
                    InventoryManager.put(uuid, inventory)
                    PendingReturns.stashEncoded(uuid, owner, leftovers)
                }
            }
        }

        private fun modeOf(name: String): WorkerAssignmentMode =
            WorkerAssignmentMode.entries.firstOrNull { it.name == name } ?: WorkerAssignmentMode.GENERAL

        fun getType(): Type<CobblePalsSaveData> = Type(
            { CobblePalsSaveData() },
            { nbt, registries -> fromNbt(nbt, registries) },
            null
        )

        private fun primaryWorld(server: MinecraftServer): ServerWorld {
            return server.getWorld(World.OVERWORLD)
                ?: server.worlds.firstOrNull()
                ?: error("CobblePals World requires at least one loaded world")
        }

        fun ensureLoaded(server: MinecraftServer) = CobblePalsStore.ensureLoaded(server)

        fun ensureLoaded(world: ServerWorld) = ensureLoaded(world.server)

        fun get(server: MinecraftServer): CobblePalsSaveData =
            primaryWorld(server).persistentStateManager.getOrCreate(getType(), DATA_ID)

        fun get(world: ServerWorld): CobblePalsSaveData = get(world.server)

        fun markDirty(server: MinecraftServer) {
            CobblePalsStore.ensureLoaded(server)
            get(server).markDirty()
        }

        fun markDirty(world: ServerWorld) = markDirty(world.server)
    }
}
