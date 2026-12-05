package com.cobblepalsworld.behavior.phase

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblemon.mod.common.pokemon.Pokemon
import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.behavior.state.WorkerPhase
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.mastery.WorkMasteryManager
import com.cobblepalsworld.navigation.ClaimManager
import com.cobblepalsworld.navigation.MovementPurpose
import com.cobblepalsworld.navigation.NavigationAttempt
import com.cobblepalsworld.navigation.NavigationHelper
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.visual.WorkVisualHandler
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.world.World
import kotlin.math.abs

internal object PhaseSupport {
    private const val WORKSPACE_PADDING_BLOCKS = 2

    internal fun applyNavigationStatus(
        state: WorkerState,
        attempt: NavigationAttempt,
        activeReason: WorkerStatusReason,
        activeDetail: String,
        failedDetail: String
    ) {
        when (attempt) {
            NavigationAttempt.STARTED, NavigationAttempt.THROTTLED -> state.setStatus(activeReason, activeDetail)
            NavigationAttempt.BUDGETED -> state.setStatus(WorkerStatusReason.PATH_BUDGET, "status.cobblepalsworld.detail.path_budget")
            NavigationAttempt.RECOVERING -> state.setStatus(WorkerStatusReason.MOVEMENT_RECOVERY, "status.cobblepalsworld.detail.recovery_unsticking")
            NavigationAttempt.RESCUED -> state.setStatus(WorkerStatusReason.MOVEMENT_RECOVERY, "status.cobblepalsworld.detail.recovery_reseated")
            NavigationAttempt.UNREACHABLE -> state.setStatus(WorkerStatusReason.PATHING_STALLED, failedDetail)
            NavigationAttempt.FAILED -> state.setStatus(WorkerStatusReason.PATHING_STALLED, failedDetail)
        }
    }

    internal fun resetToIdle(state: WorkerState) {
        state.reset()
    }

    /** Releases this worker's claim on its current target (only its own) and resets to IDLE. Cargo is kept. */
    internal fun releaseClaimAndReset(world: World, state: WorkerState) {
        releaseOwnClaim(world, state)
        state.reset()
    }

    internal fun releaseOwnClaim(world: World, state: WorkerState) {
        state.targetPos?.let { ClaimManager.releaseIfOwner(it, state.pokemonId, world) }
    }

    /** Abandons the trip after [backoff] ticks of search delay, keeping cargo. */
    internal fun abandon(world: World, state: WorkerState, backoff: Long, reason: WorkerStatusReason, detail: String) {
        releaseClaimAndReset(world, state)
        state.nextTargetSearchTick = world.time + backoff
        state.setStatus(reason, detail)
    }

    /** The box [isWithinWorkRange] accepts, as min/max corners. */
    internal fun workBox(origin: BlockPos, range: Int): com.cobblepalsworld.tag.BoundArea {
        val h = range + WORKSPACE_PADDING_BLOCKS
        val v = maxOf(h, 16)
        return com.cobblepalsworld.tag.BoundArea(origin.add(-h, -v, -h), origin.add(h, v, h))
    }

    internal fun isWithinWorkRange(origin: BlockPos, target: BlockPos, range: Int): Boolean {
        val horizontalRange = range + WORKSPACE_PADDING_BLOCKS
        val verticalRange = maxOf(horizontalRange, 16)
        return abs(target.x - origin.x) <= horizontalRange &&
            abs(target.z - origin.z) <= horizontalRange &&
            abs(target.y - origin.y) <= verticalRange
    }

    /** Only Act legs are claimed; storage legs are shared through transfers. */
    internal fun claimsLeg(leg: TripPlan.Leg): Boolean = leg is TripPlan.Leg.Act

    /**
     * Points the worker at the current leg of [ctx]'s trip and starts walking.
     * Returns false when the leg cannot be started; the worker is then back in IDLE with a backoff.
     */
    internal fun beginLeg(ctx: PhaseContext, target: BlockPos, leg: TripPlan.Leg, activeDetail: String, failedDetail: String): Boolean {
        val world = ctx.world
        val state = ctx.state
        val retry = minOf(ctx.behavior.idleRetryTicks(ctx.tag, state), 40L)
        if (!isWithinWorkRange(ctx.origin, target, TagExecutionEngine.effectiveRange(ctx.tag, state))) {
            abandon(world, state, retry, WorkerStatusReason.PATHING_STALLED, "status.cobblepalsworld.detail.pathing_target_out_of_range")
            return false
        }
        if (!TagExecutionEngine.isLoaded(world, target)) {
            abandon(world, state, retry, WorkerStatusReason.NO_TARGET, "status.cobblepalsworld.detail.no_target_invalid")
            return false
        }
        if (claimsLeg(leg)) {
            if (ClaimManager.isClaimedByOther(target, state.pokemonId, world)) {
                abandon(world, state, minOf(retry, 20L), WorkerStatusReason.TARGET_BUSY, "status.cobblepalsworld.detail.target_busy")
                return false
            }
            ClaimManager.claim(target, state.pokemonId, world)
        }
        state.targetPos = target
        state.arrivalTick = null
        val attempt = NavigationHelper.navigateTo(ctx.entity, target, state, ctx.navigationBudget, MovementPurpose.WORK_TARGET)
        applyNavigationStatus(state, attempt, WorkerStatusReason.NAVIGATING, activeDetail, failedDetail)
        if (attempt == NavigationAttempt.UNREACHABLE) {
            abandon(world, state, ctx.behavior.idleRetryTicks(ctx.tag, state), WorkerStatusReason.PATHING_STALLED,
                "status.cobblepalsworld.detail.pathing_target_unreachable")
            return false
        }
        state.phase = WorkerPhase.NAVIGATING
        return true
    }

    /** Re-checks the target while walking or settling. */
    internal fun targetStillValid(ctx: PhaseContext, target: BlockPos): Boolean {
        if (!TagExecutionEngine.isLoaded(ctx.world, target)) return false
        val leg = ctx.state.trip?.current ?: return false
        if (leg.pos.toBlockPos() != target) return false
        return ctx.behavior.isStillValid(ctx.workContext(), leg)
    }

    /**
     * Credits one completed job toward this worker's mastery for the active role. Callers only call
     * this for a job that did something (WorkResult.Done(didWork = true)). On a tier-up, recompiles
     * the cached cooldown and range so the new perks apply immediately, and plays a celebration.
     */
    internal fun awardMastery(world: World, entity: PokemonEntity, pokemon: Pokemon, tag: TagInstance, state: WorkerState) {
        val newTier = WorkMasteryManager.recordJob(pokemon.uuid, tag.type)
        (world as? ServerWorld)?.let(CobblePalsSaveData::markDirty)
        if (newTier != null) {
            state.invalidateCache()
            WorkVisualHandler.onMasteryTierUp(world, entity)
        }
    }
}
