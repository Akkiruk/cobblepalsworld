package com.cobblepalsworld.gui.filter

import com.cobblepalsworld.gui.filter.GhostSlotPolicy.Decision
import com.cobblepalsworld.gui.filter.GhostSlotPolicy.SlotKind
import net.minecraft.screen.slot.SlotActionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/**
 * Click matrix for the filter editor: every action type x every slot kind x every button. The
 * dupe needed vanilla logic to run against a phantom slot; these tests pin down that it
 * never does, and that the only decisions that touch phantom slots write display copies.
 */
class GhostSlotPolicyTest {
    private val buttons = listOf(-1, 0, 1, 2, 5, 8, 40, 99)

    private fun all(kind: SlotKind, usesFilter: Boolean = true, protectedButton: Int = -1) =
        SlotActionType.entries.flatMap { action ->
            buttons.map { button -> Triple(action, button, GhostSlotPolicy.decide(kind, action, button, usesFilter, protectedButton)) }
        }

    @Test
    fun `vanilla never handles a click on a phantom slot`() {
        for ((action, button, decision) in all(SlotKind.GHOST)) {
            assertNotEquals(Decision.VANILLA, decision, "$action/$button")
            assertNotEquals(Decision.COPY_TO_GHOST, decision, "$action/$button")
        }
    }

    @Test
    fun `phantom slots only ever take a copy of the cursor or clear`() {
        assertEquals(Decision.SET_GHOST_FROM_CURSOR, GhostSlotPolicy.decide(SlotKind.GHOST, SlotActionType.PICKUP, 0, true, -1))
        assertEquals(Decision.CLEAR_GHOST, GhostSlotPolicy.decide(SlotKind.GHOST, SlotActionType.PICKUP, 1, true, -1))
        assertEquals(Decision.CLEAR_GHOST, GhostSlotPolicy.decide(SlotKind.GHOST, SlotActionType.QUICK_MOVE, 0, true, -1))
        for (action in listOf(SlotActionType.SWAP, SlotActionType.CLONE, SlotActionType.THROW, SlotActionType.QUICK_CRAFT, SlotActionType.PICKUP_ALL)) {
            for (button in buttons) {
                assertEquals(Decision.IGNORE, GhostSlotPolicy.decide(SlotKind.GHOST, action, button, true, -1), "$action/$button")
            }
        }
    }

    @Test
    fun `double-click collection never runs in the editor`() {
        for (kind in SlotKind.entries) {
            for (button in buttons) {
                assertEquals(Decision.IGNORE, GhostSlotPolicy.decide(kind, SlotActionType.PICKUP_ALL, button, true, -1), "$kind/$button")
            }
        }
    }

    @Test
    fun `the card being edited cannot be clicked or swapped away`() {
        for ((action, button, decision) in all(SlotKind.PROTECTED_CARD, protectedButton = 3)) {
            assertEquals(Decision.IGNORE, decision, "$action/$button")
        }
        for (kind in SlotKind.entries) {
            assertEquals(Decision.IGNORE, GhostSlotPolicy.decide(kind, SlotActionType.SWAP, 3, true, protectedHotbarButton = 3), "$kind")
            assertEquals(Decision.IGNORE, GhostSlotPolicy.decide(kind, SlotActionType.SWAP, 40, true, protectedHotbarButton = 40), "$kind")
        }
    }

    @Test
    fun `shift-click from the player copies, never moves`() {
        assertEquals(Decision.COPY_TO_GHOST, GhostSlotPolicy.decide(SlotKind.PLAYER, SlotActionType.QUICK_MOVE, 0, true, -1))
        assertEquals(Decision.IGNORE, GhostSlotPolicy.decide(SlotKind.PLAYER, SlotActionType.QUICK_MOVE, 0, false, -1))
    }

    @Test
    fun `behavior-only roles leave phantom slots inert`() {
        for ((action, button, decision) in all(SlotKind.GHOST, usesFilter = false)) {
            assertEquals(Decision.IGNORE, decision, "$action/$button")
        }
    }

    @Test
    fun `player inventory keeps ordinary clicks`() {
        assertEquals(Decision.VANILLA, GhostSlotPolicy.decide(SlotKind.PLAYER, SlotActionType.PICKUP, 0, true, -1))
        assertEquals(Decision.VANILLA, GhostSlotPolicy.decide(SlotKind.PLAYER, SlotActionType.SWAP, 2, true, 5))
        assertEquals(Decision.VANILLA, GhostSlotPolicy.decide(SlotKind.OUTSIDE, SlotActionType.PICKUP, 0, true, -1))
    }

    /**
     * Applies every decision that does not defer to vanilla to a toy model (cursor, player stacks,
     * phantom slots) and checks the player's real item total never changes.
     */
    @Test
    fun `no non-vanilla decision changes the player's item total`() {
        for (kind in listOf(SlotKind.GHOST, SlotKind.PROTECTED_CARD, SlotKind.PLAYER, SlotKind.OUTSIDE)) {
            for ((action, button, decision) in all(kind)) {
                if (decision == Decision.VANILLA) continue
                val model = Model(cursor = 5, player = mutableListOf(64, 64, 1), ghosts = MutableList(9) { 0 })
                val before = model.realTotal()
                model.apply(decision, ghostIndex = 0, playerIndex = 1)
                assertEquals(before, model.realTotal(), "$kind/$action/$button -> $decision")
            }
        }
    }

    private class Model(var cursor: Int, val player: MutableList<Int>, val ghosts: MutableList<Int>) {
        fun realTotal(): Int = cursor + player.sum()

        fun apply(decision: Decision, ghostIndex: Int, playerIndex: Int) {
            when (decision) {
                Decision.IGNORE, Decision.VANILLA -> Unit
                Decision.SET_GHOST_FROM_CURSOR -> ghosts[ghostIndex] = if (cursor > 0) 1 else 0
                Decision.CLEAR_GHOST -> ghosts[ghostIndex] = 0
                Decision.COPY_TO_GHOST -> {
                    val free = ghosts.indexOfFirst { it == 0 }
                    if (free >= 0 && player[playerIndex] > 0) ghosts[free] = 1
                }
            }
        }
    }
}
