package com.cobblepalsworld.networking

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class PacketRulesTest {
    private val owner = UUID.fromString("00000000-0000-0000-0000-00000000000a")
    private val stranger = UUID.fromString("00000000-0000-0000-0000-00000000000b")

    private var loadedCalls = 0
    private var postCalls = 0

    private fun facts(
        player: UUID = owner,
        op: Boolean = false,
        screen: Boolean = true,
        distanceSq: Double = 4.0,
        loaded: Boolean = true,
        post: PacketRules.PostInfo? = PacketRules.PostInfo(owner)
    ) = PacketRules.Facts(
        player = player,
        isOperator = op,
        screenOpenForPos = screen,
        distanceSq = distanceSq,
        isLoaded = { loadedCalls++; loaded },
        post = { postCalls++; post }
    )

    @Test
    fun `owner with the screen open and in reach passes for read and mutate`() {
        assertNull(PacketRules.evaluate(facts(), PacketAccess.READ))
        assertNull(PacketRules.evaluate(facts(), PacketAccess.MUTATE))
    }

    @Test
    fun `no screen open is rejected before the world is touched`() {
        assertEquals(PacketRejection.NO_SCREEN, PacketRules.evaluate(facts(screen = false), PacketAccess.READ))
        assertEquals(0, loadedCalls)
        assertEquals(0, postCalls)
    }

    @Test
    fun `too far is rejected before the world is touched`() {
        assertEquals(PacketRejection.TOO_FAR, PacketRules.evaluate(facts(distanceSq = PacketRules.MAX_REACH_SQ + 0.01), PacketAccess.MUTATE))
        assertEquals(0, loadedCalls)
        assertEquals(0, postCalls)
    }

    @Test
    fun `exactly at reach passes`() {
        assertNull(PacketRules.evaluate(facts(distanceSq = PacketRules.MAX_REACH_SQ), PacketAccess.MUTATE))
    }

    @Test
    fun `unloaded chunk is rejected and the block is never read`() {
        assertEquals(PacketRejection.NOT_LOADED, PacketRules.evaluate(facts(loaded = false), PacketAccess.READ))
        assertEquals(1, loadedCalls)
        assertEquals(0, postCalls)
    }

    @Test
    fun `no post at the position is rejected`() {
        assertEquals(PacketRejection.NOT_A_POST, PacketRules.evaluate(facts(post = null), PacketAccess.READ))
    }

    @Test
    fun `someone else's post is rejected for read and mutate`() {
        assertEquals(PacketRejection.NOT_OWNER, PacketRules.evaluate(facts(player = stranger), PacketAccess.READ))
        assertEquals(PacketRejection.NOT_OWNER, PacketRules.evaluate(facts(player = stranger), PacketAccess.MUTATE))
    }

    @Test
    fun `operators may manage any post`() {
        assertNull(PacketRules.evaluate(facts(player = stranger, op = true), PacketAccess.MUTATE))
    }

    @Test
    fun `ownerless posts can be viewed but never mutated, and are never claimed`() {
        val ownerless = PacketRules.PostInfo(null)
        assertNull(PacketRules.evaluate(facts(player = stranger, post = ownerless), PacketAccess.READ))
        assertEquals(PacketRejection.OWNERLESS, PacketRules.evaluate(facts(player = stranger, post = ownerless), PacketAccess.MUTATE))
        assertNull(ownerless.owner)
    }

    @Test
    fun `operator status does not bypass screen, reach or loaded checks`() {
        assertEquals(PacketRejection.NO_SCREEN, PacketRules.evaluate(facts(op = true, screen = false), PacketAccess.MUTATE))
        assertEquals(PacketRejection.TOO_FAR, PacketRules.evaluate(facts(op = true, distanceSq = 1e6), PacketAccess.MUTATE))
        assertEquals(PacketRejection.NOT_LOADED, PacketRules.evaluate(facts(op = true, loaded = false), PacketAccess.MUTATE))
    }

    @Test
    fun `full guard table`() {
        data class Row(val screen: Boolean, val far: Boolean, val loaded: Boolean, val isOwner: Boolean, val expected: PacketRejection?)
        val rows = listOf(
            Row(true, false, true, true, null),
            Row(false, false, true, true, PacketRejection.NO_SCREEN),
            Row(true, true, true, true, PacketRejection.TOO_FAR),
            Row(true, false, false, true, PacketRejection.NOT_LOADED),
            Row(true, false, true, false, PacketRejection.NOT_OWNER),
            Row(false, true, false, false, PacketRejection.NO_SCREEN)
        )
        for (row in rows) {
            val result = PacketRules.evaluate(
                facts(player = if (row.isOwner) owner else stranger, screen = row.screen, distanceSq = if (row.far) 100.0 else 1.0, loaded = row.loaded),
                PacketAccess.MUTATE
            )
            assertEquals(row.expected, result, row.toString())
        }
        assertFalse(rows.isEmpty())
    }
}
