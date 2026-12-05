package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.world.TripPlanner
import com.cobblepalsworld.behavior.behaviors.world.TripStep
import com.cobblepalsworld.behavior.behaviors.world.VacuumPickup
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleBehavior
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleSupport
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.logistics.core.ItemView
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.McItemKey
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.logistics.mc.toPos
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.TagType
import com.cobblepalsworld.tag.filter.FilterMatcher
import com.mojang.authlib.GameProfile
import net.minecraft.entity.ExperienceOrbEntity
import net.minecraft.entity.ItemEntity
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box

/**
 * Collects loose items around the Command Post. Target selection scans the work range, but pickup only
 * takes what lies within [PICKUP_REACH] of the worker once it has walked there. Items still under their
 * pickup delay (freshly thrown or dropped) and items reserved for another player are left alone.
 * With the XP augment, nearby orbs go to the owner while they are online, and stay put otherwise.
 */
object VacuumBehavior : WorldRoleBehavior() {
    override val tagType = TagType.VACUUM
    override val defaultRange get() = ConfigManager.config.getTagConfig(tagType).range
    override fun idleRetryTicks(tag: TagInstance, state: WorkerState): Long = 30L

    /** How far from the worker a pickup reaches, in blocks. Close to a player's own pickup box. */
    const val PICKUP_REACH = 2.0

    override fun plan(ctx: WorkContext): TripPlan? {
        val carried = WorldRoleSupport.carried(ctx.cargo)
        val budget = effectiveMaxItems(ctx.tag, ctx.state)
        if (carried >= budget) return TripPlan.of(TripPlan.Leg.Unload(ctx.post.toPos()))

        val range = effectiveRange(ctx.tag, ctx.state).toDouble()
        val p = ctx.post
        val box = Box(p.x - range, p.y - range / 2.0, p.z - range, p.x + range + 1, p.y + range / 2.0 + 1, p.z + range + 1)

        val item = ctx.world.getEntitiesByClass(ItemEntity::class.java, box) { collectable(it, ctx.tag, ctx.owner) && hasRoom(ctx, it) }
            .minByOrNull { it.squaredDistanceTo(ctx.entity) }
        var target: BlockPos? = item?.blockPos
        if (target == null && wantsXp(ctx)) {
            target = ctx.world.getEntitiesByClass(ExperienceOrbEntity::class.java, box) { it.isAlive && !it.isRemoved }
                .minByOrNull { it.squaredDistanceTo(ctx.entity) }?.blockPos
        }
        if (target != null && !Endpoints.isLoaded(ctx.world, target)) target = null

        return when (TripPlanner.nextStep(target != null, carried, budget, roomForNext = true)) {
            TripStep.ACT -> TripPlan.of(TripPlan.Leg.Act(target!!.toImmutable().toPos()))
            TripStep.UNLOAD -> TripPlan.of(TripPlan.Leg.Unload(ctx.post.toPos()))
            TripStep.IDLE -> null
        }
    }

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult {
        if (leg is TripPlan.Leg.Unload) return WorldRoleSupport.unloadToPost(ctx)
        if (leg !is TripPlan.Leg.Act) return WorkResult.Done(false)

        val reach = ctx.entity.boundingBox.expand(PICKUP_REACH)
        val budget = (effectiveMaxItems(ctx.tag, ctx.state) - WorldRoleSupport.carried(ctx.cargo)).coerceAtLeast(0)
        val entities = ctx.world.getEntitiesByClass(ItemEntity::class.java, reach) { collectable(it, ctx.tag, ctx.owner) }
            .sortedBy { it.squaredDistanceTo(ctx.entity) }
        val taken = VacuumPickup.take(ctx.cargo, entities.map { ItemView(McItemKey.of(it.stack), it.stack.count) }, budget)

        var collected = 0
        for ((i, entity) in entities.withIndex()) {
            val n = taken[i]
            if (n <= 0) continue
            collected += n
            val stack = entity.stack
            if (n >= stack.count) entity.discard()
            else entity.setStack(stack.copyWithCount(stack.count - n)) // setStack so clients see the new count
        }

        var xp = 0
        if (wantsXp(ctx)) {
            val owner = WorldRoleSupport.onlineOwner(ctx.world, ctx.owner)
            if (owner != null) {
                for (orb in ctx.world.getEntitiesByClass(ExperienceOrbEntity::class.java, reach) { it.isAlive && !it.isRemoved }) {
                    xp += orb.experienceAmount
                    orb.discard()
                }
                if (xp > 0) owner.addExperience(xp)
            }
        }
        return WorkResult.Done(collected > 0 || xp > 0)
    }

    /** The trip is still worth walking if something collectable is still at the target. */
    override fun targetValid(world: ServerWorld, pos: BlockPos, tag: TagInstance): Boolean {
        if (!Endpoints.isLoaded(world, pos)) return false
        val box = Box(pos).expand(1.5)
        return world.getEntitiesByClass(ItemEntity::class.java, box) { it.isAlive && !it.isRemoved && !it.stack.isEmpty }.isNotEmpty() ||
            (tag.augments.vacuumsXp() && world.getEntitiesByClass(ExperienceOrbEntity::class.java, box) { it.isAlive }.isNotEmpty())
    }

    /** XP is only gathered while the owner can receive it, so orbs are never deleted for nobody. */
    private fun wantsXp(ctx: WorkContext): Boolean =
        ctx.tag.augments.vacuumsXp() && WorldRoleSupport.onlineOwner(ctx.world, ctx.owner) != null

    private fun collectable(entity: ItemEntity, tag: TagInstance, owner: GameProfile): Boolean {
        if (!entity.isAlive || entity.isRemoved || entity.stack.isEmpty) return false
        if (entity.cannotPickup()) return false
        val reservedFor = entity.owner
        if (reservedFor is PlayerEntity && reservedFor.uuid != owner.id) return false
        return FilterMatcher.matches(entity.stack, tag.filter)
    }

    private fun hasRoom(ctx: WorkContext, entity: ItemEntity): Boolean = WorldRoleSupport.hasRoomFor(ctx.cargo, entity.stack)
}
