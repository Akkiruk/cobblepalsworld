package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.CobblePalsWorldTags
import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.world.BreakerRules
import com.cobblepalsworld.behavior.behaviors.world.TripPlanner
import com.cobblepalsworld.behavior.behaviors.world.TripStep
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleBehavior
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleSupport
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.logistics.mc.toPos
import com.cobblepalsworld.navigation.ClaimManager
import com.cobblepalsworld.platform.BreakResult
import com.cobblepalsworld.platform.WorldActions
import com.cobblepalsworld.router.RouterBlockEntity
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.TagType
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.registry.Registries
import net.minecraft.registry.tag.BlockTags
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos

/**
 * Breaks the bound block as the owner, through the real break path (loader break event, claims,
 * spawn protection, loot with a tool, XP), and keeps the drops in cargo. It fills cargo over several
 * breaks and carries one load to the Command Post when the trip budget is reached or the target
 * is gone.
 */
object BreakerBehavior : WorldRoleBehavior() {
    override val tagType = TagType.BREAKER
    override val defaultRange get() = ConfigManager.config.getTagConfig(tagType).range
    override fun arrivalDelayTicks(tag: TagInstance, state: WorkerState): Long = 0L
    override fun cooldownTicks(tag: TagInstance, state: WorkerState): Long = 1L

    override fun plan(ctx: WorkContext): TripPlan? {
        val bound = ctx.tag.boundPos
        val breakable = bound != null && ctx.inWorkRange(bound) && targetValid(ctx.world, bound, ctx.tag) &&
            !ClaimManager.isClaimedByOther(bound, ctx.pokemonId, ctx.world)
        val room = breakable && WorldRoleSupport.hasRoomFor(ctx.cargo, ItemStack(ctx.world.getBlockState(bound!!).block.asItem()))
        return when (TripPlanner.nextStep(breakable, WorldRoleSupport.carried(ctx.cargo), effectiveMaxItems(ctx.tag, ctx.state), room)) {
            TripStep.ACT -> TripPlan.of(TripPlan.Leg.Act(bound!!.toPos()))
            TripStep.UNLOAD -> TripPlan.of(TripPlan.Leg.Unload(ctx.post.toPos()))
            TripStep.IDLE -> null
        }
    }

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult {
        if (leg is TripPlan.Leg.Unload) return WorldRoleSupport.unloadToPost(ctx)
        if (leg !is TripPlan.Leg.Act) return WorkResult.Done(false)
        val pos = leg.pos.toBlockPos()
        if (!targetValid(ctx.world, pos, ctx.tag)) return WorkResult.Done(false)

        val state = ctx.world.getBlockState(pos)
        val actor = WorldRoleSupport.actorAt(ctx, pos)
        val result = WorldActions.platform.breakBlock(actor, pos, toolFor(state))
        // Anything a mod handed straight to the actor goes into cargo, never stays on the fake player.
        WorldRoleSupport.sweepActor(ctx, actor)
        return when (result) {
            is BreakResult.Broken -> {
                WorldRoleSupport.stash(ctx, WorldRoleSupport.views(result.drops), pos)
                WorldRoleSupport.grantXp(ctx, result.xp)
                WorkResult.Done(true)
            }
            BreakResult.Denied -> {
                ctx.state.setStatus(WorkerStatusReason.NO_TARGET, WorldRoleSupport.DETAIL_PROTECTED)
                WorkResult.Blocked
            }
            BreakResult.Failed -> WorkResult.Done(false)
        }
    }

    /** Loaded first, then the ban rules. Never reads an unloaded chunk. */
    override fun targetValid(world: ServerWorld, pos: BlockPos, tag: TagInstance): Boolean {
        if (!Endpoints.isLoaded(world, pos)) return false
        val state = world.getBlockState(pos)
        if (state.isAir) return false
        return !BreakerRules.isBanned(
            id = Registries.BLOCK.getId(state.block).toString(),
            hardness = state.getHardness(world, pos),
            inBlacklistTag = state.isIn(CobblePalsWorldTags.Blocks.BREAKER_BLACKLIST),
            isCommandPost = world.getBlockEntity(pos) is RouterBlockEntity
        )
    }

    /** Unenchanted netherite tool of the right kind, so harvest-level checks pass and loot is honest. */
    private fun toolFor(state: BlockState): ItemStack = when {
        state.isIn(BlockTags.PICKAXE_MINEABLE) -> ItemStack(Items.NETHERITE_PICKAXE)
        state.isIn(BlockTags.AXE_MINEABLE) -> ItemStack(Items.NETHERITE_AXE)
        state.isIn(BlockTags.SHOVEL_MINEABLE) -> ItemStack(Items.NETHERITE_SHOVEL)
        state.isIn(BlockTags.HOE_MINEABLE) -> ItemStack(Items.NETHERITE_HOE)
        state.isOf(Blocks.COBWEB) -> ItemStack(Items.NETHERITE_SWORD)
        else -> ItemStack(Items.NETHERITE_PICKAXE)
    }
}
