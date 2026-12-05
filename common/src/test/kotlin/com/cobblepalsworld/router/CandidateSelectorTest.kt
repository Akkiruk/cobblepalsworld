package com.cobblepalsworld.router

import com.cobblepalsworld.assignment.CandidateSelector
import com.cobblepalsworld.assignment.CandidateSelector.Candidate
import com.cobblepalsworld.assignment.WorkerAssignmentMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class CandidateSelectorTest {
    private fun id(n: Int) = UUID(0L, n.toLong())
    private fun general(n: Int, eligible: Boolean = true) = Candidate(id(n), WorkerAssignmentMode.GENERAL, true, eligible)

    private fun dispatch(
        roster: List<Candidate>,
        cards: Set<Int>,
        cap: Int = 16,
        current: Map<Int, UUID> = emptyMap(),
        mastery: Map<UUID, Int> = emptyMap()
    ) = CandidateSelector.dispatch(9, { it in cards }, roster, { current[it] }, cap, 0) { worker, _ -> mastery[worker] ?: 0 }

    @Test
    fun `keeps the current worker of a slot`() {
        val result = dispatch(listOf(general(1), general(2)), setOf(0), current = mapOf(0 to id(2)))
        assertEquals(id(2), result.assignments[0])
        assertEquals(0, result.cursorAdvances)
    }

    @Test
    fun `reserved workers are never drafted, even as current`() {
        val reserved = Candidate(id(1), WorkerAssignmentMode.RESERVED, true, true)
        val result = dispatch(listOf(reserved, general(2)), setOf(0), current = mapOf(0 to id(1)))
        assertEquals(id(2), result.assignments[0])
    }

    @Test
    fun `preferred workers win by mastery, restricted ones only once mastered`() {
        val preferred = Candidate(id(1), WorkerAssignmentMode.PREFERRED, true, true)
        val restricted = Candidate(id(2), WorkerAssignmentMode.PREFERRED, false, true)
        val roster = listOf(general(3), preferred, restricted)
        assertEquals(id(1), dispatch(roster, setOf(0)).assignments[0])
        assertEquals(id(2), dispatch(roster, setOf(0), mastery = mapOf(id(2) to 2, id(1) to 1)).assignments[0])
    }

    @Test
    fun `general fallback is round-robin and skips ineligible and strict workers`() {
        val strict = Candidate(id(1), WorkerAssignmentMode.GENERAL, false, true)
        val roster = listOf(strict, general(2, eligible = false), general(3), general(4))
        val result = dispatch(roster, setOf(0, 1))
        assertEquals(id(3), result.assignments[0])
        assertEquals(id(4), result.assignments[1])
        assertEquals(2, result.cursorAdvances)
    }

    @Test
    fun `a worker staffs one slot only`() {
        val result = dispatch(listOf(general(1)), setOf(0, 1, 2))
        assertEquals(1, result.assignments.size)
    }

    @Test
    fun `the cap limits staffed slots and is reported`() {
        val roster = (1..6).map { general(it) }
        val capped = dispatch(roster, setOf(0, 1, 2, 3, 4), cap = 4)
        assertEquals(4, capped.assignments.size)
        assertTrue(capped.capLimited)
        assertFalse(dispatch(roster, setOf(0, 1), cap = 4).capLimited)
    }

    @Test
    fun `empty roster staffs nothing`() {
        assertNull(dispatch(emptyList(), setOf(0)).assignments[0])
    }
}
