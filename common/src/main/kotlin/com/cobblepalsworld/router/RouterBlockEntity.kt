package com.cobblepalsworld.router

import com.cobblepalsworld.assignment.TagAssignmentManager
import com.cobblepalsworld.augment.AugmentItem
import com.cobblepalsworld.augment.AugmentSet
import com.cobblepalsworld.augment.AugmentType
import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.behavior.state.WorkerPhase
import com.cobblepalsworld.crew.CommandPostCrewLifecycle
import com.cobblepalsworld.crew.CommandPostCrewManager
import com.cobblepalsworld.gui.router.RouterScreenHandler
import com.cobblepalsworld.gui.router.RouterSyncedProperties
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.persistence.StackCodec
import com.cobblepalsworld.session.WorkerSessionManager
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.TagItem
import com.cobblepalsworld.tag.TagRegistry
import dev.architectury.registry.menu.ExtendedMenuProvider
import net.minecraft.block.Block
import net.minecraft.block.BlockState
import net.minecraft.block.entity.BlockEntity
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.entity.player.PlayerInventory
import net.minecraft.inventory.Inventory
import net.minecraft.inventory.SidedInventory
import net.minecraft.inventory.SimpleInventory
import net.minecraft.item.ItemStack
import net.minecraft.nbt.NbtCompound
import net.minecraft.nbt.NbtElement
import net.minecraft.nbt.NbtList
import net.minecraft.network.PacketByteBuf
import net.minecraft.registry.RegistryWrapper
import net.minecraft.screen.PropertyDelegate
import net.minecraft.screen.ScreenHandler
import net.minecraft.server.world.ServerWorld
import net.minecraft.state.property.Properties
import net.minecraft.text.Text
import net.minecraft.util.ItemScatterer
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.MathHelper
import net.minecraft.world.World
import java.util.UUID

/**
 * The Command Post. 41 slots: 9 role cards, 5 augments, 27 storage. Automation (hoppers and the
 * Fabric Transfer API through [SidedInventory], the NeoForge item capability over
 * [storageInventory], and the mod's own workers through Endpoints) only ever sees the 27 storage
 * slots. Card and augment slots are reachable through the screen alone.
 */
class RouterBlockEntity(pos: BlockPos, state: BlockState) :
    BlockEntity(RouterRegistry.ROUTER_BLOCK_ENTITY.get(), pos, state), SidedInventory, ExtendedMenuProvider {

    companion object {
        const val MODULE_SLOT_START = 0
        const val MODULE_SLOT_COUNT = 9
        const val MODULE_SLOT_END = MODULE_SLOT_START + MODULE_SLOT_COUNT
        const val UPGRADE_SLOT_START = MODULE_SLOT_END
        const val UPGRADE_SLOT_COUNT = 5
        const val UPGRADE_SLOT_END = UPGRADE_SLOT_START + UPGRADE_SLOT_COUNT
        const val STORAGE_SLOT_START = UPGRADE_SLOT_END
        const val STORAGE_SLOT_COUNT = 27
        const val STORAGE_SLOT_END = STORAGE_SLOT_START + STORAGE_SLOT_COUNT
        const val TOTAL_SLOTS = STORAGE_SLOT_END

        private val AUTOMATION_SLOTS = IntArray(STORAGE_SLOT_COUNT) { STORAGE_SLOT_START + it }

        fun tick(world: World, pos: BlockPos, state: BlockState, blockEntity: RouterBlockEntity) {
            val serverWorld = world as? ServerWorld ?: return
            blockEntity.flushPendingOverflow(serverWorld)
            RouterExecutionEngine.tick(serverWorld, pos, state, blockEntity)
        }
    }

    private val inventory = SimpleInventory(TOTAL_SLOTS)
    private val storageInventoryView: Inventory = RouterStorageInventory(this)
    private val propertyDelegate = object : PropertyDelegate {
        override fun get(index: Int): Int {
            return when (val property = RouterSyncedProperties.byIndex(index)) {
                RouterSyncedProperties.LINKED -> if (nativeCrewCount() > 0) 1 else 0
                RouterSyncedProperties.ROSTER_COUNT -> nativeCrewCount().takeIf { it > 0 } ?: linkedWorkerCount
                RouterSyncedProperties.ASSIGNED_COUNT -> assignedWorkerCount
                RouterSyncedProperties.ACTIVE_COUNT -> activeWorkerCount
                is RouterSyncedProperties.ArrayElement -> when {
                    RouterSyncedProperties.MODULE_ASSIGNED.matches(property) -> if (assignedWorkers[property.offset] != null) 1 else 0
                    RouterSyncedProperties.MODULE_ACTIVE.matches(property) -> {
                        val pokemonId = assignedWorkers[property.offset]
                        if (pokemonId != null && WorkerSessionManager.getState(pokemonId)?.phase?.let { it != WorkerPhase.IDLE } == true) 1 else 0
                    }
                    else -> 0
                }
                else -> 0
            }
        }

        override fun set(index: Int, value: Int) {}

        override fun size(): Int = RouterSyncedProperties.totalCount
    }

    var cooldownTicks: Int = 0
    private var ownerUuid: UUID? = null
    private var ownerName: String = ""
    private var dispatchCursor: Int = 0
    private val assignedWorkers = arrayOfNulls<UUID>(MODULE_SLOT_COUNT)
    private var linkedWorkerCount: Int = 0
    private var assignedWorkerCount: Int = 0
    private var activeWorkerCount: Int = 0

    /** Stacks with no free slot (an oversized stack split on save, or set before a world existed). */
    private val pendingOverflow = mutableListOf<ItemStack>()

    // screen
    override fun getDisplayName(): Text = Text.translatable("block.cobblepalsworld.router")

    override fun createMenu(syncId: Int, playerInventory: PlayerInventory, player: PlayerEntity): ScreenHandler {
        return RouterScreenHandler(syncId, playerInventory, this, propertyDelegate)
    }

    /** Open-screen payload: the full post position (see RouterScreenHandler.routerPos). */
    override fun saveExtraData(buf: PacketByteBuf) {
        buf.writeBlockPos(pos)
    }

    // ownership
    fun canAccess(player: PlayerEntity): Boolean {
        val owner = ownerUuid ?: return true
        return player.uuid == owner || player.hasPermissionLevel(2)
    }

    /** Claims an ownerless post. Called only from physical interaction (placing or using the block). */
    fun setOwner(player: PlayerEntity) {
        if (ownerUuid == null) {
            ownerUuid = player.uuid
            ownerName = player.name.string
            markDirty()
        }
    }

    fun ownerUuid(): UUID? = ownerUuid

    // cards, augments, storage
    fun tagInModuleSlot(index: Int, registries: RegistryWrapper.WrapperLookup, augments: AugmentSet): TagInstance? {
        val stack = TagRegistry.normalizeInventorySlot(this, MODULE_SLOT_START + index)
        return TagItem.toTagInstance(stack, registries, augments = augments, controllerPos = pos.toImmutable())
    }

    /** Storage-only view (27 slots). This is what every automation path is given. */
    fun storageInventory(): Inventory = storageInventoryView

    fun isStorageSlot(slot: Int): Boolean = slot in STORAGE_SLOT_START until STORAGE_SLOT_END

    fun installedAugments(): AugmentSet {
        val levels = mutableMapOf<AugmentType, Int>()
        for (slot in UPGRADE_SLOT_START until UPGRADE_SLOT_END) {
            val stack = getStack(slot)
            val augmentItem = stack.item as? AugmentItem ?: continue
            levels[augmentItem.augmentType] = (levels[augmentItem.augmentType] ?: 0) + stack.count
        }
        return AugmentSet(
            levels.map { (type, level) -> AugmentSet.AugmentEntry(type, level.coerceAtMost(type.maxLevel)) }
        )
    }

    // dispatch bookkeeping (used by the execution engine)
    fun assignedWorker(moduleIndex: Int): UUID? = assignedWorkers.getOrNull(moduleIndex)

    fun markModuleSlotChanged(slot: Int) {
        if (moduleIndexForSlot(slot) != null) {
            cooldownTicks = 0
            markDirty()
        }
    }

    fun dispatchCursorStart(rosterSize: Int): Int {
        if (rosterSize <= 0) return 0
        return Math.floorMod(dispatchCursor, rosterSize)
    }

    fun advanceDispatchCursor(rosterSize: Int) {
        if (rosterSize <= 0) return
        dispatchCursor = (dispatchCursor + 1) % rosterSize
    }

    /** Runtime only (assignments are rebuilt by dispatch), so this does not dirty the chunk. */
    fun setAssignedWorker(moduleIndex: Int, pokemonId: UUID?) {
        if (moduleIndex !in 0 until MODULE_SLOT_COUNT) return
        assignedWorkers[moduleIndex] = pokemonId
    }

    fun removeAssignedWorker(pokemonId: UUID) {
        for (index in assignedWorkers.indices) {
            if (assignedWorkers[index] == pokemonId) assignedWorkers[index] = null
        }
    }

    fun clearAssignedWorkers() {
        assignedWorkers.fill(null)
    }

    // status and redstone
    /** Comparator signal: how many of the nine card slots have a worker. The post emits no power. */
    fun comparatorOutput(): Int {
        if (assignedWorkerCount <= 0) return 0
        return MathHelper.ceil(assignedWorkerCount * 15.0f / MODULE_SLOT_COUNT.toFloat()).coerceIn(0, 15)
    }

    /**
     * Runtime counters. Not persisted, so this does not dirty the chunk; comparators are updated
     * only when the signal actually changes.
     */
    @Suppress("UNUSED_PARAMETER")
    fun updateStatus(linked: Boolean, roster: Int, assigned: Int, active: Int) {
        val before = comparatorOutput()
        linkedWorkerCount = roster.coerceAtLeast(0)
        assignedWorkerCount = assigned.coerceAtLeast(0)
        activeWorkerCount = active.coerceAtLeast(0)
        if (comparatorOutput() != before) {
            world?.updateComparators(pos, cachedState.block)
        }
    }

    /** Visual busy state only. The block emits no redstone power, so hoppers beside it keep running. */
    fun updatePowered(powered: Boolean) {
        if (cachedState.get(Properties.POWERED) == powered) return
        world?.setBlockState(pos, cachedState.with(Properties.POWERED, powered), Block.NOTIFY_LISTENERS)
    }

    fun clearControlledAssignments(world: ServerWorld) {
        val dimensionId = world.registryKey.value.toString()
        val cleanupPos = pos.toImmutable()
        val controlled = TagAssignmentManager.findControlledBy(dimensionId, pos)
        val nativeCrew = CommandPostCrewManager.findMembers(dimensionId, pos)
        var changed = false
        controlled.forEach { pokemonId ->
            TagExecutionEngine.cleanup(pokemonId, world, cleanupPos)
            if (TagAssignmentManager.removeIfControlledBy(pokemonId, dimensionId, pos) != null) {
                changed = true
            }
        }
        CommandPostCrewLifecycle.releaseMembersFromCommandPost(world, cleanupPos, nativeCrew, ownerUuid)
        nativeCrew.forEach { member ->
            TagExecutionEngine.cleanup(member.pokemonId, world, cleanupPos)
            TagAssignmentManager.removeIfControlledBy(member.pokemonId, dimensionId, pos)
            TagAssignmentManager.resetProfile(member.pokemonId)
            if (CommandPostCrewManager.remove(member.pokemonId, dimensionId, pos) != null) {
                changed = true
            }
        }
        clearAssignedWorkers()
        updateStatus(false, 0, 0, 0)
        updatePowered(false)
        if (changed) {
            CobblePalsSaveData.markDirty(world)
        }
    }

    private fun nativeCrewCount(): Int {
        val serverWorld = world as? ServerWorld ?: return 0
        return CommandPostCrewManager.countAt(serverWorld.registryKey.value.toString(), pos)
    }

    // nBT
    override fun writeNbt(nbt: NbtCompound, registries: RegistryWrapper.WrapperLookup) {
        super.writeNbt(nbt, registries)

        ownerUuid?.let { nbt.putUuid("Owner", it) }
        if (ownerName.isNotEmpty()) {
            nbt.putString("OwnerName", ownerName)
        }
        nbt.putInt("Cooldown", cooldownTicks)
        nbt.putInt("DispatchCursor", dispatchCursor)

        val items = NbtList()
        val stacks = (0 until TOTAL_SLOTS).map { it to getStack(it) } + pendingOverflow.map { STORAGE_SLOT_START to it }
        for ((slot, stack) in stacks) {
            StackCodec.encodeGuarded(stack, registries).forEach { encoded ->
                val entry = NbtCompound()
                entry.putInt("Slot", slot)
                entry.put("Item", encoded)
                items.add(entry)
            }
        }
        nbt.put("Items", items)
    }

    override fun readNbt(nbt: NbtCompound, registries: RegistryWrapper.WrapperLookup) {
        super.readNbt(nbt, registries)

        inventory.clear()
        pendingOverflow.clear()
        ownerUuid = if (nbt.containsUuid("Owner")) nbt.getUuid("Owner") else null
        ownerName = nbt.getString("OwnerName")
        cooldownTicks = nbt.getInt("Cooldown")
        dispatchCursor = nbt.getInt("DispatchCursor")
        assignedWorkers.fill(null)
        linkedWorkerCount = 0
        assignedWorkerCount = 0
        activeWorkerCount = 0

        // "Slot" was a byte before 3.1; getInt reads both.
        val items = nbt.getList("Items", NbtElement.COMPOUND_TYPE.toInt())
        for (index in 0 until items.size) {
            val entry = items.getCompound(index)
            val slot = entry.getInt("Slot")
            val itemNbt = entry.get("Item") ?: continue
            ItemStack.fromNbt(registries, itemNbt).ifPresent { decoded ->
                val stack = TagRegistry.normalizeStack(decoded)
                if (slot in 0 until TOTAL_SLOTS && inventory.getStack(slot).isEmpty) {
                    inventory.setStack(slot, stack)
                } else {
                    pendingOverflow += stack
                }
            }
        }
    }

    internal fun flushPendingOverflow(world: ServerWorld) {
        if (pendingOverflow.isEmpty()) return
        val stacks = pendingOverflow.toList()
        pendingOverflow.clear()
        stacks.forEach { spill(world, it) }
        markDirty()
    }

    // inventory
    override fun clear() {
        inventory.clear()
    }

    override fun size(): Int = TOTAL_SLOTS

    override fun isEmpty(): Boolean = (0 until TOTAL_SLOTS).all { getStack(it).isEmpty }

    override fun getStack(slot: Int): ItemStack = inventory.getStack(slot)

    override fun removeStack(slot: Int, amount: Int): ItemStack {
        val removed = inventory.removeStack(slot, amount)
        if (!removed.isEmpty) onSlotChanged(slot)
        return removed
    }

    override fun removeStack(slot: Int): ItemStack {
        val removed = inventory.removeStack(slot)
        if (!removed.isEmpty) onSlotChanged(slot)
        return removed
    }

    /**
     * Stores [stack] in [slot]. A stack larger than the slot allows is never cut down: the excess is
     * merged into free storage slots, and whatever still does not fit is dropped at the post.
     */
    override fun setStack(slot: Int, stack: ItemStack) {
        val normalized = TagRegistry.normalizeStack(stack)
        val limit = slotLimit(slot, normalized)
        val overflow = if (!normalized.isEmpty && normalized.count > limit) normalized.split(normalized.count - limit) else ItemStack.EMPTY
        inventory.setStack(slot, normalized)
        if (!overflow.isEmpty) {
            val serverWorld = world as? ServerWorld
            if (serverWorld != null) spill(serverWorld, overflow, skipSlot = slot) else pendingOverflow += overflow
        }
        onSlotChanged(slot)
    }

    private fun slotLimit(slot: Int, stack: ItemStack): Int {
        if (stack.isEmpty) return 0
        val perSlot = if (moduleIndexForSlot(slot) != null) 1 else maxCountPerStack
        return minOf(perSlot, stack.maxCount)
    }

    /** Merges [stack] into storage slots and drops the remainder at the post. Never deletes it. */
    private fun spill(world: ServerWorld, stack: ItemStack, skipSlot: Int = -1) {
        val left = stack.copy()
        val limit = minOf(maxCountPerStack, left.maxCount)
        for (slot in STORAGE_SLOT_START until STORAGE_SLOT_END) {
            if (left.isEmpty) break
            if (slot == skipSlot) continue
            val existing = inventory.getStack(slot)
            if (existing.isEmpty || !ItemStack.areItemsAndComponentsEqual(existing, left)) continue
            val moved = minOf(left.count, limit - existing.count)
            if (moved <= 0) continue
            inventory.setStack(slot, existing.copyWithCount(existing.count + moved))
            left.decrement(moved)
        }
        for (slot in STORAGE_SLOT_START until STORAGE_SLOT_END) {
            if (left.isEmpty) break
            if (slot == skipSlot || !inventory.getStack(slot).isEmpty) continue
            inventory.setStack(slot, left.split(limit))
        }
        if (!left.isEmpty) {
            ItemScatterer.spawn(world, pos.x + 0.5, pos.y + 1.0, pos.z + 0.5, left)
        }
    }

    private fun onSlotChanged(slot: Int) {
        if (moduleIndexForSlot(slot) != null) markModuleSlotChanged(slot) else markDirty()
    }

    override fun isValid(slot: Int, stack: ItemStack): Boolean = when {
        moduleIndexForSlot(slot) != null -> stack.item is TagItem
        slot in UPGRADE_SLOT_START until UPGRADE_SLOT_END -> stack.item is AugmentItem
        else -> isStorageSlot(slot)
    }

    override fun canPlayerUse(player: PlayerEntity): Boolean {
        if (world?.getBlockEntity(pos) !== this) return false
        if (!canAccess(player)) return false
        return player.squaredDistanceTo(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5) <= 64.0
    }

    override fun getAvailableSlots(side: Direction): IntArray = AUTOMATION_SLOTS

    override fun canInsert(slot: Int, stack: ItemStack, dir: Direction?): Boolean = isStorageSlot(slot)

    override fun canExtract(slot: Int, stack: ItemStack, dir: Direction): Boolean = isStorageSlot(slot)

    private fun moduleIndexForSlot(slot: Int): Int? {
        if (slot !in MODULE_SLOT_START until MODULE_SLOT_END) return null
        return slot - MODULE_SLOT_START
    }
}
