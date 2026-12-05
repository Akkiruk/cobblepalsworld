package com.cobblepalsworld.behavior.behaviors.logistics

import com.cobblepalsworld.behavior.TagBehavior
import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.logistics.mc.toPos
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.filter.FilterMatcher
import java.util.UUID

/**
 * Base for the logistics roles. Subclasses do plan, act and
 * isStillValid on top of the pure logic in LogisticsRoles.kt.
 */
abstract class TripBehavior : TagBehavior {
    override val defaultRange: Int get() = ConfigManager.config.getTagConfig(tagType).range

    /** Per-worker runtime state of the subclass. */
    protected open fun forgetWorker(pokemonId: UUID) {}

    /** Global runtime state of the subclass. */
    protected open fun forgetAll() {}

    protected fun input(ctx: WorkContext): RoleInput = RoleInput(
        worker = ctx.pokemonId,
        post = ctx.post.toPos(),
        cargo = ctx.cargo,
        access = McLogisticsAccess(ctx.world, ctx.entity.blockPos, ctx.entity.pos),
        filter = FilterMatcher.predicate(ctx.tag.filter),
        budget = effectiveMaxItems(ctx.tag, ctx.state).coerceAtLeast(1)
    )

    protected fun bound(ctx: WorkContext): com.cobblepalsworld.logistics.core.Pos? = ctx.tag.boundPos?.toPos()

    /** A bound target outside the work range would be refused by the engine on every try. */
    protected fun boundOutOfRange(ctx: WorkContext): Boolean = ctx.tag.boundPos?.let { !ctx.inWorkRange(it) } ?: false

    protected fun afterAct(ctx: WorkContext, result: WorkResult): WorkResult {
        if (result != WorkResult.Retry) CobblePalsSaveData.markDirty(ctx.world)
        return result
    }

    override fun isStillValid(ctx: WorkContext, leg: TripPlan.Leg): Boolean =
        Endpoints.isLoaded(ctx.world, leg.pos.toBlockPos())

    override fun onWorkerCleanup(pokemonId: UUID) {
        forgetWorker(pokemonId)
    }

    override fun onRuntimeReset() {
        forgetAll()
    }

    override fun arrivalTolerance(tag: TagInstance, state: WorkerState): Double = 3.0

    override fun arrivalDelayTicks(tag: TagInstance, state: WorkerState): Long = TagExecutionEngine.defaultArrivalDelayTicks()

    override fun cooldownTicks(tag: TagInstance, state: WorkerState): Long = TagExecutionEngine.defaultCooldownTicks(tag, state)

    override fun idleRetryTicks(tag: TagInstance, state: WorkerState): Long = TagExecutionEngine.defaultIdleRetryTicks()

    override fun effectiveRange(tag: TagInstance, state: WorkerState): Int = TagExecutionEngine.effectiveRange(tag, state)

    override fun effectiveMaxItems(tag: TagInstance, state: WorkerState): Int = TagExecutionEngine.effectiveMaxItems(tag, state)
}
