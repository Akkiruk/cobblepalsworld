package com.cobblepalsworld.behavior.phase

import com.cobblepalsworld.behavior.phase.PhaseSupport.resetToIdle
import com.cobblepalsworld.behavior.state.WorkerPhase
import com.cobblepalsworld.behavior.state.WorkerStatusReason

/** Settles at the target for the behavior's arrival delay, re-checking that the target still exists. */
object ArrivingPhaseHandler : PhaseHandler {
    override fun tick(ctx: PhaseContext) {
        val world = ctx.world
        val tag = ctx.tag
        val behavior = ctx.behavior
        val state = ctx.state
        val target = state.targetPos ?: run { resetToIdle(state); return }

        if (!PhaseSupport.targetStillValid(ctx, target)) {
            PhaseSupport.abandon(world, state, minOf(behavior.idleRetryTicks(tag, state), 20L),
                WorkerStatusReason.NO_TARGET, "status.cobblepalsworld.detail.no_target_disappeared")
            return
        }

        val arrived = state.arrivalTick ?: world.time.also { state.arrivalTick = it }
        if (world.time - arrived < behavior.arrivalDelayTicks(tag, state)) {
            state.setStatus(WorkerStatusReason.ARRIVING, "status.cobblepalsworld.detail.arriving_prepare")
            return
        }

        state.arrivalTick = null
        state.phase = WorkerPhase.WORKING
        state.setStatus(WorkerStatusReason.WORKING, "status.cobblepalsworld.detail.working")
    }
}
