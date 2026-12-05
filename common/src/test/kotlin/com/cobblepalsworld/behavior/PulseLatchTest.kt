package com.cobblepalsworld.behavior

import com.cobblepalsworld.behavior.state.PulseLatch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PulseLatchTest {

    /** Runs a job of [legTicks] busy ticks through the latch; returns how many jobs started. */
    private fun runEdges(edges: Int, legTicks: Int = 4, cooldownTicks: Int = 3): Int {
        val latch = PulseLatch()
        var jobs = 0
        var busy = 0
        var cooldown = 0
        repeat(edges) {
            latch.onRisingEdge()
            // Plenty of ticks after each edge so any extra job would show up.
            repeat(40) {
                val idleBefore = busy == 0
                if (latch.isOpen && idleBefore && cooldown == 0) {
                    jobs++
                    busy = legTicks
                }
                if (busy > 0) {
                    busy--
                    if (busy == 0) cooldown = cooldownTicks
                } else if (cooldown > 0) {
                    cooldown--
                }
                latch.afterTick(workerIdle = busy == 0, planMissed = false)
            }
        }
        return jobs
    }

    @Test
    fun `one full job per rising edge`() {
        assertEquals(1, runEdges(1))
        assertEquals(3, runEdges(3))
    }

    @Test
    fun `closed until the first edge`() {
        assertFalse(PulseLatch().isOpen)
    }

    @Test
    fun `a pulse with no work available is spent`() {
        val latch = PulseLatch()
        latch.onRisingEdge()
        assertTrue(latch.isOpen)
        latch.afterTick(workerIdle = true, planMissed = true)
        assertFalse(latch.isOpen)
    }

    @Test
    fun `waiting out a cooldown does not spend the pulse`() {
        val latch = PulseLatch()
        latch.onRisingEdge()
        repeat(5) { latch.afterTick(workerIdle = true, planMissed = false) }
        assertTrue(latch.isOpen)
        assertEquals(PulseLatch.Stage.ARMED, latch.stage)
    }

    @Test
    fun `a job that starts and finishes within one tick still spends the pulse`() {
        val latch = PulseLatch()
        latch.onRisingEdge()
        latch.onJobStarted()
        latch.afterTick(workerIdle = true, planMissed = false)
        assertFalse(latch.isOpen)
    }

    @Test
    fun `an edge during a job is queued once`() {
        val latch = PulseLatch()
        latch.onRisingEdge()
        latch.afterTick(workerIdle = false, planMissed = false)
        assertEquals(PulseLatch.Stage.RUNNING, latch.stage)
        latch.onRisingEdge()
        latch.onRisingEdge()
        latch.afterTick(workerIdle = true, planMissed = false)
        assertEquals(PulseLatch.Stage.ARMED, latch.stage)
        latch.afterTick(workerIdle = false, planMissed = false)
        latch.afterTick(workerIdle = true, planMissed = false)
        assertFalse(latch.isOpen)
    }
}
