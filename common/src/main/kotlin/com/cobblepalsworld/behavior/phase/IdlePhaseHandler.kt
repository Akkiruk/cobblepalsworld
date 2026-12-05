package com.cobblepalsworld.behavior.phase

import com.cobblepalsworld.behavior.phase.PhaseSupport.applyNavigationStatus
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.navigation.MovementPurpose
import com.cobblepalsworld.navigation.NavigationAttempt
import com.cobblepalsworld.navigation.NavigationHelper

/** Waits out cooldowns and search delays near the post, then plans the next trip. */
object IdlePhaseHandler : PhaseHandler {
    private const val HOME_RADIUS = 5.0

    override fun tick(ctx: PhaseContext) {
        val world = ctx.world
        val state = ctx.state
        val now = world.time

        if (now < state.cooldownUntil) {
            state.setStatus(WorkerStatusReason.COOLDOWN, "status.cobblepalsworld.detail.cooldown_recovering")
            driftHome(ctx, WorkerStatusReason.COOLDOWN, "status.cobblepalsworld.detail.returning_cooldown")
            return
        }

        if (now < state.nextTargetSearchTick) {
            val reason = if (state.ecoMode) WorkerStatusReason.ECO_IDLE else WorkerStatusReason.SEARCH_DELAY
            state.setStatus(reason, state.idleDetail ?: if (state.ecoMode) "status.cobblepalsworld.detail.eco_idle" else "status.cobblepalsworld.detail.search_delay")
            driftHome(ctx, reason, "status.cobblepalsworld.detail.returning_scan")
            return
        }

        state.idleDetail = null
        val trip = ctx.behavior.plan(ctx.workContext())
        if (trip == null) {
            noWork(ctx)
            return
        }
        // Eco is held off by work that happened (WorkingPhaseHandler), not by a plan that may do nothing.
        state.nextTargetSearchTick = 0L
        state.pulse.onJobStarted()
        state.trip = trip
        state.workReadyTick = 0L
        PhaseSupport.beginLeg(ctx, trip.current.pos.toBlockPos(), trip.current,
            "status.cobblepalsworld.detail.moving_to_target", "status.cobblepalsworld.detail.path_to_target_failed")
    }

    private fun noWork(ctx: PhaseContext) {
        val state = ctx.state
        state.lastPlanMissTick = ctx.world.time
        state.nextTargetSearchTick = ctx.world.time + ctx.behavior.idleRetryTicks(ctx.tag, state)
        val reason = if (state.ecoMode) WorkerStatusReason.ECO_IDLE else WorkerStatusReason.NO_TARGET
        state.setStatus(reason, state.idleDetail ?: if (state.ecoMode) "status.cobblepalsworld.detail.eco_idle" else "status.cobblepalsworld.detail.no_target_in_range")
        driftHome(ctx, reason, "status.cobblepalsworld.detail.returning_idle")
    }

    private fun driftHome(ctx: PhaseContext, reason: WorkerStatusReason, detail: String) {
        val state = ctx.state
        if (NavigationHelper.isAtPosition(ctx.entity, ctx.origin, HOME_RADIUS)) {
            // Home. End the walk here, or the next stroll away resumes this one with its stuck and
            // time-limit timers long expired and is written off as unreachable on the spot.
            if (state.navigationDestination != null) state.resetNavigationSession()
            return
        }
        val attempt = NavigationHelper.navigateTo(ctx.entity, ctx.origin, state, ctx.navigationBudget, MovementPurpose.RETURN_HOME)
        if (attempt == NavigationAttempt.UNREACHABLE) state.resetNavigationSession()
        applyNavigationStatus(
            state = state,
            attempt = attempt,
            activeReason = reason,
            activeDetail = detail,
            failedDetail = "status.cobblepalsworld.detail.path_back_failed"
        )
    }
}
