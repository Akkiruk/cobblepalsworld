package com.cobblepalsworld.runtime

/**
 * Pure timing maths for the Command Post loop, unit-tested with a fake clock.
 *
 * Two cadences: dispatch (read cards, resolve the crew, pick workers) every [DISPATCH_INTERVAL_TICKS],
 * and each worker on its own short interval (config tickInterval, 5 by default). A worker also wakes
 * exactly at the next deadline it is waiting on (cooldown end, arrival delay end, retry), so cooldowns
 * are not rounded up to a cadence and Speed and mastery perks change the real job rate.
 */
object WorkScheduler {
    const val DISPATCH_INTERVAL_TICKS = 20L
    const val NO_WAKE = Long.MAX_VALUE

    fun workerInterval(baseInterval: Int, playersNear: Boolean, distantMultiplier: Int, eco: Boolean, ecoMultiplier: Int): Long {
        var interval = baseInterval.coerceAtLeast(1).toLong()
        if (!playersNear) interval *= distantMultiplier.coerceAtLeast(1)
        if (eco) interval *= ecoMultiplier.coerceAtLeast(1)
        return interval
    }

    fun dispatchInterval(playersNear: Boolean, distantMultiplier: Int): Long =
        if (playersNear) DISPATCH_INTERVAL_TICKS else DISPATCH_INTERVAL_TICKS * distantMultiplier.coerceAtLeast(1)

    /** One interval from [now], or [wakeHint] when that comes sooner (and is in the future). */
    fun nextRun(now: Long, interval: Long, wakeHint: Long = NO_WAKE): Long {
        val regular = now + interval.coerceAtLeast(1)
        return if (wakeHint > now && wakeHint < regular) wakeHint else regular
    }

    /** The earliest of [deadlines] strictly after [now], or [NO_WAKE]. */
    fun earliestAfter(now: Long, vararg deadlines: Long): Long {
        var best = NO_WAKE
        for (deadline in deadlines) if (deadline > now && deadline < best) best = deadline
        return best
    }

    /** Game ticks since [lastRun]; 0 on the first run or after a clock jump backwards. */
    fun elapsedSince(now: Long, lastRun: Long): Long =
        if (lastRun == Long.MIN_VALUE || lastRun > now) 0L else now - lastRun
}
