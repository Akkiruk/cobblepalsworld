package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.logistics.PullerLogic
import com.cobblepalsworld.behavior.behaviors.logistics.CargoReturn
import com.cobblepalsworld.behavior.behaviors.logistics.TripBehavior
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.tag.TagType

/** Carries filtered items from the bound storage into the Command Post. Waits while the post is full. */
object PullerBehavior : TripBehavior() {
    override val tagType = TagType.PULLER

    // Out of range: only bring held cargo home.
    override fun plan(ctx: WorkContext): TripPlan? =
        if (boundOutOfRange(ctx)) CargoReturn.plan(input(ctx)) else PullerLogic.plan(input(ctx), bound(ctx))

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult =
        afterAct(ctx, PullerLogic.act(input(ctx), bound(ctx), leg))
}
