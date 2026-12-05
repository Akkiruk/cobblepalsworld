package com.cobblepalsworld.logistics.mc

import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.SlottedEndpoint
import net.minecraft.block.ChestBlock
import net.minecraft.block.InventoryProvider
import net.minecraft.block.entity.BlockEntity
import net.minecraft.block.entity.ChestBlockEntity
import net.minecraft.block.enums.ChestType
import net.minecraft.inventory.Inventory
import net.minecraft.inventory.SidedInventory
import net.minecraft.item.ItemStack
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction

/**
 * A vanilla [Inventory] seen from one side.
 *
 * - Slots come from SidedInventory.getAvailableSlots(side) when sided and a side is given.
 * - Insert needs inv.isValid(slot, stack) and, when sided, canInsert(slot, stack, side).
 * - Extract needs canExtract(slot, stack, side) when sided.
 * - Per-slot limit is inv.getMaxCount(stack) = min(maxCountPerStack, stack.maxCount).
 * - Every write goes through setStack with a fresh stack; stacks are never mutated in place.
 * - flush() calls markDirty() once if anything was written.
 */
open class InventoryEndpoint(
    private val inv: Inventory,
    private val side: Direction?,
    private val validity: () -> Boolean = { true }
) : SlottedEndpoint() {
    private val sided: SidedInventory? = if (side != null) inv as? SidedInventory else null

    override fun isValid(): Boolean = validity()

    override fun slots(): IntArray {
        val sided = sided
        if (sided != null && side != null) return sided.getAvailableSlots(side)
        return IntArray(inv.size()) { it }
    }

    override fun isEmpty(slot: Int): Boolean = inv.getStack(slot).isEmpty

    override fun matches(slot: Int, key: ItemKey): Boolean =
        key is McItemKey && key.matches(inv.getStack(slot))

    override fun keyAt(slot: Int): ItemKey = McItemKey.of(inv.getStack(slot))

    override fun countAt(slot: Int): Int = inv.getStack(slot).count

    override fun canInsert(slot: Int, key: ItemKey): Boolean {
        if (key !is McItemKey) return false
        val probe = key.toStack(1)
        if (!inv.isValid(slot, probe)) return false
        val sided = sided
        return sided == null || sided.canInsert(slot, probe, side)
    }

    override fun canExtract(slot: Int, key: ItemKey): Boolean {
        val sided = sided ?: return true
        val stack = inv.getStack(slot)
        return sided.canExtract(slot, stack, side!!)
    }

    override fun slotLimit(slot: Int, key: ItemKey): Int {
        if (key !is McItemKey) return 0
        return inv.getMaxCount(key.toStack(1))
    }

    override fun write(slot: Int, key: ItemKey, count: Int) {
        if (count <= 0) {
            inv.setStack(slot, ItemStack.EMPTY)
            return
        }
        val existing = inv.getStack(slot)
        val next = if (!existing.isEmpty && key is McItemKey && key.matches(existing)) {
            existing.copyWithCount(count)
        } else {
            (key as McItemKey).toStack(count)
        }
        inv.setStack(slot, next)
    }

    override fun onFlush() {
        inv.markDirty()
    }
}

/** Fallback for vanilla Inventory block entities and InventoryProvider blocks the loader lookup did not cover. */
class VanillaInventoryEndpoint private constructor(
    inv: Inventory,
    side: Direction?,
    validity: () -> Boolean
) : InventoryEndpoint(inv, side, validity) {
    companion object {
        /**
         * Builds the endpoint for the inventory block entity at [pos], or null if there is none.
         * Double chests resolve to the combined inventory with ignoreBlocked = true, matching hoppers.
         * The caller has already done the loaded check.
         */
        fun at(world: ServerWorld, pos: BlockPos, side: Direction?, blockEntity: BlockEntity? = world.getBlockEntity(pos)): VanillaInventoryEndpoint? {
            val immutable = pos.toImmutable()
            val be = blockEntity
            if (be !is Inventory) {
                // blocks that hand out their own inventory, like Cobblemon's fossil machine
                val state = world.getBlockState(immutable)
                val provider = state.block as? InventoryProvider ?: return null
                val inv = provider.getInventory(state, world, immutable) ?: return null
                return VanillaInventoryEndpoint(inv, side) {
                    Endpoints.isLoaded(world, immutable) && world.getBlockState(immutable).isOf(state.block)
                }
            }

            if (be is ChestBlockEntity) {
                val state = world.getBlockState(immutable)
                val block = state.block
                if (block is ChestBlock) {
                    val combined = ChestBlock.getInventory(block, state, world, immutable, true) ?: be
                    val otherPos = if (state.contains(ChestBlock.CHEST_TYPE) && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE) {
                        immutable.offset(ChestBlock.getFacing(state))
                    } else {
                        null
                    }
                    val other = otherPos?.let { if (Endpoints.isLoaded(world, it)) world.getBlockEntity(it) else null }
                    return VanillaInventoryEndpoint(combined, side) {
                        blockEntityStillThere(world, immutable, be) &&
                            (otherPos == null || other == null || blockEntityStillThere(world, otherPos, other))
                    }
                }
            }
            return VanillaInventoryEndpoint(be, side) { blockEntityStillThere(world, immutable, be) }
        }

        internal fun blockEntityStillThere(world: ServerWorld, pos: BlockPos, be: BlockEntity): Boolean =
            Endpoints.isLoaded(world, pos) && !be.isRemoved && world.getBlockEntity(pos) === be
    }
}
