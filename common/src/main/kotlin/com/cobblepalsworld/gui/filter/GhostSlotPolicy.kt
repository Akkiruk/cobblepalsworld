package com.cobblepalsworld.gui.filter

import net.minecraft.screen.slot.SlotActionType

/**
 * Click rules for the filter editor. Ghost slots hold display copies of items, never real ones,
 * so no click may move an item into or out of them through vanilla's slot logic. Every
 * (action, slot) pair is decided here; [TagFilterScreenHandler] only applies the decision.
 */
object GhostSlotPolicy {
    enum class SlotKind {
        GHOST,
        /** The slot holding the card being edited, when it is in the player's inventory. */
        PROTECTED_CARD,
        PLAYER,
        /** Outside the window (slot -999) or an unknown index. */
        OUTSIDE
    }

    enum class Decision {
        /** Do nothing at all. */
        IGNORE,
        /** Set the ghost slot to a one-item copy of the cursor, or clear it when the cursor is empty. */
        SET_GHOST_FROM_CURSOR,
        CLEAR_GHOST,
        /** Put a one-item copy of the clicked player stack into the first free ghost slot. */
        COPY_TO_GHOST,
        /** Let vanilla handle it. Only for clicks whose vanilla logic cannot reach a ghost slot. */
        VANILLA
    }

    fun decide(kind: SlotKind, action: SlotActionType, button: Int, usesFilter: Boolean, protectedHotbarButton: Int): Decision {
        // A number key or offhand swap that would move the edited card is refused from any slot.
        if (action == SlotActionType.SWAP && protectedHotbarButton >= 0 && button == protectedHotbarButton) return Decision.IGNORE
        return when (kind) {
            SlotKind.GHOST -> when {
                !usesFilter -> Decision.IGNORE
                action == SlotActionType.PICKUP && button == 0 -> Decision.SET_GHOST_FROM_CURSOR
                action == SlotActionType.PICKUP && button == 1 -> Decision.CLEAR_GHOST
                action == SlotActionType.QUICK_MOVE -> Decision.CLEAR_GHOST
                // SWAP, CLONE, THROW, QUICK_CRAFT (drag) and PICKUP_ALL never touch a ghost slot.
                else -> Decision.IGNORE
            }
            SlotKind.PROTECTED_CARD -> Decision.IGNORE
            SlotKind.PLAYER -> when (action) {
                SlotActionType.QUICK_MOVE -> if (usesFilter) Decision.COPY_TO_GHOST else Decision.IGNORE
                // Double-click collects matching stacks; ghost slots refuse take and insert, but
                // nothing is gained by letting it run against the editor at all.
                SlotActionType.PICKUP_ALL -> Decision.IGNORE
                else -> Decision.VANILLA
            }
            SlotKind.OUTSIDE -> when (action) {
                // Dropping the cursor outside the window, and the start/end of a drag.
                SlotActionType.PICKUP, SlotActionType.QUICK_CRAFT, SlotActionType.THROW -> Decision.VANILLA
                else -> Decision.IGNORE
            }
        }
    }
}
