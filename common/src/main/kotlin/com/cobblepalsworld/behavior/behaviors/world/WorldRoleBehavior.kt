package com.cobblepalsworld.behavior.behaviors.world

import com.cobblepalsworld.behavior.TagBehavior
import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.tag.TagInstance
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos

/** Base of the four world roles: Breaker, Harvester, Vacuum, Activator. */
abstract class WorldRoleBehavior : TagBehavior {
    /** Act-leg validity from world state only. Must do its loaded check before any block read. */
    protected abstract fun targetValid(world: ServerWorld, pos: BlockPos, tag: TagInstance): Boolean

    override fun isStillValid(ctx: WorkContext, leg: TripPlan.Leg): Boolean = when (leg) {
        is TripPlan.Leg.Act -> targetValid(ctx.world, leg.pos.toBlockPos(), ctx.tag)
        else -> true
    }
}
