package com.cobblepalsworld.behavior

/** Pure pacing maths, shared by the engine and its unit tests. */
object WorkPacing {
    /** Floor for the default cooldown. Behaviors may still override below it (Breaker). */
    const val MIN_COOLDOWN_TICKS = 5L

    /**
     * Effective work cooldown in game ticks: config base x Speed augment x mastery perk, rounded.
     * The engine wakes a worker exactly when its cooldown ends, so every distinct result here is a
     * distinct job rate (the old 21-tick dispatch gate rounded most of them to the same lap).
     */
    fun cooldownTicks(baseTicks: Int, speedMultiplier: Double, masteryMultiplier: Double): Long =
        Math.round(baseTicks.coerceAtLeast(1) * speedMultiplier * masteryMultiplier).coerceAtLeast(MIN_COOLDOWN_TICKS)
}
