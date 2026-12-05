package com.cobblepalsworld.router

import com.mojang.serialization.MapCodec
import dev.architectury.registry.menu.MenuRegistry
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.block.Block
import net.minecraft.block.BlockRenderType
import net.minecraft.block.BlockState
import net.minecraft.block.BlockWithEntity
import net.minecraft.block.entity.BlockEntity
import net.minecraft.block.entity.BlockEntityTicker
import net.minecraft.block.entity.BlockEntityType
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.item.Item
import net.minecraft.item.ItemPlacementContext
import net.minecraft.item.tooltip.TooltipType
import net.minecraft.item.ItemStack
import net.minecraft.state.StateManager
import net.minecraft.state.property.Properties
import net.minecraft.text.Text
import net.minecraft.util.ActionResult
import net.minecraft.util.Formatting
import net.minecraft.util.ItemScatterer
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.world.World

class RouterBlock(settings: Settings) : BlockWithEntity(settings) {
    override fun appendTooltip(stack: ItemStack, context: Item.TooltipContext, tooltip: MutableList<Text>, options: TooltipType) {
        for (i in 1..3) tooltip.add(Text.translatable("tooltip.cobblepalsworld.router.$i").formatted(Formatting.GRAY))
        tooltip.add(Text.translatable("tooltip.cobblepalsworld.router.4").formatted(Formatting.DARK_GRAY))
    }

    companion object {
        val CODEC: MapCodec<RouterBlock> = createCodec(::RouterBlock)
    }

    init {
        defaultState = stateManager.defaultState
            .with(Properties.HORIZONTAL_FACING, net.minecraft.util.math.Direction.NORTH)
            .with(Properties.POWERED, false)
    }

    override fun getCodec(): MapCodec<out BlockWithEntity> = CODEC

    override fun appendProperties(builder: StateManager.Builder<Block, BlockState>) {
        builder.add(Properties.HORIZONTAL_FACING, Properties.POWERED)
    }

    override fun getPlacementState(ctx: ItemPlacementContext): BlockState {
        return defaultState.with(Properties.HORIZONTAL_FACING, ctx.horizontalPlayerFacing.opposite)
    }

    override fun createBlockEntity(pos: BlockPos, state: BlockState): BlockEntity = RouterBlockEntity(pos, state)

    override fun getRenderType(state: BlockState): BlockRenderType = BlockRenderType.MODEL

    override fun onUse(state: BlockState, world: World, pos: BlockPos, player: PlayerEntity, hit: BlockHitResult): ActionResult {
        val blockEntity = world.getBlockEntity(pos) as? RouterBlockEntity ?: return ActionResult.PASS
        if (!blockEntity.canAccess(player)) {
            if (!world.isClient) {
                player.sendMessage(Text.translatable("message.cobblepalsworld.post_secured").formatted(Formatting.RED), true)
            }
            return ActionResult.SUCCESS
        }

        if (player is ServerPlayerEntity) {
            // An ownerless post (placed by a dispenser, structure or command) is claimed by the
            // first player to open it in person. Packets never claim a post.
            blockEntity.setOwner(player)
            MenuRegistry.openExtendedMenu(player, blockEntity)
        }
        return ActionResult.SUCCESS
    }

    override fun onPlaced(world: World, pos: BlockPos, state: BlockState, placer: LivingEntity?, itemStack: ItemStack) {
        super.onPlaced(world, pos, state, placer, itemStack)
        val player = placer as? PlayerEntity ?: return
        val blockEntity = world.getBlockEntity(pos) as? RouterBlockEntity ?: return
        blockEntity.setOwner(player)
    }

    override fun onStateReplaced(state: BlockState, world: World, pos: BlockPos, newState: BlockState, moved: Boolean) {
        if (!state.isOf(newState.block)) {
            (world.getBlockEntity(pos) as? RouterBlockEntity)?.let { router ->
                (world as? net.minecraft.server.world.ServerWorld)?.let { serverWorld ->
                    router.clearControlledAssignments(serverWorld)
                    router.flushPendingOverflow(serverWorld)
                }
                ItemScatterer.spawn(world, pos, router)
                world.updateComparators(pos, this)
            }
        }
        super.onStateReplaced(state, world, pos, newState, moved)
    }

    override fun hasComparatorOutput(state: BlockState): Boolean = true

    override fun getComparatorOutput(state: BlockState, world: World, pos: BlockPos): Int {
        val inventory = world.getBlockEntity(pos) as? RouterBlockEntity ?: return 0
        return inventory.comparatorOutput()
    }

    // No redstone power: the old "powered while busy" output locked adjacent hoppers. Busy state
    // is visual (POWERED blockstate); the signal is the comparator output above.

    override fun <T : BlockEntity> getTicker(
        world: World,
        state: BlockState,
        type: BlockEntityType<T>
    ): BlockEntityTicker<T>? {
        return validateTicker(type, RouterRegistry.ROUTER_BLOCK_ENTITY.get(), RouterBlockEntity::tick)
    }
}