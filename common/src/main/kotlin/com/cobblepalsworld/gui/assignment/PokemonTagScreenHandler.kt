package com.cobblepalsworld.gui.assignment

import com.cobblepalsworld.assignment.TagAssignmentManager
import com.cobblepalsworld.assignment.WorkerAssignmentMode
import com.cobblepalsworld.augment.AugmentRegistry
import com.cobblepalsworld.augment.AugmentSet
import com.cobblepalsworld.augment.AugmentType
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.crew.CommandPostCrewManager
import com.cobblepalsworld.crew.CommandPostCrewMember
import com.cobblepalsworld.gui.MenuTypes
import com.cobblepalsworld.gui.filter.TagFilterScreenHandler
import com.cobblepalsworld.inventory.InventoryManager
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.router.RouterBlockEntity
import com.cobblepalsworld.session.WorkerSessionManager
import com.cobblepalsworld.tag.TagItem
import com.cobblepalsworld.tag.TagRegistry
import com.cobblepalsworld.tag.toSpec
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.entity.player.PlayerInventory
import net.minecraft.inventory.SimpleInventory
import net.minecraft.item.ItemStack
import net.minecraft.registry.RegistryKey
import net.minecraft.registry.RegistryKeys
import net.minecraft.screen.ArrayPropertyDelegate
import net.minecraft.screen.PropertyDelegate
import net.minecraft.screen.ScreenHandler
import net.minecraft.screen.SimpleNamedScreenHandlerFactory
import net.minecraft.screen.slot.Slot
import net.minecraft.screen.slot.SlotActionType
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.text.Text
import net.minecraft.util.Identifier
import net.minecraft.util.math.ChunkSectionPos
import java.util.UUID

/**
 * Read-only worker status view (from the Cobblemon interact wheel on an owned Pokemon). Role cards are assigned only
 * through a Command Post, so this screen never takes or gives an item: the card, augment and
 * cargo slots show display copies in locked slots, and every click on them is dropped. The only
 * server actions are the crew profile buttons and navigation, each checked against ownership.
 */
class PokemonTagScreenHandler : ScreenHandler {
    private val tagInventory: SimpleInventory
    private val augmentInventory: SimpleInventory
    private val pokemonDisplayInventory: SimpleInventory
    val pokemonId: UUID?
    private val viewerId: UUID?
    private val invData: PropertyDelegate

    val carryCount: Int get() = invData.get(0)
    val carryMax: Int get() = invData.get(1)
    val workerPhase: Int get() = invData.get(2)
    val isEcoMode: Boolean get() = invData.get(3) != 0
    val isManagedByCommandPost: Boolean get() = invData.get(4) != 0
    val statusReasonOrdinal: Int get() = invData.get(5)
    val assignmentModeOrdinal: Int get() = invData.get(6)
    val allowFallback: Boolean get() = invData.get(7) != 0

    companion object {
        const val AUGMENT_SLOT_COUNT = AugmentSet.MAX_AUGMENT_SLOTS // 3
        const val TAG_SLOT = 0
        const val AUGMENT_SLOT_START = 1
        const val AUGMENT_SLOT_END = AUGMENT_SLOT_START + AUGMENT_SLOT_COUNT // 4
        const val DISPLAY_SLOT_START = AUGMENT_SLOT_END // 4
        const val DISPLAY_SLOT_END = DISPLAY_SLOT_START + 9 // 13
        const val PLAYER_SLOT_START = DISPLAY_SLOT_END // 13
        const val ACTION_CYCLE_ASSIGNMENT_MODE = 200
        const val ACTION_TOGGLE_FALLBACK = 201
        const val ACTION_PREVIOUS_PAL = 202
        const val ACTION_NEXT_PAL = 203
        const val ACTION_OPEN_ROLE_POLICY = 204

        fun open(player: ServerPlayerEntity, pokemonId: UUID) {
            player.openHandledScreen(SimpleNamedScreenHandlerFactory(
                { syncId, inv, _ -> PokemonTagScreenHandler(syncId, inv, pokemonId) },
                Text.translatable("screen.cobblepalsworld.pokemon_tag")
            ))
        }

        /** True when [player] may act on [pokemonId]'s crew entry: its owner, or an operator. */
        private fun mayManage(player: PlayerEntity, member: CommandPostCrewMember?): Boolean {
            if (player.hasPermissionLevel(2)) return true
            return member != null && member.ownerUuid == player.uuid
        }
    }

    // Client constructor
    constructor(syncId: Int, playerInventory: PlayerInventory) : super(MenuTypes.POKEMON_TAG.get(), syncId) {
        this.tagInventory = SimpleInventory(1)
        this.augmentInventory = SimpleInventory(AUGMENT_SLOT_COUNT)
        this.pokemonDisplayInventory = SimpleInventory(9)
        this.pokemonId = null
        this.viewerId = null
        this.invData = ArrayPropertyDelegate(8)
        setupSlots(playerInventory)
    }

    // Server constructor
    constructor(syncId: Int, playerInventory: PlayerInventory, pokemonId: UUID) : super(MenuTypes.POKEMON_TAG.get(), syncId) {
        this.tagInventory = SimpleInventory(1)
        this.augmentInventory = SimpleInventory(AUGMENT_SLOT_COUNT)
        this.pokemonDisplayInventory = SimpleInventory(9)
        this.pokemonId = pokemonId
        this.viewerId = playerInventory.player.uuid
        (playerInventory.player.world as? net.minecraft.server.world.ServerWorld)?.let(CobblePalsSaveData::ensureLoaded)
        this.invData = object : PropertyDelegate {
            override fun get(index: Int): Int {
                val pokemonInv = InventoryManager.get(pokemonId)
                val workerState = WorkerSessionManager.getState(pokemonId)
                val assignmentProfile = TagAssignmentManager.getProfile(pokemonId)
                return when (index) {
                    0 -> pokemonInv?.let { inv -> (0 until inv.size()).count { !inv.getStack(it).isEmpty } } ?: 0
                    1 -> pokemonInv?.size() ?: 0
                    2 -> workerState?.phase?.ordinal ?: 0
                    3 -> if (workerState?.ecoMode == true) 1 else 0
                    4 -> if (TagAssignmentManager.getControllerBinding(pokemonId) != null) 1 else 0
                    5 -> workerState?.statusReason?.ordinal ?: WorkerStatusReason.READY.ordinal
                    6 -> assignmentProfile.mode.ordinal
                    7 -> if (assignmentProfile.allowFallback) 1 else 0
                    else -> 0
                }
            }
            override fun set(index: Int, value: Int) {}
            override fun size(): Int = 8
        }
        fillDisplay(playerInventory)
        setupSlots(playerInventory)
    }

    /** Display copies only. They live in locked slots and are never handed to anyone. */
    private fun fillDisplay(playerInventory: PlayerInventory) {
        val id = pokemonId ?: return
        InventoryManager.get(id)?.let { cargo ->
            for (i in 0 until minOf(cargo.size(), 9)) {
                pokemonDisplayInventory.setStack(i, cargo.getStack(i).copy())
            }
        }
        val existing = TagAssignmentManager.get(id) ?: return
        TagRegistry.getItem(existing.type)?.let { item ->
            val stack = ItemStack(item)
            TagItem.setSpec(stack, existing.toSpec(), playerInventory.player.world.registryManager)
            tagInventory.setStack(0, stack)
        }
        val augments = AugmentType.entries.mapNotNull { type ->
            existing.augments.getLevel(type).takeIf { it > 0 }?.let { type to it }
        }
        for ((i, entry) in augments.withIndex()) {
            if (i >= AUGMENT_SLOT_COUNT) break
            val augmentItem = AugmentRegistry.getItem(entry.first) ?: continue
            augmentInventory.setStack(i, ItemStack(augmentItem, entry.second))
        }
    }

    private fun setupSlots(playerInventory: PlayerInventory) {
        addProperties(invData)

        // Slot 0: role card (display). Slots 1-3: augments (display). Slots 4-12: cargo (display).
        addSlot(LockedSlot(tagInventory, 0, 32, 18))
        for (i in 0 until AUGMENT_SLOT_COUNT) {
            addSlot(LockedSlot(augmentInventory, i, 8, 18 + i * 18))
        }
        for (row in 0..2) {
            for (col in 0..2) {
                addSlot(LockedSlot(pokemonDisplayInventory, row * 3 + col, 60 + col * 18, 18 + row * 18))
            }
        }

        // Player inventory (3 rows), then hotbar
        for (row in 0..2) {
            for (col in 0..8) {
                addSlot(Slot(playerInventory, col + row * 9 + 9, 8 + col * 18, 83 + row * 18))
            }
        }
        for (col in 0..8) {
            addSlot(Slot(playerInventory, col, 8 + col * 18, 145))
        }
    }

    /**
     * Clicks on display slots are dropped whatever the action. Double-click collection is dropped
     * everywhere, so it can never sweep a display copy. Plain clicks inside the player's own
     * inventory still work.
     */
    override fun onSlotClick(slotIndex: Int, button: Int, actionType: SlotActionType, player: PlayerEntity) {
        if (slotIndex in 0 until PLAYER_SLOT_START) return
        if (actionType == SlotActionType.PICKUP_ALL || actionType == SlotActionType.QUICK_MOVE) return
        super.onSlotClick(slotIndex, button, actionType, player)
    }

    override fun quickMove(player: PlayerEntity, slotIndex: Int): ItemStack = ItemStack.EMPTY

    override fun canInsertIntoSlot(stack: ItemStack, slot: Slot): Boolean = slot !is LockedSlot

    override fun canInsertIntoSlot(slot: Slot): Boolean = slot !is LockedSlot

    override fun canUse(player: PlayerEntity): Boolean = viewerId == null || player.uuid == viewerId

    override fun onButtonClick(player: PlayerEntity, id: Int): Boolean {
        val currentPokemonId = pokemonId ?: return false
        if (player.world.isClient) return true
        val member = CommandPostCrewManager.memberFor(currentPokemonId)

        when (id) {
            ACTION_PREVIOUS_PAL -> return openAdjacentPokemon(player, member, -1)
            ACTION_NEXT_PAL -> return openAdjacentPokemon(player, member, 1)
            ACTION_OPEN_ROLE_POLICY -> return openRolePolicy(player, currentPokemonId)
        }

        // Profile changes apply to crew members only, and only for their owner (or an operator).
        if (member == null || !mayManage(player, member)) return false
        when (id) {
            ACTION_CYCLE_ASSIGNMENT_MODE -> {
                val current = TagAssignmentManager.getProfile(currentPokemonId)
                val nextMode = WorkerAssignmentMode.entries[(current.mode.ordinal + 1) % WorkerAssignmentMode.entries.size]
                TagAssignmentManager.updateProfile(currentPokemonId, mode = nextMode)
            }
            ACTION_TOGGLE_FALLBACK -> {
                val current = TagAssignmentManager.getProfile(currentPokemonId)
                TagAssignmentManager.updateProfile(currentPokemonId, allowFallback = !current.allowFallback)
            }
            else -> return false
        }

        CobblePalsSaveData.markDirty(player.world as net.minecraft.server.world.ServerWorld)
        sendContentUpdates()
        return true
    }

    private fun openAdjacentPokemon(player: PlayerEntity, member: CommandPostCrewMember?, direction: Int): Boolean {
        if (member == null || !mayManage(player, member)) return false
        val roster = CommandPostCrewManager.findMembers(member.binding.dimensionId, member.binding.pos)
            .filter { mayManage(player, it) }
            .sortedWith(compareBy<CommandPostCrewMember> { it.displayName.lowercase() }.thenBy { it.pokemonId.toString() })
        val currentIndex = roster.indexOfFirst { it.pokemonId == member.pokemonId }
        if (currentIndex < 0 || roster.size <= 1) return false
        val next = roster[Math.floorMod(currentIndex + direction, roster.size)]
        (player as? ServerPlayerEntity)?.let { open(it, next.pokemonId) }
        return true
    }

    /** Opens the role editor on the Command Post card this worker runs, if the player may use that post. */
    private fun openRolePolicy(player: PlayerEntity, currentPokemonId: UUID): Boolean {
        val view = TagAssignmentManager.getView(currentPokemonId) ?: return false
        val binding = view.controllerBinding ?: return false
        val server = player.server ?: return false
        val world = server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(binding.dimensionId))) ?: return false
        val pos = binding.pos
        if (!world.isChunkLoaded(ChunkSectionPos.getSectionCoord(pos.x), ChunkSectionPos.getSectionCoord(pos.z))) return false
        val router = world.getBlockEntity(pos) as? RouterBlockEntity ?: return false
        if (!router.canPlayerUse(player)) return false
        val slotIndex = (RouterBlockEntity.MODULE_SLOT_START until RouterBlockEntity.MODULE_SLOT_END).firstOrNull { slot ->
            (router.getStack(slot).item as? TagItem)?.tagType == view.tag.type
        } ?: return false

        player.openHandledScreen(SimpleNamedScreenHandlerFactory(
            { syncId, inv, _ -> TagFilterScreenHandler(syncId, inv, router, slotIndex) },
            Text.translatable("screen.cobblepalsworld.tag_filter")
        ))
        return true
    }
}
