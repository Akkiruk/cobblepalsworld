package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.CobblePalsWorldTags
import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleBehavior
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleSupport
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.Transfers
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.AccessIntent
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.McItemKey
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.logistics.mc.toPos
import com.cobblepalsworld.navigation.ClaimManager
import com.cobblepalsworld.platform.DropCapture
import com.cobblepalsworld.platform.WorldActions
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.TagType
import com.cobblepalsworld.tag.filter.FilterMatcher
import net.minecraft.command.argument.EntityAnchorArgumentType
import net.minecraft.item.ItemStack
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.Hand
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d

/**
 * Right-clicks the bound block as the owner with an item from cargo, restocking from the Command Post.
 * Does what a player's click does: use the item on the face toward the worker, and if the block and
 * item both pass, use the item at the block (buckets, which aim by ray). Any screen the click opens
 * is closed at once, and everything the actor ends up holding goes back into cargo.
 */
object ActivatorBehavior : WorldRoleBehavior() {
    override val tagType = TagType.ACTIVATOR
    override val defaultRange get() = ConfigManager.config.getTagConfig(tagType).range
    override fun idleRetryTicks(tag: TagInstance, state: WorkerState): Long = 30L

    override fun plan(ctx: WorkContext): TripPlan? {
        val bound = ctx.tag.boundPos ?: return null
        if (!ctx.inWorkRange(bound) || !targetValid(ctx.world, bound, ctx.tag)) return null
        if (ClaimManager.isClaimedByOther(bound, ctx.pokemonId, ctx.world)) return null

        val usable = usableFilter(ctx.tag)
        if (ctx.cargo.contents().any { it.amount > 0 && usable(it.key) }) return TripPlan.of(TripPlan.Leg.Act(bound.toPos()))
        // Results it cannot use (empty buckets, bowls) go home before restocking, so cargo never clogs.
        if (ctx.cargo.contents().any { it.amount > 0 }) return TripPlan.of(TripPlan.Leg.Unload(ctx.post.toPos()))

        val post = Endpoints.at(ctx.world, ctx.post, AccessIntent.EXTRACT) ?: return null
        if (!Transfers.canMoveAny(post, ctx.cargo, usable)) return null
        return TripPlan.of(TripPlan.Leg.Load(ctx.post.toPos()), TripPlan.Leg.Act(bound.toPos()))
    }

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult = when (leg) {
        is TripPlan.Leg.Load -> restock(ctx, leg.pos.toBlockPos())
        is TripPlan.Leg.Act -> use(ctx, leg.pos.toBlockPos())
        is TripPlan.Leg.Unload -> WorldRoleSupport.unloadToPost(ctx)
    }

    private fun restock(ctx: WorkContext, pos: BlockPos): WorkResult {
        val post = Endpoints.at(ctx.world, pos, AccessIntent.EXTRACT) ?: return WorkResult.Done(false)
        val moved = Transfers.move(
            post, ctx.cargo, effectiveMaxItems(ctx.tag, ctx.state), usableFilter(ctx.tag),
            Endpoints.worldDrop(ctx.world, ctx.entity.pos)
        ).moved
        return if (moved > 0) WorkResult.NextLeg else WorkResult.Done(false)
    }

    private fun use(ctx: WorkContext, target: BlockPos): WorkResult {
        if (!targetValid(ctx.world, target, ctx.tag)) return WorkResult.Done(false)
        val usable = usableFilter(ctx.tag)
        val key = ctx.cargo.contents().firstOrNull { it.amount > 0 && usable(it.key) }?.key as? McItemKey
            ?: return WorkResult.Done(false)

        val actor = WorldActions.platform.actorFor(ctx.world, ctx.owner)
        WorldRoleSupport.sweepActor(ctx, actor) // never start with anything left from another job
        if (!WorldActions.platform.vanillaMayModify(actor, target)) {
            ctx.state.setStatus(WorkerStatusReason.NO_TARGET, WorldRoleSupport.DETAIL_PROTECTED)
            return WorkResult.Blocked
        }

        val face = faceToward(target, ctx.entity.blockPos)
        aim(actor, target, face)
        actor.inventory.selectedSlot = 0
        val held = WorldRoleSupport.takeStack(ctx.cargo, key)
        actor.setStackInHand(Hand.MAIN_HAND, held)

        var accepted = false
        // shears on a beehive, a brush on sus sand: those drop into the world, not the hand
        val captured = DropCapture.around(ctx.world, target) {
            try {
                val hit = BlockHitResult(Vec3d.ofCenter(target).add(Vec3d.of(face.vector).multiply(0.5)), face, target, false)
                accepted = WorldActions.platform.useItemOnBlock(actor, ctx.world, actor.getStackInHand(Hand.MAIN_HAND), hit)
                if (!accepted && !actor.getStackInHand(Hand.MAIN_HAND).isEmpty) {
                    accepted = WorldActions.platform.useItem(actor, ctx.world, actor.getStackInHand(Hand.MAIN_HAND))
                }
            } finally {
                WorldRoleSupport.sweepActor(ctx, actor) // closes screens, returns hand and any results to cargo
            }
        }
        if (captured.drops.isNotEmpty()) WorldRoleSupport.stash(ctx, WorldRoleSupport.views(captured.drops), target)
        WorldRoleSupport.grantXp(ctx, captured.xp)

        if (!accepted) ctx.state.setStatus(WorkerStatusReason.NO_TARGET, WorldRoleSupport.DETAIL_NO_EFFECT)
        return WorkResult.Done(accepted)
    }

    override fun targetValid(world: ServerWorld, pos: BlockPos, tag: TagInstance): Boolean =
        Endpoints.isLoaded(world, pos) && !world.getBlockState(pos).isAir

    private fun usableFilter(tag: TagInstance): (ItemKey) -> Boolean = { key ->
        key is McItemKey &&
            !key.toStack(1).isIn(CobblePalsWorldTags.Items.ACTIVATOR_BLACKLIST) &&
            FilterMatcher.matches(key, tag.filter)
    }

    /** The face of [target] that looks at the worker; straight up when the worker stands on or over it. */
    private fun faceToward(target: BlockPos, from: BlockPos): Direction {
        val dx = from.x - target.x
        val dy = from.y - target.y
        val dz = from.z - target.z
        if (dy > 0 && kotlin.math.abs(dx) <= 1 && kotlin.math.abs(dz) <= 1) return Direction.UP
        return Direction.getFacing(dx.toDouble(), dy.toDouble(), dz.toDouble())
    }

    /** Puts the actor's eyes just outside [face], looking at the block, so ray-aimed items hit it. */
    private fun aim(actor: ServerPlayerEntity, target: BlockPos, face: Direction) {
        val eye = Vec3d.ofCenter(target).add(Vec3d.of(face.vector).multiply(1.1))
        actor.refreshPositionAndAngles(eye.x, eye.y - actor.standingEyeHeight, eye.z, 0f, 0f)
        actor.lookAt(EntityAnchorArgumentType.EntityAnchor.EYES, Vec3d.ofCenter(target))
    }
}
