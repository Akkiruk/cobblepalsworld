package com.cobblepalsworld.logistics.core

/**
 * Opaque identity of "one kind of item": item plus components.
 * equals/hashCode are the contract; amounts never take part in identity.
 */
interface ItemKey {
    val maxStackSize: Int
}

data class ItemView(val key: ItemKey, val amount: Int)

enum class Mode { SIMULATE, COMMIT }

/**
 * One side of a transfer. Amounts are item counts; every call returns how many were actually handled.
 *
 * Implementations must keep SIMULATE free of side effects and must never report more on COMMIT than
 * they really took or gave. A SIMULATE that over-promises is tolerated (the caller refunds), a COMMIT
 * that over-reports is a dupe.
 */
interface ItemEndpoint {
    /** False once the backing block or entity is gone or unloaded. Checked before every use. */
    fun isValid(): Boolean

    fun insert(key: ItemKey, amount: Int, mode: Mode): Int

    fun extract(key: ItemKey, amount: Int, mode: Mode): Int

    /** Extractable contents, merged per key. A snapshot; safe to iterate while transferring. */
    fun contents(): List<ItemView>

    /** Called once after a batch of commits: setChanged, comparator update, save-dirty. */
    fun flush() {}
}

/** Where items go when neither endpoint will take them back. Must never refuse. */
fun interface OverflowSink {
    fun accept(key: ItemKey, amount: Int)
}

/** Accepts everything on insert, gives nothing on extract. The Void role's target. */
object VoidEndpoint : ItemEndpoint {
    override fun isValid(): Boolean = true
    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int = amount.coerceAtLeast(0)
    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int = 0
    override fun contents(): List<ItemView> = emptyList()
}

/** An endpoint that is never valid and handles nothing. Used where a lookup found no storage. */
object ClosedEndpoint : ItemEndpoint {
    override fun isValid(): Boolean = false
    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int = 0
    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int = 0
    override fun contents(): List<ItemView> = emptyList()
}

/** Merges views with equal keys, keeping first-seen order. Drops non-positive amounts. */
fun mergeViews(views: Iterable<ItemView>): List<ItemView> {
    val merged = LinkedHashMap<ItemKey, Int>()
    for (view in views) {
        if (view.amount <= 0) continue
        merged[view.key] = saturatingAdd(merged[view.key] ?: 0, view.amount)
    }
    return merged.map { (key, amount) -> ItemView(key, amount) }
}

internal fun saturatingAdd(a: Int, b: Int): Int {
    val sum = a.toLong() + b.toLong()
    return if (sum > Int.MAX_VALUE) Int.MAX_VALUE else sum.toInt()
}
