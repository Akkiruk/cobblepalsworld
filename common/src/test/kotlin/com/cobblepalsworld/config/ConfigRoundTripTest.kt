package com.cobblepalsworld.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConfigRoundTripTest {

    @Test
    fun `a lowered worker cap survives save and load`() {
        val config = CobblePalsConfig.withDefaults().let { it.copy(general = it.general.copy(maxWorkersPerPasture = 4)) }
        val reloaded = ConfigManager.parse(ConfigManager.toJson(config))
        assertEquals(4, reloaded.general.maxWorkersPerPasture)
    }

    @Test
    fun `defaults are stable through validation`() {
        val defaults = CobblePalsConfig.GeneralConfig()
        assertEquals(defaults, defaults.validated())
        assertEquals(100, ConfigManager.parse("{}").general.containerCacheTicks)
    }

    @Test
    fun `missing fields take defaults and missing tag types are filled`() {
        val parsed = ConfigManager.parse("""{"general":{"workCooldownTicks":30},"tags":{}}""")
        assertEquals(30, parsed.general.workCooldownTicks)
        assertEquals(5, parsed.general.tickInterval)
        assertEquals(16, parsed.general.maxWorkersPerPasture)
        assertTrue(CobblePalsConfig.TAG_DEFAULTS.keys.all { it in parsed.tags })
    }

    @Test
    fun `nonsense values are clamped`() {
        val parsed = ConfigManager.parse(
            """{"general":{"tickInterval":0,"maxWorkersPerPasture":-3,"containerCacheTicks":1,"ecoTickMultiplier":0}}"""
        )
        assertEquals(1, parsed.general.tickInterval)
        assertEquals(1, parsed.general.maxWorkersPerPasture)
        assertEquals(CobblePalsConfig.GeneralConfig.MIN_CONTAINER_CACHE_TICKS, parsed.general.containerCacheTicks)
        assertEquals(1, parsed.general.ecoTickMultiplier)
    }
}
