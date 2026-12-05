package com.cobblepalsworld.behavior

import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.TagType
import java.util.UUID

/**
 * A behavior plans a trip as explicit legs, then acts once per leg when the worker has arrived. All storage access goes through
 * logistics.mc.Endpoints and logistics.core.Transfers; all world changes through
 * platform.WorldActions with ctx.owner.
 */
interface TagBehavior {
    val tagType: TagType
    val defaultRange: Int

    /** Replaces findTarget. Null = nothing to do right now; the engine backs off by [idleRetryTicks]. */
    fun plan(ctx: WorkContext): TripPlan?

    /** Replaces doWork. Called once the worker stands at [leg]'s position. */
    fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult

    /** Re-checked while walking to [leg]; false abandons the trip (cargo is kept). */
    fun isStillValid(ctx: WorkContext, leg: TripPlan.Leg): Boolean

    /** Per-worker runtime state (caches, cursors) must be dropped here. */
    fun onWorkerCleanup(pokemonId: UUID) {}

    /** All global runtime state must be dropped here (server stop, world switch). */
    fun onRuntimeReset() {}

    fun arrivalTolerance(tag: TagInstance, state: WorkerState): Double = 3.0

    fun arrivalDelayTicks(tag: TagInstance, state: WorkerState): Long =
        TagExecutionEngine.defaultArrivalDelayTicks()

    fun cooldownTicks(tag: TagInstance, state: WorkerState): Long =
        TagExecutionEngine.defaultCooldownTicks(tag, state)

    fun idleRetryTicks(tag: TagInstance, state: WorkerState): Long =
        TagExecutionEngine.defaultIdleRetryTicks()

    fun effectiveRange(tag: TagInstance, state: WorkerState): Int =
        TagExecutionEngine.effectiveRange(tag, state)

    fun effectiveMaxItems(tag: TagInstance, state: WorkerState): Int =
        TagExecutionEngine.effectiveMaxItems(tag, state)
}
