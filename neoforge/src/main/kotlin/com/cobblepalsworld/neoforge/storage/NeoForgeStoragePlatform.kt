package com.cobblepalsworld.neoforge.storage

import com.cobblepalsworld.CobblePalsWorld
import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.ItemView
import com.cobblepalsworld.logistics.core.Mode
import com.cobblepalsworld.logistics.core.mergeViews
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.McItemKey
import com.cobblepalsworld.logistics.mc.StoragePlatform
import com.cobblepalsworld.router.RouterBlockEntity
import com.cobblepalsworld.router.RouterRegistry
import net.minecraft.entity.Entity
import net.minecraft.entity.ItemEntity
import net.minecraft.item.ItemStack
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.neoforged.neoforge.capabilities.Capabilities
import net.neoforged.neoforge.capabilities.ICapabilityProvider
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent
import net.neoforged.neoforge.items.IItemHandler
import net.neoforged.neoforge.items.ItemHandlerHelper
import net.neoforged.neoforge.items.wrapper.InvWrapper

/**
 * NeoForge adapter over the 1.21 capability API. Covers vanilla containers (NeoForge registers
 * wrappers for them) and every mod that exposes Capabilities.ItemHandler.BLOCK.
 * No atomicMove: the core's commit-and-refund covers it.
 */
object NeoForgeStoragePlatform : StoragePlatform {
    override fun find(world: ServerWorld, pos: BlockPos, side: Direction?): ItemEndpoint? {
        val immutable = pos.toImmutable()
        val state = world.getBlockState(immutable)
        val be = world.getBlockEntity(immutable)
        val handler = world.getCapability(Capabilities.ItemHandler.BLOCK, immutable, state, be, side) ?: return null
        val block = state.block
        val validity = {
            Endpoints.isLoaded(world, immutable) && if (be != null) {
                !be.isRemoved && world.getBlockEntity(immutable) === be
            } else {
                world.getBlockState(immutable).block === block
            }
        }
        return ItemHandlerEndpoint(handler, validity) { stack -> spill(world, immutable, stack) }
    }

    override fun find(entity: Entity, side: Direction?): ItemEndpoint? {
        val handler = entity.getCapability(Capabilities.ItemHandler.ENTITY_AUTOMATION, side) ?: return null
        val world = entity.world as? ServerWorld
        return ItemHandlerEndpoint(handler, { !entity.isRemoved && entity.isAlive }) { stack ->
            if (world != null) spill(world, entity.blockPos, stack)
        }
    }

    /**
     * Exposes the Command Post buffer (the 27 storage slots only, never cards or augments) to pipes
     * and storage mods. Fixes D2.
     */
    fun registerCapabilities(event: RegisterCapabilitiesEvent) {
        event.registerBlockEntity(
            Capabilities.ItemHandler.BLOCK,
            RouterRegistry.ROUTER_BLOCK_ENTITY.get(),
            ICapabilityProvider<RouterBlockEntity, Direction?, IItemHandler> { be, _ -> InvWrapper(be.storageInventory()) }
        )
    }

    private fun spill(world: ServerWorld, pos: BlockPos, stack: ItemStack) {
        if (stack.isEmpty) return
        CobblePalsWorld.LOGGER.warn("Item handler at {} returned an unexpected stack {}; dropping it in the world", pos, stack)
        val entity = ItemEntity(world, pos.x + 0.5, pos.y + 1.0, pos.z + 0.5, stack)
        entity.setToDefaultPickupDelay()
        world.spawnEntity(entity)
    }
}

/**
 * An IItemHandler as an ItemEndpoint. Every slot is visited at most once per pass, so SIMULATE
 * reports what COMMIT would do for any handler whose simulate is honest.
 */
class ItemHandlerEndpoint(
    private val handler: IItemHandler,
    private val validity: () -> Boolean,
    /** Receives a stack the handler handed back that we did not ask for. Never called in practice. */
    private val spill: (ItemStack) -> Unit
) : ItemEndpoint {
    override fun isValid(): Boolean = validity()

    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0 || key !is McItemKey || !isValid()) return 0
        val simulate = mode == Mode.SIMULATE
        val slots = handler.slots
        var remaining = amount

        // Pass 1: top up matching stacks. Pass 2: empty slots. Same order as insertItemStacked.
        for (pass in 0..1) {
            for (slot in 0 until slots) {
                if (remaining <= 0) return amount
                val existing = handler.getStackInSlot(slot)
                val eligible = if (pass == 0) key.matches(existing) else existing.isEmpty
                if (!eligible) continue
                val offer = minOf(remaining, maxOf(handler.getSlotLimit(slot), key.maxStackSize))
                if (offer <= 0) continue
                val rest = handler.insertItem(slot, key.toStack(offer), simulate)
                val accepted = offer - rest.count.coerceIn(0, offer)
                remaining -= accepted
            }
        }
        return amount - remaining
    }

    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0 || key !is McItemKey || !isValid()) return 0
        var remaining = amount
        for (slot in 0 until handler.slots) {
            if (remaining <= 0) break
            if (!key.matches(handler.getStackInSlot(slot))) continue
            val preview = handler.extractItem(slot, remaining, true)
            if (preview.isEmpty || !key.matches(preview)) continue
            if (mode == Mode.SIMULATE) {
                remaining -= preview.count.coerceAtMost(remaining)
                continue
            }
            val got = handler.extractItem(slot, preview.count.coerceAtMost(remaining), false)
            if (got.isEmpty) continue
            if (!key.matches(got)) {
                // Should never happen: put it back, and spill whatever the handler refuses.
                val back = ItemHandlerHelper.insertItemStacked(handler, got, false)
                spill(back)
                continue
            }
            val taken = got.count
            if (taken > remaining) {
                // Over-delivery: return the excess rather than report more than asked.
                val excess = got.copyWithCount(taken - remaining)
                spill(ItemHandlerHelper.insertItemStacked(handler, excess, false))
                remaining = 0
            } else {
                remaining -= taken
            }
        }
        return amount - remaining
    }

    override fun contents(): List<ItemView> {
        if (!isValid()) return emptyList()
        val views = ArrayList<ItemView>()
        for (slot in 0 until handler.slots) {
            val stack = handler.getStackInSlot(slot)
            if (stack.isEmpty) continue
            if (handler.extractItem(slot, 1, true).isEmpty) continue
            views += ItemView(McItemKey.of(stack), stack.count)
        }
        return mergeViews(views)
    }
}
