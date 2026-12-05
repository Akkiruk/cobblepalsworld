package com.cobblepalsworld.behavior.behaviors.world

import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.ItemView
import com.cobblepalsworld.logistics.core.Mode
import com.cobblepalsworld.logistics.core.OverflowSink

/*
 * Decision logic for the world roles (Breaker, Harvester, Vacuum, Activator), kept free of Minecraft
 * types so it runs in plain JVM unit tests. The behaviors feed it what they read from the world.
 */

/** What a gathering worker (Breaker, Harvester, Vacuum) does next. */
enum class TripStep { ACT, UNLOAD, IDLE }

object TripPlanner {
    /**
     * Gathering roles fill their cargo over several world actions, then make one trip to the post.
     *
     * - Carrying at least [tripBudget] items: unload.
     * - A target exists and cargo has room for what it would yield: act.
     * - Otherwise anything carried is unloaded, and an empty worker idles.
     */
    fun nextStep(hasTarget: Boolean, carried: Int, tripBudget: Int, roomForNext: Boolean): TripStep {
        val budget = tripBudget.coerceAtLeast(1)
        if (carried >= budget) return TripStep.UNLOAD
        if (hasTarget && roomForNext) return TripStep.ACT
        return if (carried > 0) TripStep.UNLOAD else TripStep.IDLE
    }
}

object Stash {
    /**
     * Puts world-action results into [cargo]. What cargo refuses goes to [overflow] (the world, at the
     * spot the items came from): the block is already gone, so the items must land somewhere.
     * Returns how many went into cargo.
     */
    fun intoCargo(cargo: ItemEndpoint, drops: List<ItemView>, overflow: OverflowSink): Int {
        var stored = 0
        for (view in drops) {
            if (view.amount <= 0) continue
            val put = if (cargo.isValid()) cargo.insert(view.key, view.amount, Mode.COMMIT).coerceIn(0, view.amount) else 0
            stored += put
            if (put < view.amount) overflow.accept(view.key, view.amount - put)
        }
        cargo.flush()
        return stored
    }
}

/** Rolling scan over a harvest area, [scanLimit] positions per call, resuming at [cursor]. */
object HarvestScan {
    data class Result(val foundIndex: Int?, val nextCursor: Int)

    fun find(volume: Int, cursor: Int, scanLimit: Int, isReady: (Int) -> Boolean): Result {
        if (volume <= 0) return Result(null, 0)
        val start = Math.floorMod(cursor, volume)
        val limit = minOf(volume, scanLimit.coerceAtLeast(1))
        for (offset in 0 until limit) {
            val index = (start + offset) % volume
            if (isReady(index)) return Result(index, (index + 1) % volume)
        }
        return Result(null, (start + limit) % volume)
    }
}

object Replant {
    data class Decision(val replant: Boolean, val drops: List<ItemView>)

    /**
     * Replanting costs exactly one [seed] from [drops]. No seed in the drops, no seed key, or
     * [allowed] false (protection said no, or the spot cannot hold the crop): no replant, drops untouched.
     */
    fun consumeSeed(drops: List<ItemView>, seed: ItemKey?, allowed: Boolean): Decision {
        if (!allowed || seed == null) return Decision(false, drops)
        val index = drops.indexOfFirst { it.key == seed && it.amount > 0 }
        if (index < 0) return Decision(false, drops)
        val out = drops.toMutableList()
        val view = out[index]
        if (view.amount == 1) out.removeAt(index) else out[index] = view.copy(amount = view.amount - 1)
        return Decision(true, out)
    }
}

object VacuumPickup {
    /**
     * Commits as much of each candidate stack as [cargo] takes, within [budget] items in total.
     * Returns how many were taken from each candidate, in order; the caller shrinks or removes the
     * matching item entity. The last stack that fits partly is split.
     */
    fun take(cargo: ItemEndpoint, candidates: List<ItemView>, budget: Int): IntArray {
        val taken = IntArray(candidates.size)
        var left = budget
        for ((i, view) in candidates.withIndex()) {
            if (left <= 0) break
            if (view.amount <= 0) continue
            val n = cargo.insert(view.key, minOf(view.amount, left), Mode.COMMIT).coerceIn(0, minOf(view.amount, left))
            taken[i] = n
            left -= n
        }
        cargo.flush()
        return taken
    }
}

/** Which blocks a Breaker refuses, by registry id. The block tag adds to this; it can never remove from it. */
object BreakerRules {
    val HARD_BANNED: Set<String> = setOf(
        "minecraft:bedrock", "minecraft:barrier", "minecraft:light",
        "minecraft:end_portal", "minecraft:end_portal_frame", "minecraft:end_gateway", "minecraft:nether_portal",
        "minecraft:command_block", "minecraft:chain_command_block", "minecraft:repeating_command_block",
        "minecraft:structure_block", "minecraft:structure_void", "minecraft:jigsaw",
        "minecraft:spawner", "minecraft:trial_spawner", "minecraft:vault",
        "minecraft:reinforced_deepslate", "minecraft:dragon_egg", "minecraft:budding_amethyst",
    )

    private val BANNED_PATTERNS = listOf("shulker_box", "pasture")

    /**
     * @param id the block's registry id, e.g. "minecraft:stone"
     * @param hardness negative means unbreakable
     * @param inBlacklistTag the block is in `cobblepalsworld:breaker_blacklist`
     * @param isCommandPost the target is this worker's own Command Post (or any Command Post)
     */
    fun isBanned(id: String, hardness: Float, inBlacklistTag: Boolean, isCommandPost: Boolean): Boolean {
        if (isCommandPost) return true
        if (hardness < 0f) return true
        if (inBlacklistTag) return true
        if (id in HARD_BANNED) return true
        val path = id.substringAfter(':')
        return BANNED_PATTERNS.any { path.contains(it) }
    }
}
