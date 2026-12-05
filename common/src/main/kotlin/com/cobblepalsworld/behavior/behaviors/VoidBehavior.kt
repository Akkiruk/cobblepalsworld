package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.logistics.TripBehavior
import com.cobblepalsworld.behavior.behaviors.logistics.VoidLogic
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.tag.TagType

/** Deletes filtered items from the Command Post, one leg at the post. */
object VoidBehavior : TripBehavior() {
    override val tagType = TagType.VOID

    /**
     * An empty filter in blacklist mode would match everything and empty the post, so a Void card
     * with no items, tags or mods set does nothing.
     */
    override fun plan(ctx: WorkContext): TripPlan? =
        if (ctx.tag.filter.isEmpty()) null else VoidLogic.plan(input(ctx))

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult =
        if (ctx.tag.filter.isEmpty() && leg is TripPlan.Leg.Act) WorkResult.Done(false)
        else afterAct(ctx, VoidLogic.act(input(ctx), leg))
}
