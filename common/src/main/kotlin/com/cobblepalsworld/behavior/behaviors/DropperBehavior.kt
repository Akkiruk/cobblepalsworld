package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.logistics.DropperLogic
import com.cobblepalsworld.behavior.behaviors.logistics.CargoReturn
import com.cobblepalsworld.behavior.behaviors.logistics.TripBehavior
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.tag.TagType

/**
 * Takes filtered items from the Command Post and drops them on the bound block (the post when
 * unbound). The drop is its own leg, so a bound hopper or chest is fed, not emptied.
 */
object DropperBehavior : TripBehavior() {
    override val tagType = TagType.DROPPER

    // Out of range: only bring held cargo home.
    override fun plan(ctx: WorkContext): TripPlan? =
        if (boundOutOfRange(ctx)) CargoReturn.plan(input(ctx)) else DropperLogic.plan(input(ctx), bound(ctx))

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult =
        afterAct(ctx, DropperLogic.act(input(ctx), bound(ctx), leg))
}
