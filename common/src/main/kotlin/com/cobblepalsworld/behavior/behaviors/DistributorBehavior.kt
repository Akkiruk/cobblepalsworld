package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.logistics.DistributorLogic
import com.cobblepalsworld.behavior.behaviors.logistics.TripBehavior
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.toPos
import com.cobblepalsworld.tag.TagInstance
import java.util.UUID

/**
 * Spreads filtered items from the Command Post over the card's explicit targets (bound position
 * plus extra targets in this dimension). There is no range scan fallback.
 *
 * Regulation: with the Regulator augment, or a "Keep" amount below 64 set on the card, each target
 * is topped up to that many of each item and no further.
 */
object DistributorBehavior : TripBehavior() {
    override val tagType = com.cobblepalsworld.tag.TagType.DISTRIBUTOR

    /** Cap on how many targets one card may list for a trip. */
    private const val MAX_TARGETS = 32
    private const val DEFAULT_KEEP = 64

    private val logic = DistributorLogic()

    override fun forgetWorker(pokemonId: UUID) = logic.forget(pokemonId)

    override fun forgetAll() = logic.reset()

    private fun settings(ctx: WorkContext): DistributorLogic.Settings {
        val tag = ctx.tag
        val dimension = ctx.world.registryKey.value.toString()
        val targets = buildList {
            tag.boundPos?.takeIf(ctx::inWorkRange)?.let { add(it.toPos()) }
            tag.settings.extraTargets
                .filter { it.dimensionId == dimension && ctx.inWorkRange(it.pos) }
                .forEach { add(it.pos.toPos()) }
        }.distinct().take(MAX_TARGETS)
        return DistributorLogic.Settings(
            targets = targets,
            strategy = tag.settings.targetStrategy,
            regulateTo = regulateTo(tag),
            terminateAfterSuccess = tag.settings.terminateAfterSuccess
        )
    }

    private fun regulateTo(tag: TagInstance): Int? {
        val amount = tag.settings.regulatorAmount.coerceIn(1, DEFAULT_KEEP)
        return if (tag.augments.isRegulator() || amount < DEFAULT_KEEP) amount else null
    }

    override fun plan(ctx: WorkContext): TripPlan? = logic.plan(input(ctx), settings(ctx))

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult =
        afterAct(ctx, logic.act(input(ctx), settings(ctx), leg))
}
