package com.cobblepalsworld.logistics.core

/**
 * Slot-walking insert/extract shared by every slot-based storage (vanilla inventories, cargo views).
 * Pure: subclasses only answer per-slot questions and perform single-slot writes, so the walk itself
 * is unit-testable without Minecraft.
 *
 * Rules: insert tops up matching stacks first, then fills empty slots; each slot is visited once per
 * pass, so SIMULATE reports exactly what COMMIT would do. Per-slot capacity comes from [slotLimit].
 * Nothing is written in SIMULATE.
 */
abstract class SlottedEndpoint : ItemEndpoint {
    /** Slots this endpoint may touch, in walk order. */
    protected abstract fun slots(): IntArray
    protected abstract fun isEmpty(slot: Int): Boolean
    protected abstract fun matches(slot: Int, key: ItemKey): Boolean
    /** Key of a non-empty slot. */
    protected abstract fun keyAt(slot: Int): ItemKey
    protected abstract fun countAt(slot: Int): Int
    protected abstract fun canInsert(slot: Int, key: ItemKey): Boolean
    protected abstract fun canExtract(slot: Int, key: ItemKey): Boolean
    /** Largest stack of [key] this slot may hold. */
    protected abstract fun slotLimit(slot: Int, key: ItemKey): Int
    /** Replaces the slot's contents. count == 0 means empty; key is then ignored. */
    protected abstract fun write(slot: Int, key: ItemKey, count: Int)
    /** Called from [flush] when at least one write happened since the last flush. */
    protected open fun onFlush() {}

    private var dirty = false

    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0 || !isValid()) return 0
        val slots = slots()
        var remaining = amount

        for (slot in slots) {
            if (remaining <= 0) break
            if (isEmpty(slot) || !matches(slot, key)) continue
            if (!canInsert(slot, key)) continue
            val count = countAt(slot)
            val room = slotLimit(slot, key) - count
            if (room <= 0) continue
            val add = minOf(room, remaining)
            if (mode == Mode.COMMIT) {
                write(slot, key, count + add)
                dirty = true
            }
            remaining -= add
        }

        for (slot in slots) {
            if (remaining <= 0) break
            if (!isEmpty(slot)) continue
            if (!canInsert(slot, key)) continue
            val limit = slotLimit(slot, key)
            if (limit <= 0) continue
            val add = minOf(limit, remaining)
            if (mode == Mode.COMMIT) {
                write(slot, key, add)
                dirty = true
            }
            remaining -= add
        }
        return amount - remaining
    }

    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0 || !isValid()) return 0
        var remaining = amount
        for (slot in slots()) {
            if (remaining <= 0) break
            if (isEmpty(slot) || !matches(slot, key)) continue
            if (!canExtract(slot, key)) continue
            val count = countAt(slot)
            val take = minOf(count, remaining)
            if (take <= 0) continue
            if (mode == Mode.COMMIT) {
                write(slot, key, count - take)
                dirty = true
            }
            remaining -= take
        }
        return amount - remaining
    }

    override fun contents(): List<ItemView> {
        if (!isValid()) return emptyList()
        val views = ArrayList<ItemView>()
        for (slot in slots()) {
            if (isEmpty(slot)) continue
            val key = keyAt(slot)
            if (!canExtract(slot, key)) continue
            views += ItemView(key, countAt(slot))
        }
        return mergeViews(views)
    }

    override fun flush() {
        if (!dirty) return
        dirty = false
        onFlush()
    }
}
