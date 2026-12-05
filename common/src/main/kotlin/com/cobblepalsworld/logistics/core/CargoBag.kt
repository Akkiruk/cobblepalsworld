package com.cobblepalsworld.logistics.core

/**
 * A worker's carried items: a plain key to count map limited by slot count, where a key holding n
 * items uses ceil(n / maxStackSize) slots. Always valid; it lives as long as its owner.
 */
class CargoBag(slotLimit: Int) : ItemEndpoint {
    private val entries = LinkedHashMap<ItemKey, Int>()

    /** May change at runtime (augments). Shrinking never deletes items; it only blocks new inserts. */
    var slotLimit: Int = slotLimit.coerceAtLeast(0)
        set(value) { field = value.coerceAtLeast(0) }

    /** Called after commits are flushed, for save-dirty marking. */
    var onChanged: (() -> Unit)? = null
    private var dirty = false

    override fun isValid(): Boolean = true

    fun count(key: ItemKey): Int = entries[key] ?: 0
    fun totalCount(): Int = entries.values.fold(0) { acc, n -> saturatingAdd(acc, n) }
    fun isEmpty(): Boolean = entries.isEmpty()
    fun usedSlots(): Int = entries.entries.sumOf { slotsFor(it.key, it.value) }
    fun freeSlots(): Int = (slotLimit - usedSlots()).coerceAtLeast(0)

    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0) return 0
        val stack = key.maxStackSize.coerceAtLeast(1)
        val current = entries[key] ?: 0
        val otherSlots = usedSlots() - slotsFor(key, current)
        val slotsForKey = (slotLimit - otherSlots).coerceAtLeast(0)
        val capacity = slotsForKey.toLong() * stack
        val room = (capacity - current).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val add = minOf(room, amount)
        if (add > 0 && mode == Mode.COMMIT) {
            entries[key] = current + add
            dirty = true
        }
        return add
    }

    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0) return 0
        val current = entries[key] ?: return 0
        val take = minOf(current, amount)
        if (take > 0 && mode == Mode.COMMIT) {
            if (current == take) entries.remove(key) else entries[key] = current - take
            dirty = true
        }
        return take
    }

    override fun contents(): List<ItemView> = entries.map { (key, amount) -> ItemView(key, amount) }

    override fun flush() {
        if (!dirty) return
        dirty = false
        onChanged?.invoke()
    }

    /**
     * Puts items back without the slot limit, for load and refund paths that must not refuse.
     * Prefer [insert]; this exists so a save can never shrink a bag's contents.
     */
    fun forceAdd(key: ItemKey, amount: Int) {
        if (amount <= 0) return
        entries[key] = saturatingAdd(entries[key] ?: 0, amount)
        dirty = true
    }

    /** Removes and returns everything, for dumping cargo into an overflow sink. */
    fun drain(): List<ItemView> {
        val out = contents()
        if (out.isNotEmpty()) dirty = true
        entries.clear()
        return out
    }

    private fun slotsFor(key: ItemKey, count: Int): Int {
        if (count <= 0) return 0
        val stack = key.maxStackSize.coerceAtLeast(1)
        return (count + stack - 1) / stack
    }
}
