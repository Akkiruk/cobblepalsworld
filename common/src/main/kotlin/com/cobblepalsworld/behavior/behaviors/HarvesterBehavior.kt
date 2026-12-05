package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.world.HarvestScan
import com.cobblepalsworld.behavior.behaviors.world.Replant
import com.cobblepalsworld.behavior.behaviors.world.TripPlanner
import com.cobblepalsworld.behavior.behaviors.world.TripStep
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleBehavior
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleSupport
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.McItemKey
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.logistics.mc.toPos
import com.cobblepalsworld.navigation.ClaimManager
import com.cobblepalsworld.platform.BreakResult
import com.cobblepalsworld.platform.DropCapture
import com.cobblepalsworld.platform.WorldActions
import com.cobblepalsworld.tag.BoundArea
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.TagType
import com.cobblemon.mod.common.block.ApricornBlock
import com.cobblemon.mod.common.block.BerryBlock
import com.cobblemon.mod.common.block.HeartyGrainsBlock
import com.cobblemon.mod.common.block.NutBushBlock
import net.minecraft.block.Block
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.block.CactusBlock
import net.minecraft.block.CaveVines
import net.minecraft.block.CocoaBlock
import net.minecraft.block.CropBlock
import net.minecraft.block.NetherWartBlock
import net.minecraft.block.SugarCaneBlock
import net.minecraft.block.SweetBerryBushBlock
import net.minecraft.block.enums.DoubleBlockHalf
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.Hand
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d

/**
 * Harvests mature crops in the bound area as the owner and replants them. Crops (Cobblemon's included),
 * nether wart and cocoa break and replant by spending one seed from their own drops. Things you pick by
 * hand (sweet and glow berries, berry trees, apricorns, galarica nuts) get an empty-hand right-click.
 * Cane, cactus and bamboo go from the top down so nothing pops off loose, and hearty grains only lose
 * the top half, the bottom regrows. Melons and pumpkins break, the stem stays.
 */
object HarvesterBehavior : WorldRoleBehavior() {
    override val tagType = TagType.HARVESTER
    override val defaultRange get() = ConfigManager.config.getTagConfig(tagType).range
    override fun idleRetryTicks(tag: TagInstance, state: WorkerState): Long = 30L
    private const val MAX_BLOCKS_PER_TARGET_SEARCH = 512

    private enum class Kind { CROP, WART, COCOA, PICK, GOURD, TOP }

    override fun plan(ctx: WorkContext): TripPlan? {
        val carried = WorldRoleSupport.carried(ctx.cargo)
        val budget = effectiveMaxItems(ctx.tag, ctx.state)
        if (carried >= budget) return TripPlan.of(TripPlan.Leg.Unload(ctx.post.toPos()))

        val target = findMature(ctx)
        val room = target != null &&
            WorldRoleSupport.hasRoomFor(ctx.cargo, ItemStack(ctx.world.getBlockState(target).block.asItem()))
        return when (TripPlanner.nextStep(target != null, carried, budget, room)) {
            TripStep.ACT -> TripPlan.of(TripPlan.Leg.Act(target!!.toPos()))
            TripStep.UNLOAD -> TripPlan.of(TripPlan.Leg.Unload(ctx.post.toPos()))
            TripStep.IDLE -> null
        }
    }

    private fun findMature(ctx: WorkContext): BlockPos? {
        val area = harvestArea(ctx.tag)?.let(ctx::clipToWorkRange) ?: return null
        val volume = area.volume()
        if (volume <= 0) return null
        val result = HarvestScan.find(volume, ctx.state.searchCursor, MAX_BLOCKS_PER_TARGET_SEARCH) { index ->
            val pos = area.positionAt(index)
            kindAt(ctx.world, pos) != null && !ClaimManager.isClaimedByOther(pos, ctx.pokemonId, ctx.world)
        }
        ctx.state.searchCursor = result.nextCursor
        return result.foundIndex?.let { area.positionAt(it).toImmutable() }
    }

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult {
        if (leg is TripPlan.Leg.Unload) return WorldRoleSupport.unloadToPost(ctx)
        if (leg !is TripPlan.Leg.Act) return WorkResult.Done(false)
        val pos = leg.pos.toBlockPos()
        val kind = kindAt(ctx.world, pos) ?: return WorkResult.Done(false)
        val state = ctx.world.getBlockState(pos)
        val actor = WorldRoleSupport.actorAt(ctx, pos)
        WorldRoleSupport.sweepActor(ctx, actor) // start empty-handed without deleting anything

        if (kind == Kind.PICK) {
            var accepted = false
            val hit = BlockHitResult(Vec3d.ofCenter(pos), Direction.UP, pos, false)
            val captured = DropCapture.around(ctx.world, pos) {
                accepted = WorldActions.platform.useItemOnBlock(actor, ctx.world, ItemStack.EMPTY, hit)
            }
            WorldRoleSupport.sweepActor(ctx, actor)
            if (captured.drops.isEmpty()) {
                if (!accepted) ctx.state.setStatus(WorkerStatusReason.NO_TARGET, WorldRoleSupport.DETAIL_PROTECTED)
                return WorkResult.Done(false)
            }
            WorldRoleSupport.stash(ctx, WorldRoleSupport.views(captured.drops), pos)
            return WorkResult.Done(true)
        }

        // Read before the break: the seed and the replant state come from the mature block.
        val seed = seedFor(kind, state, ctx.world, pos)
        val replantState = replantStateFor(kind, state)

        val result = WorldActions.platform.breakBlock(actor, pos, ItemStack.EMPTY)
        WorldRoleSupport.sweepActor(ctx, actor)
        return when (result) {
            is BreakResult.Broken -> {
                var drops = WorldRoleSupport.views(result.drops)
                if (replantState != null) {
                    val allowed = ctx.world.getBlockState(pos).isAir &&
                        replantState.canPlaceAt(ctx.world, pos) &&
                        WorldActions.platform.mayModify(actor, pos)
                    val decision = Replant.consumeSeed(drops, seed, allowed)
                    if (decision.replant) ctx.world.setBlockState(pos, replantState, Block.NOTIFY_ALL)
                    drops = decision.drops
                }
                WorldRoleSupport.stash(ctx, drops, pos)
                WorldRoleSupport.grantXp(ctx, result.xp)
                WorkResult.Done(true)
            }
            BreakResult.Denied -> {
                // One protected crop must not stall the whole field: the scan cursor has moved past it.
                ctx.state.setStatus(WorkerStatusReason.NO_TARGET, WorldRoleSupport.DETAIL_PROTECTED)
                WorkResult.Done(false)
            }
            BreakResult.Failed -> WorkResult.Done(false)
        }
    }

    override fun targetValid(world: ServerWorld, pos: BlockPos, tag: TagInstance): Boolean = kindAt(world, pos) != null

    /** What is ready to harvest at [pos], or null. Loaded check first; never loads a chunk. */
    private fun kindAt(world: ServerWorld, pos: BlockPos): Kind? {
        if (!Endpoints.isLoaded(world, pos)) return null
        val state = world.getBlockState(pos)
        val block = state.block
        return when {
            // breaking the bottom half would take the whole plant, the top alone lets it regrow
            block is HeartyGrainsBlock ->
                if (state.get(HeartyGrainsBlock.HALF) == DoubleBlockHalf.UPPER && block.isMature(state)) Kind.TOP else null
            block is CropBlock -> if (block.isMature(state)) Kind.CROP else null
            block is NetherWartBlock -> if (state.get(NetherWartBlock.AGE) >= 3) Kind.WART else null
            block is CocoaBlock -> if (state.get(CocoaBlock.AGE) >= 2) Kind.COCOA else null
            block is SweetBerryBushBlock -> if (state.get(SweetBerryBushBlock.AGE) >= 2) Kind.PICK else null
            block is CaveVines -> if (CaveVines.hasBerries(state)) Kind.PICK else null
            block is BerryBlock -> if (state.get(BerryBlock.AGE) == BerryBlock.FRUIT_AGE) Kind.PICK else null
            block is ApricornBlock -> if (state.get(ApricornBlock.AGE) == ApricornBlock.MAX_AGE) Kind.PICK else null
            block is NutBushBlock -> if (state.get(NutBushBlock.AGE) == NutBushBlock.MAX_AGE) Kind.PICK else null
            state.isOf(Blocks.MELON) || state.isOf(Blocks.PUMPKIN) -> Kind.GOURD
            // top of a column at least two tall, the base always stays
            block is SugarCaneBlock || block is CactusBlock || state.isOf(Blocks.BAMBOO) ->
                if (world.getBlockState(pos.down()).isOf(block) && !world.getBlockState(pos.up()).isOf(block)) Kind.TOP else null
            else -> null
        }
    }

    private fun seedFor(kind: Kind, state: BlockState, world: ServerWorld, pos: BlockPos): McItemKey? = when (kind) {
        Kind.CROP -> McItemKey.ofOrNull(state.block.getPickStack(world, pos, state))
        Kind.WART -> McItemKey.of(ItemStack(Items.NETHER_WART))
        Kind.COCOA -> McItemKey.of(ItemStack(Items.COCOA_BEANS))
        else -> null
    }

    private fun replantStateFor(kind: Kind, state: BlockState): BlockState? = when (kind) {
        Kind.CROP -> (state.block as CropBlock).withAge(0)
        Kind.WART -> state.with(NetherWartBlock.AGE, 0)
        Kind.COCOA -> state.with(CocoaBlock.AGE, 0)
        else -> null
    }

    private fun harvestArea(tag: TagInstance): BoundArea? =
        tag.boundArea ?: tag.boundPos?.let { BoundArea.of(it, it) }
}
