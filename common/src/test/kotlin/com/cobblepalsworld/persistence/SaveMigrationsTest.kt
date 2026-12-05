package com.cobblepalsworld.persistence

import net.minecraft.nbt.NbtCompound
import net.minecraft.nbt.NbtElement
import net.minecraft.nbt.NbtList
import net.minecraft.nbt.NbtString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class SaveMigrationsTest {
    private val crewWorker = "11111111-1111-1111-1111-111111111111"
    private val manualWorker = "22222222-2222-2222-2222-222222222222"
    private val owner = UUID.fromString("33333333-3333-3333-3333-333333333333")

    private fun item(id: String, count: Int) = NbtCompound().apply {
        putString("id", id)
        putInt("count", count)
    }

    private fun cargo(vararg items: NbtCompound) = NbtCompound().apply {
        putInt("Size", 9)
        put("Items", NbtList().apply {
            items.forEachIndexed { slot, item ->
                add(NbtCompound().apply {
                    putByte("Slot", slot.toByte())
                    put("Item", item)
                })
            }
        })
    }

    /** A save as 3.0.0 wrote it (version 2), or as pre-versioning builds wrote it (version 1). */
    private fun legacySave(version: Int?): NbtCompound {
        val nbt = NbtCompound()
        version?.let { nbt.putInt(SaveMigrations.VERSION_KEY, it) }

        nbt.put("Assignments", NbtCompound().apply {
            put(crewWorker, NbtCompound().apply {
                putString("Type", "sender")
                putInt("AssignmentMode", 2)
                putBoolean("AllowFallback", false)
                putString("ControllerDimension", "minecraft:overworld")
                putInt("ControllerX", 40_000); putInt("ControllerY", 64); putInt("ControllerZ", -40_000)
            })
            put(manualWorker, NbtCompound().apply {
                putString("Type", "breaker")
                putInt("AssignmentMode", 0)
                put("Augments", NbtCompound().apply { putInt("speed", 2) })
                putInt("BoundX", 1); putInt("BoundY", 2); putInt("BoundZ", 3)
            })
        })
        nbt.put("WorkerProfiles", NbtCompound().apply {
            put(crewWorker, NbtCompound().apply { putInt("Mode", 1) })
        })
        nbt.put("Inventories", NbtCompound().apply {
            put(crewWorker, cargo(item("minecraft:cobblestone", 64)))
            put(manualWorker, cargo(item("minecraft:diamond", 3), item("minecraft:iron_ingot", 12)))
        })
        nbt.put("CommandPostCrews", NbtList().apply {
            add(NbtCompound().apply {
                putString("Dimension", "minecraft:overworld")
                putInt("X", 40_000); putInt("Y", 64); putInt("Z", -40_000)
                put("Pokemon", NbtList().apply {
                    add(NbtCompound().apply {
                        putUuid("PokemonId", UUID.fromString(crewWorker))
                        putUuid("OwnerUuid", owner)
                        putString("DisplayName", "Machop")
                        put("Aspects", NbtList().apply { add(NbtString.of("shiny")) })
                    })
                    add(NbtCompound().apply {
                        putUuid("PokemonId", UUID.fromString(manualWorker))
                        putUuid("OwnerUuid", owner)
                    })
                })
            })
        })
        nbt.put("Mastery", NbtCompound().apply {
            put(crewWorker, NbtCompound().apply { putLong("sender", 1234L); putLong("breaker", 7L) })
        })
        return nbt
    }

    @Test
    fun `unversioned saves are treated as legacy version 1`() {
        assertEquals(1, SaveMigrations.versionOf(NbtCompound()))
    }

    @Test
    fun `stamp writes the current version`() {
        val nbt = NbtCompound()
        SaveMigrations.stamp(nbt)
        assertEquals(SaveMigrations.CURRENT_VERSION, SaveMigrations.versionOf(nbt))
        assertEquals(3, SaveMigrations.CURRENT_VERSION)
    }

    @Test
    fun `v1 to v3 makes AllowFallback explicit and stamps the save`() {
        val nbt = legacySave(version = null)
        assertEquals(1, SaveMigrations.upgrade(nbt))
        assertEquals(SaveMigrations.CURRENT_VERSION, SaveMigrations.versionOf(nbt))
        val profile = nbt.getCompound("WorkerProfiles").getCompound(crewWorker)
        assertTrue(profile.getBoolean("AllowFallback"))
        assertEquals("PREFERRED", profile.getString("Mode"))
    }

    @Test
    fun `v2 to v3 keeps crews, Command Post assignments, cargo and mastery`() {
        for (version in listOf(null, 2)) {
            val nbt = legacySave(version)
            SaveMigrations.upgrade(nbt)

            val assignment = nbt.getCompound("Assignments").getCompound(crewWorker)
            assertEquals("sender", assignment.getString("Type"))
            assertEquals("RESERVED", assignment.getString("AssignmentMode"), "mode is stored by name, not ordinal")
            assertFalse(assignment.getBoolean("AllowFallback"))
            assertEquals(40_000, assignment.getInt("ControllerX"))

            assertEquals(64, nbt.getCompound("Inventories").getCompound(crewWorker)
                .getList("Items", NbtElement.COMPOUND_TYPE.toInt()).getCompound(0).getCompound("Item").getInt("count"))

            val crew = nbt.getList("CommandPostCrews", NbtElement.COMPOUND_TYPE.toInt())
            assertEquals(1, crew.size)
            assertEquals(2, crew.getCompound(0).getList("Pokemon", NbtElement.COMPOUND_TYPE.toInt()).size)

            val mastery = nbt.getCompound("Mastery").getCompound(crewWorker)
            assertEquals(1234L, mastery.getLong("sender"))
            assertEquals(7L, mastery.getLong("breaker"))
        }
    }

    @Test
    fun `v2 to v3 retires manual assignments and queues their card and cargo for the owner`() {
        val nbt = legacySave(version = 2)
        SaveMigrations.upgrade(nbt)

        assertFalse(nbt.getCompound("Assignments").contains(manualWorker), "manual assignment is removed")
        assertFalse(nbt.getCompound("Inventories").contains(manualWorker), "its cargo is moved, not kept twice")

        val returns = nbt.getList(PendingReturnCodec.LIST_KEY, NbtElement.COMPOUND_TYPE.toInt())
        assertEquals(1, returns.size)
        val entry = returns.getCompound(0)
        assertEquals(UUID.fromString(manualWorker), entry.getUuid(PendingReturnCodec.POKEMON_ID))
        assertEquals(owner, entry.getUuid(PendingReturnCodec.OWNER), "owner is taken from the crew record")

        val card = entry.getCompound(PendingReturnCodec.CARD)
        assertEquals("breaker", card.getString("Type"))
        assertEquals(2, card.getCompound("Augments").getInt("speed"), "augments travel with the card")
        assertEquals(3, card.getInt("BoundZ"))

        val items = entry.getList(PendingReturnCodec.ITEMS, NbtElement.COMPOUND_TYPE.toInt())
        assertEquals(2, items.size)
        assertEquals("minecraft:diamond", items.getCompound(0).getString("id"))
        assertEquals(3, items.getCompound(0).getInt("count"))
        assertEquals(12, items.getCompound(1).getInt("count"))
    }

    @Test
    fun `manual assignment without a crew record is queued with no owner`() {
        val nbt = legacySave(version = 2)
        nbt.remove("CommandPostCrews")
        SaveMigrations.upgrade(nbt)
        val entry = nbt.getList(PendingReturnCodec.LIST_KEY, NbtElement.COMPOUND_TYPE.toInt()).getCompound(0)
        assertFalse(entry.containsUuid(PendingReturnCodec.OWNER))
        assertEquals(UUID.fromString(manualWorker), entry.getUuid(PendingReturnCodec.POKEMON_ID))
    }

    @Test
    fun `migration is idempotent once at the current version`() {
        val nbt = legacySave(version = 2)
        SaveMigrations.upgrade(nbt)
        val once = nbt.copy()
        assertEquals(SaveMigrations.CURRENT_VERSION, SaveMigrations.upgrade(nbt))
        assertEquals(once, nbt)
    }

    @Test
    fun `mode names read both legacy ordinals and names`() {
        val nbt = NbtCompound().apply {
            putInt("a", 1); putString("b", "RESERVED"); putInt("c", 99); putString("d", "bogus")
        }
        assertEquals("PREFERRED", SaveMigrations.readModeName(nbt, "a"))
        assertEquals("RESERVED", SaveMigrations.readModeName(nbt, "b"))
        assertEquals("GENERAL", SaveMigrations.readModeName(nbt, "c"))
        assertEquals("GENERAL", SaveMigrations.readModeName(nbt, "d"))
        assertEquals("GENERAL", SaveMigrations.readModeName(nbt, "missing"))
    }

    @Test
    fun `upgrade does not touch newer saves`() {
        val nbt = legacySave(version = SaveMigrations.CURRENT_VERSION + 1)
        val original = nbt.copy()
        assertEquals(SaveMigrations.CURRENT_VERSION + 1, SaveMigrations.upgrade(nbt))
        assertEquals(original, nbt)
    }

    @Test
    fun `a newer save is preserved byte for byte instead of being overwritten`() {
        val nbt = legacySave(version = SaveMigrations.CURRENT_VERSION + 4)
        nbt.putString("FutureSection", "keep me")
        val original = nbt.copy()

        val data = CobblePalsSaveData.preserveIfNewer(nbt)
        assertNotNull(data)
        assertTrue(data!!.isPreservingNewerSave)
        assertEquals(original, CobblePalsSaveData.preservedCopy(data))
    }

    @Test
    fun `current and older saves are not preserved raw`() {
        assertNull(CobblePalsSaveData.preserveIfNewer(legacySave(version = 2)))
        assertNull(CobblePalsSaveData.preserveIfNewer(NbtCompound().also(SaveMigrations::stamp)))
    }
}
