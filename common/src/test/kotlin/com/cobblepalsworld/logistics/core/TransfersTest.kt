package com.cobblepalsworld.logistics.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class TransfersTest {
    private val stone = K("stone")
    private val dirt = K("dirt")
    private val sword = K("sword", maxStackSize = 1)
    private val all: (ItemKey) -> Boolean = { true }

    private fun move(from: ItemEndpoint, to: ItemEndpoint, budget: Int = Int.MAX_VALUE, filter: (ItemKey) -> Boolean = all, sink: OverflowSink = RecordingSink(), atomic: AtomicMover? = null) =
        Transfers.move(from, to, budget, filter, sink, atomic)

    @Test
    fun `partial insert moves only what the target takes`() {
        val from = MemEndpoint(stone to 64)
        val to = MemEndpoint(capacity = 10)
        val result = move(from, to)
        assertEquals(10, result.moved)
        assertEquals(54, from.count(stone))
        assertEquals(10, to.count(stone))
        assertEquals(0, result.overflowed)
        assertEquals(mapOf<ItemKey, Int>(stone to 10), result.byKey)
    }

    @Test
    fun `full target leaves the source untouched`() {
        val from = MemEndpoint(stone to 64)
        val to = MemEndpoint(dirt to 5, capacity = 5)
        val result = move(from, to)
        assertEquals(0, result.moved)
        assertSame(TransferResult.NONE, result)
        assertEquals(64, from.count(stone))
        assertEquals(0, from.flushes, "nothing committed, nothing flushed")
    }

    @Test
    fun `lying simulate refunds the shortfall to the source`() {
        val from = MemEndpoint(stone to 64)
        val to = LyingEndpoint(commitLimit = 10)
        val sink = RecordingSink()
        val result = move(from, to, sink = sink)
        assertEquals(10, result.moved)
        assertEquals(0, result.overflowed)
        assertEquals(54, from.count(stone))
        assertEquals(10, to.count(stone))
        assertEquals(0, sink.total())
    }

    @Test
    fun `refund the source refuses reaches the overflow sink`() {
        val from = NoRefundEndpoint(stone to 64)
        val to = LyingEndpoint(commitLimit = 10)
        val sink = RecordingSink()
        val result = move(from, to, sink = sink)
        assertEquals(10, result.moved)
        assertEquals(54, result.overflowed)
        assertEquals(54, sink.received[stone])
        assertEquals(0, from.count(stone))
        assertEquals(64, to.count(stone) + from.count(stone) + sink.total())
    }

    @Test
    fun `budget caps the total across keys`() {
        val from = MemEndpoint(stone to 40, dirt to 40)
        val to = MemEndpoint()
        val result = move(from, to, budget = 50)
        assertEquals(50, result.moved)
        assertEquals(40, to.count(stone))
        assertEquals(10, to.count(dirt))
        assertEquals(30, from.count(dirt))
    }

    @Test
    fun `zero or negative budget moves nothing`() {
        val from = MemEndpoint(stone to 10)
        val to = MemEndpoint()
        assertEquals(0, move(from, to, budget = 0).moved)
        assertEquals(0, move(from, to, budget = -5).moved)
        assertEquals(10, from.count(stone))
    }

    @Test
    fun `budget larger than the source moves everything`() {
        val from = MemEndpoint(stone to 3)
        val to = MemEndpoint()
        assertEquals(3, move(from, to, budget = 1000).moved)
        assertEquals(0, from.total())
    }

    @Test
    fun `filter is respected`() {
        val from = MemEndpoint(stone to 10, dirt to 10)
        val to = MemEndpoint()
        val result = move(from, to, filter = { it == dirt })
        assertEquals(10, result.moved)
        assertEquals(0, to.count(stone))
        assertEquals(10, from.count(stone))
    }

    @Test
    fun `filter that matches nothing moves nothing`() {
        val from = MemEndpoint(stone to 10)
        val to = MemEndpoint()
        assertEquals(0, move(from, to, filter = { false }).moved)
    }

    @Test
    fun `target refusing one key still receives the next`() {
        val from = MemEndpoint(stone to 10, dirt to 10)
        val to = MemEndpoint(accepts = { it != stone })
        val result = move(from, to)
        assertEquals(10, result.moved)
        assertEquals(10, to.count(dirt))
        assertEquals(10, from.count(stone))
    }

    @Test
    fun `moving to itself does nothing`() {
        val e = MemEndpoint(stone to 10)
        assertEquals(0, move(e, e).moved)
        assertEquals(10, e.count(stone))
    }

    @Test
    fun `invalid endpoint moves nothing`() {
        val from = MemEndpoint(stone to 10)
        val to = MemEndpoint().apply { valid = false }
        assertEquals(0, move(from, to).moved)
        assertEquals(10, from.count(stone))
    }

    @Test
    fun `endpoint going invalid mid-batch stops the batch and loses nothing`() {
        val from = MemEndpoint(stone to 10, dirt to 10, sword to 1)
        val to = FlakyEndpoint(opsBeforeInvalid = 1)
        val sink = RecordingSink()
        val result = move(from, to, sink = sink)
        assertEquals(10, result.moved)
        assertEquals(10, to.count(stone))
        assertEquals(20 + 1, from.total() + to.total() + sink.total())
        assertEquals(11, from.total())
    }

    @Test
    fun `source going invalid after its commit sends the refund to overflow`() {
        // The source vanishes as soon as it gives items; the target then accepts only part.
        val from = FlakyEndpoint(stone to 64, opsBeforeInvalid = 1)
        val to = LyingEndpoint(commitLimit = 4)
        val sink = RecordingSink()
        val result = move(from, to, sink = sink)
        assertEquals(4, result.moved)
        assertEquals(60, sink.received[stone])
        assertEquals(64, to.count(stone) + from.count(stone) + sink.total())
    }

    @Test
    fun `both ends are flushed once after commits`() {
        val from = MemEndpoint(stone to 10, dirt to 10)
        val to = MemEndpoint()
        move(from, to)
        assertEquals(1, from.flushes)
        assertEquals(1, to.flushes)
    }

    @Test
    fun `moveUpTo counts what the target already holds`() {
        val from = MemEndpoint(stone to 64, dirt to 64)
        val to = MemEndpoint(stone to 20)
        val result = Transfers.moveUpTo(from, to, target = 32, budget = 1000, filter = all, overflow = RecordingSink(), atomic = null)
        assertEquals(12 + 32, result.moved)
        assertEquals(32, to.count(stone))
        assertEquals(32, to.count(dirt))
    }

    @Test
    fun `moveUpTo does nothing when the target is already at or above the level`() {
        val from = MemEndpoint(stone to 64)
        val to = MemEndpoint(stone to 40)
        val result = Transfers.moveUpTo(from, to, target = 32, budget = 1000, filter = all, overflow = RecordingSink(), atomic = null)
        assertEquals(0, result.moved)
        assertEquals(40, to.count(stone))
    }

    @Test
    fun `moveUpTo respects budget and a zero target`() {
        val from = MemEndpoint(stone to 64)
        val to = MemEndpoint()
        assertEquals(5, Transfers.moveUpTo(from, to, 32, 5, all, RecordingSink(), null).moved)
        assertEquals(0, Transfers.moveUpTo(from, to, 0, 100, all, RecordingSink(), null).moved)
    }

    @Test
    fun `canMoveAny and capacityFor`() {
        val from = MemEndpoint(stone to 10)
        assertTrue(Transfers.canMoveAny(from, MemEndpoint(), all))
        assertFalse(Transfers.canMoveAny(from, MemEndpoint(capacity = 0), all))
        assertFalse(Transfers.canMoveAny(from, MemEndpoint(), { it == dirt }))
        assertFalse(Transfers.canMoveAny(MemEndpoint(), MemEndpoint(), all))
        assertEquals(7, Transfers.capacityFor(MemEndpoint(capacity = 7), stone, 64))
        assertEquals(0, Transfers.capacityFor(MemEndpoint(), stone, 0))
    }

    @Test
    fun `atomic mover is used when it handles the pair`() {
        val from = MemEndpoint(stone to 10)
        val to = MemEndpoint()
        var calls = 0
        val atomic = AtomicMover { f, t, key, amount ->
            calls++
            val taken = f.extract(key, amount, Mode.COMMIT)
            t.insert(key, taken, Mode.COMMIT)
        }
        val result = move(from, to, atomic = atomic)
        assertEquals(1, calls)
        assertEquals(10, result.moved)
        assertEquals(10, to.count(stone))
    }

    @Test
    fun `atomic mover returning null falls back to commit and refund`() {
        val from = MemEndpoint(stone to 64)
        val to = LyingEndpoint(commitLimit = 10)
        val result = move(from, to, atomic = AtomicMover { _, _, _, _ -> null })
        assertEquals(10, result.moved)
        assertEquals(54, from.count(stone))
    }

    @Test
    fun `void endpoint takes everything and gives nothing`() {
        val from = MemEndpoint(stone to 30)
        assertEquals(30, move(from, VoidEndpoint).moved)
        assertEquals(0, from.total())
        assertEquals(0, move(VoidEndpoint, MemEndpoint()).moved)
    }

    @Test
    fun `random move sequences conserve every key`() {
        val keys = listOf(stone, dirt, sword, K("egg", 16))
        val rng = Random(1234)
        repeat(300) {
            val endpoints = List(4) {
                val seed = keys.map { k -> k to rng.nextInt(0, 100) }.toTypedArray()
                when (rng.nextInt(4)) {
                    0 -> MemEndpoint(*seed, capacity = rng.nextInt(0, 300))
                    1 -> NoRefundEndpoint(*seed)
                    2 -> LyingEndpoint(commitLimit = rng.nextInt(0, 20)).apply { seed.forEach { (k, n) -> if (n > 0) items[k] = n } }
                    else -> FlakyEndpoint(*seed, opsBeforeInvalid = rng.nextInt(1, 6))
                }
            }
            val sink = RecordingSink()
            fun totals(): Map<ItemKey, Int> = keys.associateWith { k -> endpoints.sumOf { it.count(k) } + (sink.received[k] ?: 0) }
            val before = totals()
            repeat(20) {
                val a = endpoints[rng.nextInt(4)]
                val b = endpoints[rng.nextInt(4)]
                val budget = rng.nextInt(-5, 200)
                val allowed = keys.filter { rng.nextBoolean() }.toSet()
                if (rng.nextBoolean()) {
                    Transfers.move(a, b, budget, { it in allowed }, sink, null)
                } else {
                    Transfers.moveUpTo(a, b, rng.nextInt(0, 120), budget, { it in allowed }, sink, null)
                }
            }
            assertEquals(before, totals())
        }
    }
}
