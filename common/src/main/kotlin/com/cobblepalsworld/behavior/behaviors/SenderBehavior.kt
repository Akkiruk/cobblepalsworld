package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.logistics.SenderLogic
import com.cobblepalsworld.behavior.behaviors.logistics.CargoReturn
import com.cobblepalsworld.behavior.behaviors.logistics.TripBehavior
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.tag.TagType

/** Carries filtered items from the Command Post to the bound storage. Leftovers go back to the post. */
object SenderBehavior : TripBehavior() {
    override val tagType = TagType.SENDER

    // Out of range: only bring held cargo home.
    override fun plan(ctx: WorkContext): TripPlan? =
        if (boundOutOfRange(ctx)) CargoReturn.plan(input(ctx)) else SenderLogic.plan(input(ctx), bound(ctx))

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult =
        afterAct(ctx, SenderLogic.act(input(ctx), bound(ctx), leg))
}
