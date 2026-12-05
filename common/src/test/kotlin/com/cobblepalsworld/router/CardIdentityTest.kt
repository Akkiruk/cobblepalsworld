package com.cobblepalsworld.router

import com.cobblepalsworld.assignment.AssignmentChange
import com.cobblepalsworld.assignment.AssignmentDecision
import com.cobblepalsworld.assignment.CardIdentity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/** The worker must survive re-dispatch of the same card, however its filter is filled. */
class CardIdentityTest {
    private val card = CardIdentity("sender", "3f1c-tracking", revision = 7)

    private fun decide(existing: CardIdentity?, incoming: CardIdentity, sameBinding: Boolean = true, sameAugments: Boolean = true, type: String? = "sender") =
        AssignmentDecision.decide(true, type, existing, incoming, sameBinding, sameAugments)

    @Test
    fun `same card parsed twice is the same identity and does not reset`() {
        // Two parses of a card produce fresh TagInstances (filters hold ItemStacks with no equals);
        // identity only reads tracking id and revision, so they compare equal.
        val first = CardIdentity("sender", "3f1c-tracking", 7)
        val second = CardIdentity("sender", "3f1c-tracking", 7)
        assertEquals(first, second)
        assertEquals(AssignmentChange.UNCHANGED, decide(first, second))
    }

    @Test
    fun `a hundred dispatches of an unchanged card never reset`() {
        var existing: CardIdentity? = null
        var resets = 0
        repeat(100) {
            val change = if (existing == null) AssignmentChange.NEW else decide(existing, card.copy())
            if (change == AssignmentChange.RESET) resets++
            existing = card.copy()
        }
        assertEquals(0, resets)
    }

    @Test
    fun `an edited card resets exactly once`() {
        val edited = card.copy(revision = 8)
        assertEquals(AssignmentChange.RESET, decide(card, edited))
        assertEquals(AssignmentChange.UNCHANGED, decide(edited, edited.copy()))
    }

    @Test
    fun `a different card of the same role resets`() {
        assertEquals(AssignmentChange.RESET, decide(card, card.copy(trackingId = "another")))
        assertEquals(AssignmentChange.RESET, decide(card, card.copy(typeId = "puller"), type = "sender"))
    }

    @Test
    fun `augment or binding change refreshes in place without reset`() {
        assertEquals(AssignmentChange.REFRESH, decide(card, card, sameAugments = false))
        assertEquals(AssignmentChange.REFRESH, decide(card, card, sameBinding = false))
    }

    @Test
    fun `an assignment loaded from a save adopts the card instead of resetting`() {
        assertEquals(AssignmentChange.ADOPT, decide(null, card))
        assertEquals(AssignmentChange.RESET, decide(null, card, type = "puller"))
        assertEquals(AssignmentChange.RESET, decide(null, card, sameBinding = false))
    }

    @Test
    fun `untracked cards compare by their data`() {
        val a = CardIdentity("void", null, 0, untrackedData = mapOf("Filter" to listOf("minecraft:dirt")))
        val b = CardIdentity("void", null, 0, untrackedData = mapOf("Filter" to listOf("minecraft:dirt")))
        val c = CardIdentity("void", null, 0, untrackedData = mapOf("Filter" to listOf("minecraft:stone")))
        assertEquals(a, b)
        assertNotEquals(a, c)
    }

    @Test
    fun `no assignment yet is new`() {
        assertEquals(AssignmentChange.NEW, AssignmentDecision.decide(false, null, null, card, false, false))
    }
}
