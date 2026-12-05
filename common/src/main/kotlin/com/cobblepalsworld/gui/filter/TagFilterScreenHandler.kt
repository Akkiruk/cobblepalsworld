package com.cobblepalsworld.gui.filter

import com.cobblepalsworld.gui.MenuTypes
import com.cobblepalsworld.gui.filter.GhostSlotPolicy.Decision
import com.cobblepalsworld.gui.filter.GhostSlotPolicy.SlotKind
import com.cobblepalsworld.router.RouterBlockEntity
import com.cobblepalsworld.tag.RedstoneControlMode
import com.cobblepalsworld.tag.TagItem
import com.cobblepalsworld.tag.TagSettings
import com.cobblepalsworld.tag.TagType
import com.cobblepalsworld.tag.TargetStrategy
import com.cobblepalsworld.tag.filter.FilterMatchMode
import com.cobblepalsworld.tag.filter.TagFilter
import dev.architectury.registry.menu.MenuRegistry
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.entity.player.PlayerInventory
import net.minecraft.inventory.Inventory
import net.minecraft.inventory.SimpleInventory
import net.minecraft.item.ItemStack
import net.minecraft.screen.ArrayPropertyDelegate
import net.minecraft.screen.PropertyDelegate
import net.minecraft.screen.ScreenHandler
import net.minecraft.screen.slot.Slot
import net.minecraft.screen.slot.SlotActionType
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.text.Text
import net.minecraft.util.Formatting
import net.minecraft.util.Hand

/**
 * Role card editor. The nine filter slots are phantom slots: they show one-item copies and never
 * hold, accept or give a real item. Every click is routed through [GhostSlotPolicy]; vanilla slot
 * logic only ever runs for clicks that cannot reach a phantom slot, and the phantom slots refuse
 * take and insert as a second line of defense.
 */
class TagFilterScreenHandler : ScreenHandler {
    private val filterInventory: SimpleInventory
    private val filterData: PropertyDelegate
    private val itemSlot: Int
    private val trackedInventory: Inventory?
    private val trackedSlotIndex: Int
    private var matchTags: List<String> = emptyList()
    private var matchModIds: List<String> = emptyList()
    private var trackedTagId: String? = null
    private var trackedRevision: Long = 0L

    companion object {
        const val ACTION_TOGGLE_WHITELIST = 0
        const val ACTION_TOGGLE_NBT = 1
        const val ACTION_CYCLE_MATCH = 2
        const val ACTION_CYCLE_TARGET = 3
        const val ACTION_CYCLE_REDSTONE = 4
        const val ACTION_TOGGLE_RUN = 6
        const val ACTION_REGULATOR_DOWN = 7
        const val ACTION_REGULATOR_UP = 8
        const val ACTION_BACK = 9

        const val GHOST_SLOT_COUNT = TagFilter.MAX_FILTER_SLOTS
        private const val OFFHAND_SLOT = 40

        private val REGULATOR_PRESETS = intArrayOf(1, 4, 8, 16, 32, 64)
    }

    /** A filter slot. Holds a display copy; vanilla can neither take from nor insert into it. */
    private class GhostSlot(inventory: Inventory, index: Int, x: Int, y: Int) : Slot(inventory, index, x, y) {
        override fun canInsert(stack: ItemStack): Boolean = false
        override fun canTakeItems(player: PlayerEntity): Boolean = false
        override fun getMaxItemCount(): Int = 1
    }

    /** The player slot holding the card being edited. */
    private class ProtectedSlot(inventory: Inventory, index: Int, x: Int, y: Int) : Slot(inventory, index, x, y) {
        override fun canInsert(stack: ItemStack): Boolean = false
        override fun canTakeItems(player: PlayerEntity): Boolean = false
    }

    // Client constructor, used by the ScreenHandlerType factory.
    constructor(syncId: Int, playerInventory: PlayerInventory) : super(MenuTypes.TAG_FILTER.get(), syncId) {
        this.filterInventory = SimpleInventory(GHOST_SLOT_COUNT)
        this.filterData = ArrayPropertyDelegate(9)
        this.itemSlot = -1
        this.trackedInventory = null
        this.trackedSlotIndex = -1
        setupSlots(playerInventory)
    }

    // Server: editing the card in the player's hand.
    constructor(syncId: Int, playerInventory: PlayerInventory, hand: Hand) : super(MenuTypes.TAG_FILTER.get(), syncId) {
        this.filterInventory = SimpleInventory(GHOST_SLOT_COUNT)
        this.filterData = ArrayPropertyDelegate(9)
        this.itemSlot = if (hand == Hand.MAIN_HAND) playerInventory.selectedSlot else OFFHAND_SLOT
        this.trackedInventory = playerInventory
        this.trackedSlotIndex = itemSlot
        loadTrackedTag(playerInventory.getStack(trackedSlotIndex), playerInventory)
        setupSlots(playerInventory)
    }

    // Server: editing a card in a Command Post slot.
    constructor(syncId: Int, playerInventory: PlayerInventory, trackedInventory: Inventory, trackedSlotIndex: Int) : super(MenuTypes.TAG_FILTER.get(), syncId) {
        this.filterInventory = SimpleInventory(GHOST_SLOT_COUNT)
        this.filterData = ArrayPropertyDelegate(9)
        this.itemSlot = -1
        this.trackedInventory = trackedInventory
        this.trackedSlotIndex = trackedSlotIndex
        loadTrackedTag(trackedInventory.getStack(trackedSlotIndex), playerInventory)
        setupSlots(playerInventory)
    }

    private fun loadTrackedTag(stack: ItemStack, playerInventory: PlayerInventory) {
        if (stack.item is TagItem) {
            val registries = playerInventory.player.world.registryManager
            trackedTagId = TagItem.ensureTrackingId(stack)
            trackedRevision = TagItem.getRevision(stack)
            val spec = TagItem.getSpec(stack, registries)
            val filter = spec?.filter ?: TagFilter.EMPTY
            val settings = spec?.settings ?: TagSettings.EMPTY
            val tagType = (stack.item as TagItem).tagType
            this.matchTags = filter.matchTags
            this.matchModIds = filter.matchModIds
            filterData.set(0, if (filter.whitelist) 1 else 0)
            filterData.set(1, if (filter.matchNbt) 1 else 0)
            filterData.set(2, filter.matchMode.ordinal)
            filterData.set(3, settings.targetStrategy.ordinal)
            filterData.set(4, settings.redstoneMode.ordinal)
            filterData.set(5, if (settings.terminateAfterSuccess) 1 else 0)
            filterData.set(6, settings.regulatorAmount)
            filterData.set(7, tagType.ordinal)
            filterData.set(8, settings.extraTargets.size)
            if (tagType.usesFilter) {
                for ((i, item) in filter.items.withIndex()) {
                    if (i < GHOST_SLOT_COUNT) filterInventory.setStack(i, item.copyWithCount(1))
                }
            }
        } else {
            trackedTagId = null
            trackedRevision = 0L
            filterData.set(6, 64)
            filterData.set(7, -1)
            filterData.set(8, 0)
        }
    }

    private fun setupSlots(playerInventory: PlayerInventory) {
        addProperties(filterData)

        // 3x3 phantom filter slots (left panel)
        for (row in 0..2) {
            for (col in 0..2) {
                addSlot(GhostSlot(filterInventory, row * 3 + col, 8 + col * 18, 19 + row * 18))
            }
        }
        // Player inventory (3 rows), then hotbar
        for (row in 0..2) {
            for (col in 0..8) {
                addPlayerSlot(playerInventory, col + row * 9 + 9, 8 + col * 18, 83 + row * 18)
            }
        }
        for (col in 0..8) {
            addPlayerSlot(playerInventory, col, 8 + col * 18, 145)
        }
    }

    private fun addPlayerSlot(playerInventory: PlayerInventory, index: Int, x: Int, y: Int) {
        addSlot(if (index == itemSlot) ProtectedSlot(playerInventory, index, x, y) else Slot(playerInventory, index, x, y))
    }

    val isWhitelist: Boolean get() = filterData.get(0) != 0
    val isMatchNbt: Boolean get() = filterData.get(1) != 0
    val matchMode: FilterMatchMode get() = FilterMatchMode.entries.getOrElse(filterData.get(2)) { FilterMatchMode.ANY }
    val targetStrategy: TargetStrategy get() = TargetStrategy.entries.getOrElse(filterData.get(3)) { TargetStrategy.ROUND_ROBIN }
    val redstoneMode: RedstoneControlMode get() = RedstoneControlMode.entries.getOrElse(filterData.get(4)) { RedstoneControlMode.ALWAYS }
    val terminateAfterSuccess: Boolean get() = filterData.get(5) != 0
    val regulatorAmount: Int get() = filterData.get(6).coerceIn(1, 64)
    val tagType: TagType? get() = TagType.entries.getOrNull(filterData.get(7))
    val usesFilter: Boolean get() = tagType?.usesFilter != false
    val extraTargetCount: Int get() = filterData.get(8).coerceAtLeast(0)
    val filterItemCount: Int get() = (0 until GHOST_SLOT_COUNT).count { !filterInventory.getStack(it).isEmpty }
    val ghostItems: List<ItemStack> get() = (0 until GHOST_SLOT_COUNT).map { filterInventory.getStack(it) }.filterNot { it.isEmpty }
    val matchTagCount: Int get() = matchTags.size
    val matchModIdCount: Int get() = matchModIds.size
    val activeFilterGroupCount: Int get() = listOf(filterItemCount > 0, matchTagCount > 0, matchModIdCount > 0).count { it }

    /** Hotbar key (0..8) or offhand swap (40) that would move the edited card, else -1. */
    private val protectedSwapButton: Int
        get() = if (itemSlot in 0..8 || itemSlot == OFFHAND_SLOT) itemSlot else -1

    private fun kindOf(slotIndex: Int): SlotKind {
        val slot = slots.getOrNull(slotIndex) ?: return SlotKind.OUTSIDE
        return when {
            slotIndex < GHOST_SLOT_COUNT -> SlotKind.GHOST
            slot is ProtectedSlot -> SlotKind.PROTECTED_CARD
            else -> SlotKind.PLAYER
        }
    }

    override fun onSlotClick(slotIndex: Int, button: Int, actionType: SlotActionType, player: PlayerEntity) {
        when (GhostSlotPolicy.decide(kindOf(slotIndex), actionType, button, usesFilter, protectedSwapButton)) {
            Decision.IGNORE -> return
            Decision.SET_GHOST_FROM_CURSOR -> setGhost(slotIndex, cursorStack)
            Decision.CLEAR_GHOST -> setGhost(slotIndex, ItemStack.EMPTY)
            Decision.COPY_TO_GHOST -> copyToFirstFreeGhost(slots[slotIndex].stack)
            Decision.VANILLA -> super.onSlotClick(slotIndex, button, actionType, player)
        }
    }

    /** Writes a display copy. The cursor and the player's inventory are never touched. */
    private fun setGhost(slotIndex: Int, source: ItemStack) {
        filterInventory.setStack(slotIndex, if (source.isEmpty) ItemStack.EMPTY else source.copyWithCount(1))
        sendContentUpdates()
    }

    private fun copyToFirstFreeGhost(source: ItemStack) {
        if (source.isEmpty) return
        val alreadyThere = (0 until GHOST_SLOT_COUNT).any { ItemStack.areItemsAndComponentsEqual(filterInventory.getStack(it), source) }
        if (alreadyThere) return
        val free = (0 until GHOST_SLOT_COUNT).firstOrNull { filterInventory.getStack(it).isEmpty } ?: return
        setGhost(free, source)
    }

    /** Shift-click is fully handled in [onSlotClick]; vanilla's loop never reaches here for a real move. */
    override fun quickMove(player: PlayerEntity, slotIndex: Int): ItemStack = ItemStack.EMPTY

    /** Drags and double-click collection never consider phantom slots. */
    override fun canInsertIntoSlot(stack: ItemStack, slot: Slot): Boolean = slot !is GhostSlot && slot !is ProtectedSlot

    override fun canInsertIntoSlot(slot: Slot): Boolean = slot !is GhostSlot && slot !is ProtectedSlot

    override fun onButtonClick(player: PlayerEntity, id: Int): Boolean {
        val currentTagType = tagType
        when (id) {
            ACTION_TOGGLE_WHITELIST -> if (usesFilter) filterData.set(0, if (filterData.get(0) == 0) 1 else 0) else return false
            ACTION_TOGGLE_NBT -> if (usesFilter) filterData.set(1, if (filterData.get(1) == 0) 1 else 0) else return false
            ACTION_CYCLE_MATCH -> if (usesFilter) filterData.set(2, (filterData.get(2) + 1) % FilterMatchMode.entries.size) else return false
            ACTION_CYCLE_TARGET -> if (currentTagType?.supportsTargetList == true) filterData.set(3, (filterData.get(3) + 1) % TargetStrategy.entries.size) else return false
            ACTION_CYCLE_REDSTONE -> filterData.set(4, (filterData.get(4) + 1) % RedstoneControlMode.entries.size)
            ACTION_TOGGLE_RUN -> if (currentTagType?.supportsTargetList == true) filterData.set(5, if (filterData.get(5) == 0) 1 else 0) else return false
            ACTION_REGULATOR_DOWN -> if (currentTagType?.usesKeep == true) stepRegulator(-1) else return false
            ACTION_REGULATOR_UP -> if (currentTagType?.usesKeep == true) stepRegulator(1) else return false
            ACTION_BACK -> {
                // a card edited from a post goes back to that post, anything else just closes
                val serverPlayer = player as? ServerPlayerEntity ?: return false
                val post = trackedInventory as? RouterBlockEntity
                if (post != null && !post.isRemoved && post.canPlayerUse(serverPlayer)) MenuRegistry.openExtendedMenu(serverPlayer, post)
                else serverPlayer.closeHandledScreen()
            }
            else -> return false
        }
        return true
    }

    private fun stepRegulator(direction: Int) {
        val current = regulatorAmount
        val index = REGULATOR_PRESETS.indexOf(current).let { if (it >= 0) it else REGULATOR_PRESETS.indexOfFirst { preset -> preset >= current }.coerceAtLeast(0) }
        val nextIndex = (index + direction).coerceIn(0, REGULATOR_PRESETS.lastIndex)
        filterData.set(6, REGULATOR_PRESETS[nextIndex])
    }

    /**
     * Open while the card is still where it was and, for a Command Post, while the player may use
     * the post (owner or operator, within reach, block still there).
     */
    override fun canUse(player: PlayerEntity): Boolean {
        val inventory = trackedInventory ?: return true
        if (inventory is RouterBlockEntity && !inventory.canPlayerUse(player)) return false
        val tagId = trackedTagId ?: return true
        val stack = inventory.getStack(trackedSlotIndex)
        return stack.item is TagItem && TagItem.getTrackingId(stack) == tagId
    }

    override fun onClosed(player: PlayerEntity) {
        super.onClosed(player)
        val inventory = trackedInventory ?: return
        if (player.world.isClient || trackedSlotIndex < 0) return
        if (inventory is RouterBlockEntity && !inventory.canPlayerUse(player)) return
        val stack = inventory.getStack(trackedSlotIndex)
        if (stack.isEmpty || stack.item !is TagItem) return
        if (trackedTagId != null && TagItem.getTrackingId(stack) != trackedTagId) {
            player.sendMessage(Text.translatable("message.cobblepalsworld.tag_moved").formatted(Formatting.YELLOW), true)
            return
        }
        if (TagItem.getRevision(stack) != trackedRevision) {
            player.sendMessage(Text.translatable("message.cobblepalsworld.tag_changed").formatted(Formatting.YELLOW), true)
            return
        }

        val filter = if (usesFilter) {
            val items = (0 until GHOST_SLOT_COUNT)
                .map { filterInventory.getStack(it) }
                .filter { !it.isEmpty }
                .map { it.copyWithCount(1) }
            TagFilter(items, isWhitelist, isMatchNbt, matchTags, matchModIds, matchMode)
        } else {
            TagFilter.EMPTY
        }
        val spec = TagItem.getSpec(stack, player.world.registryManager) ?: return
        val settings = spec.settings.copy(
            targetStrategy = targetStrategy,
            redstoneMode = redstoneMode,
            regulatorAmount = regulatorAmount,
            terminateAfterSuccess = terminateAfterSuccess
        )
        TagItem.setSpec(stack, spec.copy(filter = filter, settings = settings), player.world.registryManager)
        (inventory as? RouterBlockEntity)?.markModuleSlotChanged(trackedSlotIndex)
        inventory.markDirty()
    }
}
