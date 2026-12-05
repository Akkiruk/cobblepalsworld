package com.cobblepalsworld.logistics.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SlotsAndCargoTest {
    private val ore = K("ore")
    private val coal = K("coal")
    private val ingot = K("ingot")
    private val pick = K("pick", maxStackSize = 1)
    private val pearl = K("pearl", maxStackSize = 16)

    // Furnace-like: slot 0 input, 1 fuel, 2 output. Top sees [0], sides see [1], bottom sees [2].
    private fun furnace(visible: IntArray) = ArraySlots(
        size = 3,
        visible = visible,
        insertRule = { slot, key -> when (slot) { 0 -> true; 1 -> key == coal; else -> false } },
        extractRule = { slot, _ -> slot == 2 }
    )

    @Test
    fun `top of a furnace takes input only`() {
        val top = furnace(intArrayOf(0))
        assertEquals(64, top.insert(ore, 64, Mode.COMMIT))
        assertEquals(0, top.insert(coal, 10, Mode.SIMULATE), "input slot is full of ore")
        assertEquals(64, top.total(ore))
        assertEquals(0, top.extract(ore, 64, Mode.SIMULATE), "input is not extractable")
        assertTrue(top.contents().isEmpty())
    }

    @Test
    fun `side of a furnace takes fuel only`() {
        val side = furnace(intArrayOf(1))
        assertEquals(0, side.insert(ore, 10, Mode.COMMIT))
        assertEquals(10, side.insert(coal, 10, Mode.COMMIT))
    }

    @Test
    fun `bottom of a furnace gives output only`() {
        val bottom = furnace(intArrayOf(2))
        bottom.set(2, ingot, 12)
        assertEquals(0, bottom.insert(ingot, 5, Mode.SIMULATE))
        assertEquals(listOf(ItemView(ingot, 12)), bottom.contents())
        assertEquals(12, bottom.extract(ingot, 64, Mode.COMMIT))
        assertNull(bottom.keys[2])
    }

    @Test
    fun `simulate never writes and matches commit`() {
        val slots = ArraySlots(size = 4, maxPerSlot = 64)
        slots.set(1, ore, 60)
        val sim = slots.insert(ore, 200, Mode.SIMULATE)
        assertEquals(0, slots.writes)
        assertEquals(sim, slots.insert(ore, 200, Mode.COMMIT))
        assertEquals(4 + 64 * 3, sim)
    }

    @Test
    fun `insert tops up existing stacks before empty slots`() {
        val slots = ArraySlots(size = 3, maxPerSlot = 64)
        slots.set(2, ore, 60)
        assertEquals(10, slots.insert(ore, 10, Mode.COMMIT))
        assertEquals(64, slots.counts[2])
        assertEquals(6, slots.counts[0])
        assertNull(slots.keys[1])
    }

    @Test
    fun `max count per stack of one`() {
        val slots = ArraySlots(size = 3, maxPerSlot = 1)
        assertEquals(3, slots.insert(ore, 10, Mode.COMMIT))
        assertTrue(slots.counts.all { it == 1 })
    }

    @Test
    fun `item max stack size bounds the slot`() {
        assertEquals(2, ArraySlots(size = 2, maxPerSlot = 99).insert(pick, 5, Mode.COMMIT))
        assertEquals(32, ArraySlots(size = 2, maxPerSlot = 99).insert(pearl, 40, Mode.COMMIT))
    }

    @Test
    fun `slot validity refusal blocks inserts`() {
        val slots = ArraySlots(size = 2, insertRule = { _, _ -> false })
        assertEquals(0, slots.insert(ore, 5, Mode.COMMIT))
        assertEquals(0, slots.writes)
    }

    @Test
    fun `extract walks several slots and contents merge per key`() {
        val slots = ArraySlots(size = 3)
        slots.set(0, ore, 10)
        slots.set(1, coal, 5)
        slots.set(2, ore, 7)
        assertEquals(listOf(ItemView(ore, 17), ItemView(coal, 5)), slots.contents())
        assertEquals(15, slots.extract(ore, 15, Mode.COMMIT))
        assertEquals(2, slots.total(ore))
    }

    @Test
    fun `invalid slotted endpoint refuses everything`() {
        val slots = ArraySlots(size = 2).apply { set(0, ore, 5); valid = false }
        assertEquals(0, slots.insert(ore, 5, Mode.COMMIT))
        assertEquals(0, slots.extract(ore, 5, Mode.COMMIT))
        assertTrue(slots.contents().isEmpty())
    }

    @Test
    fun `flush fires once and only after writes`() {
        val slots = ArraySlots(size = 2)
        slots.flush()
        assertEquals(0, slots.flushed)
        Transfers.move(MemEndpoint(ore to 5), slots, 64, { true }, RecordingSink(), null)
        assertEquals(1, slots.flushed)
    }

    @Test
    fun `transfer into a sided furnace sends only what the face accepts`() {
        val from = MemEndpoint(ore to 64, coal to 64)
        val top = furnace(intArrayOf(0))
        val result = Transfers.move(from, top, 1000, { true }, RecordingSink(), null)
        assertEquals(64, result.moved)
        assertEquals(64, from.count(coal))
        assertEquals(0, from.count(ore))
    }

    @Test
    fun `cargo bag enforces its slot limit and merges stacks`() {
        val bag = CargoBag(slotLimit = 2)
        assertEquals(100, bag.insert(ore, 100, Mode.COMMIT))
        assertEquals(28, bag.insert(ore, 64, Mode.COMMIT), "only the second stack has room")
        assertEquals(0, bag.insert(coal, 1, Mode.SIMULATE), "no free slot for a new key")
        assertEquals(listOf(ItemView(ore, 128)), bag.contents())
    }

    @Test
    fun `cargo bag slot accounting`() {
        val bag = CargoBag(slotLimit = 3)
        assertEquals(100, bag.insert(ore, 100, Mode.COMMIT))
        assertEquals(2, bag.usedSlots())
        assertEquals(50, bag.insert(ore, 50, Mode.SIMULATE), "second stack plus the free slot")
        assertEquals(16, bag.insert(pearl, 40, Mode.COMMIT), "one slot left, pearls stack to 16")
        assertEquals(0, bag.insert(pick, 1, Mode.SIMULATE))
        assertEquals(28, bag.insert(ore, 28, Mode.COMMIT))
        assertEquals(3, bag.usedSlots())
        assertEquals(128 + 16, bag.totalCount())
    }

    @Test
    fun `cargo bag non stackables use one slot each`() {
        val bag = CargoBag(slotLimit = 3)
        assertEquals(3, bag.insert(pick, 5, Mode.COMMIT))
        assertEquals(0, bag.freeSlots())
    }

    @Test
    fun `cargo bag extract and drain`() {
        val bag = CargoBag(slotLimit = 9)
        bag.insert(ore, 10, Mode.COMMIT)
        bag.insert(coal, 5, Mode.COMMIT)
        assertEquals(10, bag.extract(ore, 64, Mode.SIMULATE))
        assertEquals(10, bag.count(ore))
        assertEquals(4, bag.extract(ore, 4, Mode.COMMIT))
        assertEquals(6, bag.count(ore))
        assertEquals(listOf(ItemView(ore, 6), ItemView(coal, 5)), bag.drain())
        assertTrue(bag.isEmpty())
    }

    @Test
    fun `shrinking a cargo bag keeps items but blocks inserts`() {
        val bag = CargoBag(slotLimit = 3)
        bag.insert(pick, 3, Mode.COMMIT)
        bag.slotLimit = 1
        assertEquals(3, bag.count(pick))
        assertEquals(0, bag.insert(pick, 1, Mode.SIMULATE))
        bag.forceAdd(ore, 5)
        assertEquals(5, bag.count(ore))
    }

    @Test
    fun `cargo bag flush reports changes once`() {
        val bag = CargoBag(slotLimit = 2)
        var changes = 0
        bag.onChanged = { changes++ }
        bag.flush()
        assertEquals(0, changes)
        Transfers.move(MemEndpoint(ore to 10), bag, 64, { true }, RecordingSink(), null)
        assertEquals(1, changes)
    }

    @Test
    fun `trip plan walks its legs in order`() {
        val a = Pos(0, 64, 0)
        val b = Pos(5, 64, 5)
        val plan = TripPlan.of(TripPlan.Leg.Load(a), TripPlan.Leg.Unload(b))
        assertEquals(TripPlan.Leg.Load(a), plan.current)
        assertFalse(plan.isLastLeg)
        val next = plan.advance()!!
        assertEquals(TripPlan.Leg.Unload(b), next.current)
        assertTrue(next.isLastLeg)
        assertNull(next.advance())
        assertThrows(IllegalArgumentException::class.java) { TripPlan(emptyList()) }
    }
}
