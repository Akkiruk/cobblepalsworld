package com.cobblepalsworld.runtime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorkSchedulerTest {

    /**
     * A worker reduced to its timing: wait out the cooldown, settle for [arrival] ticks, work, repeat.
     * Driven by the real scheduler with a fake clock, or by the pre-3.1 fixed gate when [fixedGate] > 0.
     */
    private fun jobsIn(ticks: Long, cooldown: Long, arrival: Long = 30, interval: Long = 5, fixedGate: Long = 0): Int {
        var now = 0L
        var cooldownUntil = 0L
        var arrivalEnd = Long.MIN_VALUE
        var arriving = false
        var jobs = 0
        while (now < ticks) {
            if (!arriving && now >= cooldownUntil) {
                arriving = true
                arrivalEnd = now + arrival
            } else if (arriving && now >= arrivalEnd) {
                jobs++
                arriving = false
                cooldownUntil = now + cooldown
            }
            now = if (fixedGate > 0) {
                now + fixedGate
            } else {
                val hint = WorkScheduler.earliestAfter(now, cooldownUntil, if (arriving) arrivalEnd else Long.MIN_VALUE)
                WorkScheduler.nextRun(now, interval, hint)
            }
        }
        return jobs
    }

    @Test
    fun `cooldowns 40, 30, 20 and 10 give strictly different job rates`() {
        val tenMinutes = 20L * 60 * 10
        val rates = listOf(40L, 30L, 20L, 10L).map { jobsIn(tenMinutes, it) }
        for (i in 1 until rates.size) {
            assertTrue(rates[i] > rates[i - 1], "cooldown rates should rise as cooldown falls: $rates")
        }
        // No rounding to a cadence: a lap is exactly arrival + cooldown, 70 ticks at cooldown 40,
        // and the first job lands at tick 30.
        assertEquals(((tenMinutes - 31) / 70 + 1).toInt(), rates[0])
    }

    @Test
    fun `mastery-sized cooldown steps are observable`() {
        val tenMinutes = 20L * 60 * 10
        val novice = jobsIn(tenMinutes, 40)
        val apprentice = jobsIn(tenMinutes, 38)
        assertTrue(apprentice > novice, "38 vs 40 tick cooldown must differ ($apprentice vs $novice)")
    }

    @Test
    fun `the old 21-tick gate rounded the Apprentice perk away`() {
        val tenMinutes = 20L * 60 * 10
        assertEquals(jobsIn(tenMinutes, 40, fixedGate = 21), jobsIn(tenMinutes, 38, fixedGate = 21))
    }

    @Test
    fun `nextRun wakes at a deadline inside the interval and otherwise one interval later`() {
        assertEquals(103L, WorkScheduler.nextRun(100, 5, 103))
        assertEquals(105L, WorkScheduler.nextRun(100, 5, 105))
        assertEquals(105L, WorkScheduler.nextRun(100, 5, 400))
        assertEquals(105L, WorkScheduler.nextRun(100, 5, 100))
        assertEquals(105L, WorkScheduler.nextRun(100, 5, 50))
        assertEquals(105L, WorkScheduler.nextRun(100, 5))
    }

    @Test
    fun `earliestAfter ignores past deadlines`() {
        assertEquals(120L, WorkScheduler.earliestAfter(100, 90, 120, 150, 100))
        assertEquals(WorkScheduler.NO_WAKE, WorkScheduler.earliestAfter(100, 0, 99, 100))
    }

    @Test
    fun `distant and eco multipliers stretch the worker interval`() {
        assertEquals(5L, WorkScheduler.workerInterval(5, playersNear = true, distantMultiplier = 4, eco = false, ecoMultiplier = 4))
        assertEquals(20L, WorkScheduler.workerInterval(5, playersNear = false, distantMultiplier = 4, eco = false, ecoMultiplier = 4))
        assertEquals(20L, WorkScheduler.workerInterval(5, playersNear = true, distantMultiplier = 4, eco = true, ecoMultiplier = 4))
        assertEquals(80L, WorkScheduler.workerInterval(5, playersNear = false, distantMultiplier = 4, eco = true, ecoMultiplier = 4))
        assertEquals(1L, WorkScheduler.workerInterval(0, playersNear = true, distantMultiplier = 0, eco = false, ecoMultiplier = 0))
        assertEquals(20L, WorkScheduler.dispatchInterval(true, 4))
        assertEquals(80L, WorkScheduler.dispatchInterval(false, 4))
    }

    @Test
    fun `eco mode starts after the configured idle time in real ticks`() {
        val ecoTimeout = 200L
        var now = 0L
        var last = Long.MIN_VALUE
        var idle = 0L
        while (idle < ecoTimeout) {
            idle += WorkScheduler.elapsedSince(now, last)
            last = now
            now = WorkScheduler.nextRun(now, 5)
        }
        // About 10 seconds, not the 42 the 21-tick gate plus a 5-tick assumption produced.
        assertTrue(last in 200L..205L, "eco entered at $last")
    }

    @Test
    fun `elapsedSince is zero on the first run and after a clock jump back`() {
        assertEquals(0L, WorkScheduler.elapsedSince(100, Long.MIN_VALUE))
        assertEquals(0L, WorkScheduler.elapsedSince(100, 200))
        assertEquals(15L, WorkScheduler.elapsedSince(115, 100))
    }
}
