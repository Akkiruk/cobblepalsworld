package com.cobblepalsworld.persistence

import net.minecraft.nbt.NbtCompound
import net.minecraft.nbt.NbtElement
import net.minecraft.nbt.NbtList
import org.apache.logging.log4j.LogManager

/**
 * Versioned migration pipeline for the mod's world save data.
 *
 * Every save written by [CobblePalsSaveData] carries a `SaveVersion` integer. Saves written before
 * versioning existed are version 1. Each step rewrites the previous structure in place, so a save
 * from any older version is brought up to date in one load. Steps work on raw NBT only (no game
 * registries), which keeps them unit-testable without booting Minecraft.
 *
 * A save newer than [CURRENT_VERSION] is never migrated or loaded: [CobblePalsSaveData] keeps the
 * raw compound and writes it back untouched, so a downgrade cannot destroy data.
 */
object SaveMigrations {
    private val LOGGER = LogManager.getLogger("cobblepalsworld/save")

    /** Bump whenever the persisted NBT structure changes. */
    const val CURRENT_VERSION = 3

    /** Version assigned to saves written before the version field existed. */
    private const val LEGACY_VERSION = 1

    const val VERSION_KEY = "SaveVersion"

    /** Assignment-mode names in the order the v1/v2 ordinals used. */
    private val LEGACY_MODE_NAMES = listOf("GENERAL", "PREFERRED", "RESERVED")

    fun interface SaveMigration {
        /** Rewrites [nbt] in place from `fromVersion` to `fromVersion + 1`. */
        fun migrate(nbt: NbtCompound)
    }

    /** migrations[v] upgrades a save from version v to v + 1. */
    private val migrations = mapOf(
        // 1 -> 2: legacy profiles default AllowFallback=true when absent; make that explicit.
        1 to SaveMigration { nbt ->
            if (nbt.contains("WorkerProfiles", NbtElement.COMPOUND_TYPE.toInt())) {
                val profiles = nbt.getCompound("WorkerProfiles")
                for (key in profiles.keys.toList()) {
                    val profile = profiles.getCompound(key)
                    if (!profile.contains("AllowFallback")) {
                        profile.putBoolean("AllowFallback", true)
                        profiles.put(key, profile)
                    }
                }
            }
        },
        // 2 -> 3: assignment modes by name instead of enum ordinal, and manual (non-Command-Post)
        // assignments are retired: their role card, augments and carried cargo are queued for
        // return to the owner instead of being kept as an assignment that can never run.
        2 to SaveMigration { nbt ->
            migrateModesToNames(nbt)
            retireManualAssignments(nbt)
        }
    )

    fun versionOf(nbt: NbtCompound): Int =
        if (nbt.contains(VERSION_KEY)) nbt.getInt(VERSION_KEY) else LEGACY_VERSION

    fun isNewerThanSupported(nbt: NbtCompound): Boolean = versionOf(nbt) > CURRENT_VERSION

    fun stamp(nbt: NbtCompound) {
        nbt.putInt(VERSION_KEY, CURRENT_VERSION)
    }

    /**
     * Upgrades [nbt] in place to [CURRENT_VERSION] and stamps it. Returns the version the save was
     * loaded at. A save newer than this build is left untouched.
     */
    fun upgrade(nbt: NbtCompound): Int {
        val loadedVersion = versionOf(nbt)
        if (loadedVersion > CURRENT_VERSION) {
            LOGGER.error(
                "CobblePals World save data is version {} but this build understands up to {}. " +
                    "It will not be loaded or overwritten; update the mod to use it.",
                loadedVersion, CURRENT_VERSION
            )
            return loadedVersion
        }
        var version = loadedVersion
        while (version < CURRENT_VERSION) {
            val step = migrations[version] ?: error("Missing save migration step $version -> ${version + 1}")
            step.migrate(nbt)
            version++
        }
        if (loadedVersion < CURRENT_VERSION) {
            stamp(nbt)
            LOGGER.info("Migrated CobblePals World save data from version {} to {}", loadedVersion, CURRENT_VERSION)
        }
        return loadedVersion
    }

    /**
     * Reads an assignment mode written either as a name (v3+) or as a legacy ordinal. Unknown
     * values fall back to GENERAL.
     */
    fun readModeName(compound: NbtCompound, key: String): String {
        if (compound.contains(key, NbtElement.STRING_TYPE.toInt())) {
            val name = compound.getString(key)
            return if (name in LEGACY_MODE_NAMES) name else LEGACY_MODE_NAMES[0]
        }
        if (compound.contains(key, NbtElement.NUMBER_TYPE.toInt())) {
            return LEGACY_MODE_NAMES.getOrElse(compound.getInt(key)) { LEGACY_MODE_NAMES[0] }
        }
        return LEGACY_MODE_NAMES[0]
    }

    private fun migrateModesToNames(nbt: NbtCompound) {
        if (nbt.contains("Assignments", NbtElement.COMPOUND_TYPE.toInt())) {
            val assignments = nbt.getCompound("Assignments")
            for (key in assignments.keys.toList()) {
                val tag = assignments.getCompound(key)
                if (tag.contains("AssignmentMode")) {
                    tag.putString("AssignmentMode", readModeName(tag, "AssignmentMode"))
                }
            }
        }
        if (nbt.contains("WorkerProfiles", NbtElement.COMPOUND_TYPE.toInt())) {
            val profiles = nbt.getCompound("WorkerProfiles")
            for (key in profiles.keys.toList()) {
                val profile = profiles.getCompound(key)
                if (profile.contains("Mode")) {
                    profile.putString("Mode", readModeName(profile, "Mode"))
                }
            }
        }
    }

    private fun retireManualAssignments(nbt: NbtCompound) {
        if (!nbt.contains("Assignments", NbtElement.COMPOUND_TYPE.toInt())) return
        val assignments = nbt.getCompound("Assignments")
        val inventories = nbt.getCompound("Inventories")
        val owners = crewOwners(nbt)
        val returns = pendingReturnsList(nbt)

        for (key in assignments.keys.toList()) {
            val tag = assignments.getCompound(key)
            if (tag.contains("ControllerDimension")) continue
            val pokemonId = runCatching { java.util.UUID.fromString(key) }.getOrNull()
            assignments.remove(key)
            if (pokemonId == null) {
                LOGGER.warn("Dropping manual assignment with unreadable id {}", key)
                continue
            }
            val items = if (inventories.contains(key, NbtElement.COMPOUND_TYPE.toInt())) {
                val items = inventoryItems(inventories.getCompound(key))
                inventories.remove(key)
                items
            } else {
                NbtList()
            }
            returns.add(PendingReturnCodec.entry(pokemonId, owners[pokemonId], card = tag, items = items))
        }
        if (nbt.contains("Inventories")) nbt.put("Inventories", inventories)
        nbt.put(PendingReturnCodec.LIST_KEY, returns)
    }

    /** The raw item compounds of one saved cargo inventory, in slot order. */
    internal fun inventoryItems(inventory: NbtCompound): NbtList {
        val out = NbtList()
        val items = inventory.getList("Items", NbtElement.COMPOUND_TYPE.toInt())
        for (index in 0 until items.size) {
            val item = items.getCompound(index).get("Item") ?: continue
            out.add(item.copy())
        }
        return out
    }

    internal fun pendingReturnsList(nbt: NbtCompound): NbtList =
        if (nbt.contains(PendingReturnCodec.LIST_KEY, NbtElement.LIST_TYPE.toInt())) {
            nbt.getList(PendingReturnCodec.LIST_KEY, NbtElement.COMPOUND_TYPE.toInt())
        } else {
            NbtList()
        }

    /** Pokemon id -> owner id from the saved Command Post crews. */
    internal fun crewOwners(nbt: NbtCompound): Map<java.util.UUID, java.util.UUID> {
        val owners = mutableMapOf<java.util.UUID, java.util.UUID>()
        val crews = nbt.getList("CommandPostCrews", NbtElement.COMPOUND_TYPE.toInt())
        for (index in 0 until crews.size) {
            val members = crews.getCompound(index).getList("Pokemon", NbtElement.COMPOUND_TYPE.toInt())
            for (memberIndex in 0 until members.size) {
                val member = members.getCompound(memberIndex)
                if (member.containsUuid("PokemonId") && member.containsUuid("OwnerUuid")) {
                    owners[member.getUuid("PokemonId")] = member.getUuid("OwnerUuid")
                }
            }
        }
        return owners
    }
}

/** NBT shape of one pending return. Pure NBT, shared by the migration and [PendingReturns]. */
object PendingReturnCodec {
    const val LIST_KEY = "PendingReturns"
    const val POKEMON_ID = "PokemonId"
    const val OWNER = "Owner"
    const val CARD = "Card"
    const val ITEMS = "Items"

    fun entry(pokemonId: java.util.UUID, owner: java.util.UUID?, card: NbtCompound?, items: NbtList): NbtCompound {
        val entry = NbtCompound()
        entry.putUuid(POKEMON_ID, pokemonId)
        owner?.let { entry.putUuid(OWNER, it) }
        card?.let { entry.put(CARD, it.copy()) }
        entry.put(ITEMS, items)
        return entry
    }
}
