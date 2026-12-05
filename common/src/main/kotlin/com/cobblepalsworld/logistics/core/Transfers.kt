package com.cobblepalsworld.logistics.core

data class TransferResult(val moved: Int, val overflowed: Int, val byKey: Map<ItemKey, Int>) {
    val didMove: Boolean get() = moved > 0

    companion object {
        val NONE = TransferResult(0, 0, emptyMap())
    }
}

/**
 * Optional single-transaction move offered by a loader when both ends are native to it.
 * Returns how many moved (all or nothing per call), or null when it cannot handle this pair.
 * It must never lose items: anything not moved stays in [from].
 */
fun interface AtomicMover {
    fun tryMove(from: ItemEndpoint, to: ItemEndpoint, key: ItemKey, amount: Int): Int?
}

/**
 * The one transfer algorithm. Two rules:
 *  1. Nothing moves unless both ends agreed first (simulate extract, simulate insert, commit the smaller).
 *  2. A committed item always has an owner: a short commit is refunded to the source, and whatever the
 *     source refuses goes to the overflow sink. No path discards a stack.
 */
object Transfers {
    /** Set by the platform layer (Fabric uses one transaction per key). Null = always commit-and-refund. */
    @Volatile
    var defaultAtomicMover: AtomicMover? = null

    /** Moves up to [budget] items passing [filter] from [from] to [to]. */
    fun move(
        from: ItemEndpoint,
        to: ItemEndpoint,
        budget: Int,
        filter: (ItemKey) -> Boolean,
        overflow: OverflowSink,
        atomic: AtomicMover? = defaultAtomicMover
    ): TransferResult = transfer(from, to, budget, filter, overflow, atomic, { _, available -> available }, { _, _ -> })

    /** How many of [key] [to] would take right now. Replaces hasSpace(). */
    fun capacityFor(to: ItemEndpoint, key: ItemKey, amount: Int): Int =
        if (amount <= 0 || !to.isValid()) 0 else to.insert(key, amount, Mode.SIMULATE).coerceIn(0, amount)

    /** True if at least one item passing [filter] could move. Used by planning instead of scanning slots. */
    fun canMoveAny(from: ItemEndpoint, to: ItemEndpoint, filter: (ItemKey) -> Boolean): Boolean {
        if (from === to || !from.isValid() || !to.isValid()) return false
        for (view in from.contents()) {
            if (view.amount <= 0 || !filter(view.key)) continue
            val probe = minOf(view.amount, view.key.maxStackSize.coerceAtLeast(1))
            val canTake = from.extract(view.key, probe, Mode.SIMULATE).coerceIn(0, probe)
            if (canTake <= 0) continue
            if (to.insert(view.key, canTake, Mode.SIMULATE) > 0) return true
        }
        return false
    }

    /** Regulator: tops [to] up to [target] of each key, counting what it already holds. */
    fun moveUpTo(
        from: ItemEndpoint,
        to: ItemEndpoint,
        target: Int,
        budget: Int,
        filter: (ItemKey) -> Boolean,
        overflow: OverflowSink,
        atomic: AtomicMover? = defaultAtomicMover
    ): TransferResult {
        if (target <= 0) return TransferResult.NONE
        if (!to.isValid()) return TransferResult.NONE
        val held = HashMap<ItemKey, Int>()
        for (view in to.contents()) held[view.key] = saturatingAdd(held[view.key] ?: 0, view.amount)
        return transfer(
            from, to, budget, filter, overflow, atomic,
            { key, available -> minOf(available, (target - (held[key] ?: 0)).coerceAtLeast(0)) },
            { key, put -> held[key] = saturatingAdd(held[key] ?: 0, put) }
        )
    }

    private fun transfer(
        from: ItemEndpoint,
        to: ItemEndpoint,
        budget: Int,
        filter: (ItemKey) -> Boolean,
        overflow: OverflowSink,
        atomic: AtomicMover?,
        cap: (ItemKey, Int) -> Int,
        onMoved: (ItemKey, Int) -> Unit
    ): TransferResult {
        if (budget <= 0 || from === to) return TransferResult.NONE
        if (!from.isValid() || !to.isValid()) return TransferResult.NONE

        var remaining = budget
        var moved = 0
        var overflowed = 0
        var committed = false
        val byKey = LinkedHashMap<ItemKey, Int>()

        for (view in from.contents()) {
            if (remaining <= 0) break
            if (view.amount <= 0 || !filter(view.key)) continue
            // An endpoint that went away mid-batch stops the batch; nothing is in flight here.
            if (!from.isValid() || !to.isValid()) break

            val key = view.key
            val want = cap(key, minOf(view.amount, remaining))
            if (want <= 0) continue

            val canTake = from.extract(key, want, Mode.SIMULATE).coerceIn(0, want)
            if (canTake <= 0) continue
            val canPut = to.insert(key, canTake, Mode.SIMULATE).coerceIn(0, canTake)
            if (canPut <= 0) continue

            val atomicMoved = atomic?.tryMove(from, to, key, canPut)
            val put: Int
            if (atomicMoved != null) {
                put = atomicMoved.coerceIn(0, canPut)
                if (put > 0) committed = true
            } else {
                val taken = from.extract(key, canPut, Mode.COMMIT)
                if (taken <= 0) continue
                committed = true
                val inserted = to.insert(key, taken, Mode.COMMIT).coerceIn(0, taken)
                val shortfall = taken - inserted
                if (shortfall > 0) {
                    val refunded = from.insert(key, shortfall, Mode.COMMIT).coerceIn(0, shortfall)
                    val lost = shortfall - refunded
                    if (lost > 0) {
                        overflow.accept(key, lost)
                        overflowed += lost
                    }
                }
                put = inserted
            }

            if (put > 0) {
                moved += put
                remaining -= put
                byKey[key] = (byKey[key] ?: 0) + put
                onMoved(key, put)
            }
        }

        if (committed) {
            from.flush()
            to.flush()
        }
        return if (moved == 0 && overflowed == 0) TransferResult.NONE else TransferResult(moved, overflowed, byKey)
    }
}
