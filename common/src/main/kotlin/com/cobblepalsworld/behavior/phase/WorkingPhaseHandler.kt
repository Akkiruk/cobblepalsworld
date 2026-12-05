package com.cobblepalsworld.behavior.phase

import com.cobblepalsworld.CobblePalsWorld
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.phase.PhaseSupport.awardMastery
import com.cobblepalsworld.behavior.phase.PhaseSupport.resetToIdle
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.visual.WorkVisualHandler

/** Acts on the current leg and moves the trip on: next leg, cooldown, retry, or hold. */
object WorkingPhaseHandler : PhaseHandler {
    override fun tick(ctx: PhaseContext) {
        val world = ctx.world
        val state = ctx.state
        val behavior = ctx.behavior
        val tag = ctx.tag
        val trip = state.trip ?: run { resetToIdle(state); return }
        val target = state.targetPos ?: trip.current.pos.toBlockPos()

        if (world.time < state.workReadyTick) {
            state.setStatus(WorkerStatusReason.COOLDOWN, "status.cobblepalsworld.detail.cooldown_loop_complete")
            return
        }
        if (!PhaseSupport.targetStillValid(ctx, target)) {
            PhaseSupport.abandon(world, state, minOf(behavior.idleRetryTicks(tag, state), 20L),
                WorkerStatusReason.NO_TARGET, "status.cobblepalsworld.detail.no_target_disappeared")
            return
        }

        state.setStatus(WorkerStatusReason.WORKING, WORKING_DETAIL)
        val leg = trip.current
        val result = behavior.act(ctx.workContext(), leg)
        // A role that explains itself (protected target, post full, no effect) keeps its status.
        val roleStatus = if (state.statusReason != WorkerStatusReason.WORKING || state.statusDetail != WORKING_DETAIL) {
            state.statusReason to state.statusDetail
        } else null
        when (result) {
            is WorkResult.Done -> finishTrip(ctx, target, leg, result.didWork, roleStatus)
            WorkResult.NextLeg -> {
                PhaseSupport.releaseOwnClaim(world, state)
                legVisual(ctx, target, leg)
                val next = trip.advance()
                if (next == null) {
                    CobblePalsWorld.LOGGER.debug("{} answered NextLeg on the last leg; ending the trip", tag.type.id)
                    finishTrip(ctx, target, leg, didWork = false, roleStatus = roleStatus)
                    return
                }
                state.markDidWork()
                state.trip = next
                state.workReadyTick = 0L
                PhaseSupport.beginLeg(ctx, next.current.pos.toBlockPos(), next.current,
                    "status.cobblepalsworld.detail.moving_followup", "status.cobblepalsworld.detail.path_followup_failed")
            }
            WorkResult.Retry -> {
                state.workReadyTick = world.time + behavior.cooldownTicks(tag, state)
                state.setStatus(WorkerStatusReason.COOLDOWN, "status.cobblepalsworld.detail.cooldown_loop_complete")
            }
            WorkResult.Blocked -> {
                // Cargo stays with the worker; plan() sees it next time and tries again.
                PhaseSupport.abandon(world, state, behavior.idleRetryTicks(tag, state),
                    roleStatus?.first ?: WorkerStatusReason.NO_DEPOSIT,
                    roleStatus?.second ?: "status.cobblepalsworld.detail.blocked_holding")
            }
        }
    }

    private const val WORKING_DETAIL = "status.cobblepalsworld.detail.working"

    private fun finishTrip(
        ctx: PhaseContext,
        target: net.minecraft.util.math.BlockPos,
        leg: TripPlan.Leg,
        didWork: Boolean,
        roleStatus: Pair<WorkerStatusReason, String>?
    ) {
        val world = ctx.world
        val state = ctx.state
        PhaseSupport.releaseOwnClaim(world, state)
        legVisual(ctx, target, leg)
        if (didWork) {
            WorkVisualHandler.onWorkComplete(world, ctx.entity, target, ctx.tag.type)
            awardMastery(world, ctx.entity, ctx.pokemon, ctx.tag, state)
            CobblePalsSaveData.markDirty(world)
        }
        // A trip that changed nothing must not hold off eco mode (or earn mastery).
        val idleTicks = state.idleTicks
        val eco = state.ecoMode
        resetToIdle(state)
        if (!didWork) {
            state.idleTicks = idleTicks
            state.ecoMode = eco
        }
        state.cooldownUntil = world.time + ctx.behavior.cooldownTicks(ctx.tag, state)
        if (roleStatus != null) state.setStatus(roleStatus.first, roleStatus.second)
        else state.setStatus(WorkerStatusReason.COOLDOWN, "status.cobblepalsworld.detail.cooldown_work_complete")
    }

    private fun legVisual(ctx: PhaseContext, target: net.minecraft.util.math.BlockPos, leg: TripPlan.Leg) {
        if (leg is TripPlan.Leg.Unload) WorkVisualHandler.onDeposit(ctx.world, ctx.entity, target)
    }
}
