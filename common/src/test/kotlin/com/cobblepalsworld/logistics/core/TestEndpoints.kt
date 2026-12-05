package com.cobblepalsworld.logistics.core

/** Plain item identity for tests. */
data class K(val name: String, override val maxStackSize: Int = 64) : ItemKey

/** In-memory endpoint: per-key amounts with an optional total capacity and per-key acceptance. */
open class MemEndpoint(
    vararg initial: Pair<ItemKey, Int>,
    var capacity: Int = Int.MAX_VALUE,
    var accepts: (ItemKey) -> Boolean = { true }
) : ItemEndpoint {
    val items = LinkedHashMap<ItemKey, Int>().apply { initial.forEach { (k, n) -> if (n > 0) put(k, n) } }
    var valid = true
    var flushes = 0

    fun count(key: ItemKey): Int = items[key] ?: 0
    fun total(): Int = items.values.sum()

    override fun isValid(): Boolean = valid

    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int {
        if (!valid || amount <= 0 || !accepts(key)) return 0
        val add = minOf(amount, (capacity - total()).coerceAtLeast(0))
        if (add > 0 && mode == Mode.COMMIT) items[key] = count(key) + add
        return add
    }

    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int {
        if (!valid || amount <= 0) return 0
        val take = minOf(amount, count(key))
        if (take > 0 && mode == Mode.COMMIT) {
            if (take == count(key)) items.remove(key) else items[key] = count(key) - take
        }
        return take
    }

    override fun contents(): List<ItemView> = items.map { ItemView(it.key, it.value) }

    override fun flush() {
        flushes++
    }
}

/** Simulate promises everything; commit takes at most [commitLimit] per call. */
class LyingEndpoint(private val commitLimit: Int) : MemEndpoint() {
    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int {
        if (mode == Mode.SIMULATE) return amount
        return super.insert(key, minOf(amount, commitLimit), mode)
    }
}

/** Source that gives items but refuses every insert (so refunds bounce to overflow). */
class NoRefundEndpoint(vararg initial: Pair<ItemKey, Int>) : MemEndpoint(*initial) {
    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int = 0
}

/** Goes invalid after [opsBeforeInvalid] committed operations. */
class FlakyEndpoint(vararg initial: Pair<ItemKey, Int>, private val opsBeforeInvalid: Int) : MemEndpoint(*initial) {
    private var ops = 0

    private fun tick() {
        ops++
        if (ops >= opsBeforeInvalid) valid = false
    }

    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int =
        super.insert(key, amount, mode).also { if (mode == Mode.COMMIT && it > 0) tick() }

    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int =
        super.extract(key, amount, mode).also { if (mode == Mode.COMMIT && it > 0) tick() }
}

class RecordingSink : OverflowSink {
    val received = LinkedHashMap<ItemKey, Int>()
    fun total(): Int = received.values.sum()
    override fun accept(key: ItemKey, amount: Int) {
        received[key] = (received[key] ?: 0) + amount
    }
}

/**
 * Slot storage double for [SlottedEndpoint]: an array of (key, count) with per-slot rules, standing in
 * for a vanilla Inventory / SidedInventory without Minecraft.
 */
class ArraySlots(
    size: Int,
    private val visible: IntArray = IntArray(size) { it },
    private val maxPerSlot: Int = 99,
    private val insertRule: (slot: Int, key: ItemKey) -> Boolean = { _, _ -> true },
    private val extractRule: (slot: Int, key: ItemKey) -> Boolean = { _, _ -> true }
) : SlottedEndpoint() {
    val keys = arrayOfNulls<ItemKey>(size)
    val counts = IntArray(size)
    var valid = true
    var writes = 0
    var flushed = 0

    fun set(slot: Int, key: ItemKey, count: Int) {
        keys[slot] = key
        counts[slot] = count
    }

    fun total(key: ItemKey): Int = keys.indices.filter { keys[it] == key }.sumOf { counts[it] }

    override fun isValid(): Boolean = valid
    override fun slots(): IntArray = visible
    override fun isEmpty(slot: Int): Boolean = keys[slot] == null || counts[slot] <= 0
    override fun matches(slot: Int, key: ItemKey): Boolean = keys[slot] == key
    override fun keyAt(slot: Int): ItemKey = keys[slot]!!
    override fun countAt(slot: Int): Int = counts[slot]
    override fun canInsert(slot: Int, key: ItemKey): Boolean = insertRule(slot, key)
    override fun canExtract(slot: Int, key: ItemKey): Boolean = extractRule(slot, key)
    override fun slotLimit(slot: Int, key: ItemKey): Int = minOf(maxPerSlot, key.maxStackSize)

    override fun write(slot: Int, key: ItemKey, count: Int) {
        writes++
        if (count <= 0) {
            keys[slot] = null
            counts[slot] = 0
        } else {
            keys[slot] = key
            counts[slot] = count
        }
    }

    override fun onFlush() {
        flushed++
    }
}
