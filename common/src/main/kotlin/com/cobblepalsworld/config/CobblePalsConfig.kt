package com.cobblepalsworld.config

import com.cobblepalsworld.tag.TagType

data class CobblePalsConfig(
    val general: GeneralConfig = GeneralConfig(),
    val tags: MutableMap<String, TagConfig> = mutableMapOf()
) {
    data class GeneralConfig(
        /** How often (game ticks) each worker runs while a player is near. Workers also wake exactly at their deadlines. */
        val tickInterval: Int = 5,
        /** Full-speed worker ticking radius around a Command Post. */
        val nearbyPlayerRange: Int = 48,
        /** Multiplier on the worker and dispatch intervals when nobody is near the post. */
        val distantTickMultiplier: Int = 4,
        val idleSearchRetryTicks: Int = 20,
        val maxWorkersPerPasture: Int = 16,
        val inventoryBstDivisor: Int = 100,
        val inventoryMinSlots: Int = 3,
        val inventoryMaxSlots: Int = 9,
        val workCooldownTicks: Int = 40,
        val arrivalDelayTicks: Int = 30,
        /** Ticks of idle before entering eco mode (default ~10s). */
        val ecoTimeoutTicks: Int = 200,
        /** Interval multiplier for an idle worker in eco mode (4x = every 20 ticks instead of 5). */
        val ecoTickMultiplier: Int = 4,
        /** How long (ticks) to cache a found container position before re-searching. */
        val containerCacheTicks: Int = 100,
        /** How many new pathing starts one Command Post may trigger in a single tick pass. */
        val maxPathStartsPerPastureTick: Int = 3,
        /** Server-wide cap for fresh pathing starts, preventing many loaded worksites from stampeding at once. */
        val maxGlobalPathStartsPerTick: Int = 64,
        /** Minimum ticks between unchanged worker visual packets for a Command Post. */
        val visualUpdateIntervalTicks: Int = 10
    ) {
        fun validated() = GeneralConfig(
            tickInterval = tickInterval.coerceAtLeast(1),
            nearbyPlayerRange = nearbyPlayerRange.coerceAtLeast(8),
            distantTickMultiplier = distantTickMultiplier.coerceAtLeast(1),
            idleSearchRetryTicks = idleSearchRetryTicks.coerceAtLeast(tickInterval.coerceAtLeast(1)),
            // A server may lower the cap (it used to be forced to at least 16).
            maxWorkersPerPasture = maxWorkersPerPasture.coerceIn(1, MAX_WORKERS_PER_POST),
            inventoryBstDivisor = inventoryBstDivisor.coerceAtLeast(1),
            inventoryMinSlots = inventoryMinSlots.coerceAtLeast(1),
            inventoryMaxSlots = inventoryMaxSlots.coerceAtLeast(inventoryMinSlots.coerceAtLeast(1)),
            workCooldownTicks = workCooldownTicks.coerceAtLeast(1),
            arrivalDelayTicks = arrivalDelayTicks.coerceAtLeast(0),
            ecoTimeoutTicks = ecoTimeoutTicks.coerceAtLeast(1),
            ecoTickMultiplier = ecoTickMultiplier.coerceAtLeast(1),
            containerCacheTicks = containerCacheTicks.coerceAtLeast(MIN_CONTAINER_CACHE_TICKS),
            maxPathStartsPerPastureTick = maxPathStartsPerPastureTick.coerceAtLeast(1),
            maxGlobalPathStartsPerTick = if (maxGlobalPathStartsPerTick <= 0) 64 else maxGlobalPathStartsPerTick,
            visualUpdateIntervalTicks = if (visualUpdateIntervalTicks <= 0) 10 else visualUpdateIntervalTicks
        )

        companion object {
            const val MAX_WORKERS_PER_POST = 64
            const val MIN_CONTAINER_CACHE_TICKS = 20
        }
    }

    data class TagConfig(
        val enabled: Boolean = true,
        val range: Int = 8,
        val maxItemsPerTrip: Int = 64
    )

    fun getTagConfig(type: TagType): TagConfig {
        val direct = tags[type.id]
        if (direct != null) return direct
        return TAG_DEFAULTS[type.id] ?: TagConfig()
    }

    companion object {
        val TAG_DEFAULTS = mapOf(
            "breaker" to TagConfig(enabled = true, range = 8),
            "harvester" to TagConfig(enabled = true, range = 8),
            "vacuum" to TagConfig(enabled = true, range = 8),
            "sender" to TagConfig(enabled = true, range = 32),
            "puller" to TagConfig(enabled = true, range = 32),
            "distributor" to TagConfig(enabled = true, range = 32, maxItemsPerTrip = 16),
            "dropper" to TagConfig(enabled = true, range = 32, maxItemsPerTrip = 16),
            "void" to TagConfig(enabled = true, range = 32, maxItemsPerTrip = 16),
            "activator" to TagConfig(enabled = true, range = 8),
            "crafter" to TagConfig(enabled = true, range = 8),
            "fighter" to TagConfig(enabled = true, range = 8)
        )

        fun withDefaults(): CobblePalsConfig {
            return CobblePalsConfig(tags = TAG_DEFAULTS.toMutableMap())
        }
    }
}
