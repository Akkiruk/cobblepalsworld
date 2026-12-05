package com.cobblepalsworld.logistics.core

/** A block position without Minecraft types. Convert with BlockPos.toPos() / Pos.toBlockPos() in logistics.mc. */
data class Pos(val x: Int, val y: Int, val z: Int)

/**
 * The explicit trip state that replaces the old "is the target a container?" guess. A behavior plans
 * the legs up front; the engine walks to each leg's position and calls act for it.
 *
 * Immutable: [advance] returns the plan positioned at the next leg, or null when the trip is over.
 */
data class TripPlan(val legs: List<Leg>, val index: Int = 0) {
    init {
        require(legs.isNotEmpty()) { "A trip needs at least one leg" }
        require(index in legs.indices) { "Leg index $index out of ${legs.size}" }
    }

    sealed interface Leg {
        val pos: Pos

        /** Take items from the storage at [pos] into cargo. */
        data class Load(override val pos: Pos) : Leg

        /** Put cargo into the storage (or drop point) at [pos]. */
        data class Unload(override val pos: Pos) : Leg

        /** A world action at [pos]: break, harvest, collect, use. */
        data class Act(override val pos: Pos) : Leg
    }

    val current: Leg get() = legs[index]
    val isLastLeg: Boolean get() = index == legs.lastIndex

    fun advance(): TripPlan? = if (isLastLeg) null else copy(index = index + 1)

    companion object {
        fun of(vararg legs: Leg): TripPlan = TripPlan(legs.toList())
    }
}
