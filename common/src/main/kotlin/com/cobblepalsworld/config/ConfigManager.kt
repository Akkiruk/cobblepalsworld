package com.cobblepalsworld.config

import com.cobblepalsworld.CobblePalsWorld
import com.google.gson.GsonBuilder
import net.minecraft.util.PathUtil
import java.nio.file.Files
import java.nio.file.Path

object ConfigManager {
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private lateinit var configPath: Path

    var config: CobblePalsConfig = CobblePalsConfig()
        private set

    fun init(configDir: Path) {
        configPath = configDir.resolve("cobblepalsworld.json")
        load()
    }

    fun load() {
        try {
            if (Files.exists(configPath)) {
                config = parse(Files.readString(configPath))
            } else {
                config = CobblePalsConfig.withDefaults()
                save()
            }
        } catch (e: Exception) {
            CobblePalsWorld.LOGGER.error("Failed to load config, using defaults", e)
            config = CobblePalsConfig.withDefaults()
        }
    }

    /**
     * Parses and validates a config file's text: numeric limits applied, tag types missing from the
     * file filled with defaults. Pure, so it is unit-tested without a config directory.
     */
    fun parse(json: String): CobblePalsConfig {
        val parsed = gson.fromJson(json, CobblePalsConfig::class.java) ?: return CobblePalsConfig.withDefaults()
        val tags = (parsed.tags as MutableMap<String, CobblePalsConfig.TagConfig>?)?.toMutableMap() ?: mutableMapOf()
        for ((id, defaults) in CobblePalsConfig.TAG_DEFAULTS) tags.putIfAbsent(id, defaults)
        return parsed.copy(general = (parsed.general ?: CobblePalsConfig.GeneralConfig()).validated(), tags = tags)
    }

    fun toJson(config: CobblePalsConfig): String = gson.toJson(config)

    fun save() {
        try {
            Files.createDirectories(configPath.parent)
            Files.writeString(configPath, toJson(config))
        } catch (e: Exception) {
            CobblePalsWorld.LOGGER.error("Failed to save config", e)
        }
    }
}
