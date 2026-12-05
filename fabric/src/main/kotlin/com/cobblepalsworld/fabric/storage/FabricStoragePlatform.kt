package com.cobblepalsworld.fabric.storage

import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.ItemView
import com.cobblepalsworld.logistics.core.Mode
import com.cobblepalsworld.logistics.core.mergeViews
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.McItemKey
import com.cobblepalsworld.logistics.mc.StoragePlatform
import net.fabricmc.fabric.api.transfer.v1.item.InventoryStorage
import net.fabricmc.fabric.api.transfer.v1.item.ItemStorage
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant
import net.fabricmc.fabric.api.transfer.v1.storage.Storage
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction
import net.minecraft.entity.Entity
import net.minecraft.inventory.Inventory
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction

/**
 * Fabric Transfer API adapter. ItemStorage.SIDED already covers vanilla inventories (furnace,
 * shulker and double-chest rules, comparator updates) and every mod that registers a Storage,
 * so the common vanilla fallback is rarely reached on Fabric.
 */
object FabricStoragePlatform : StoragePlatform {
    override fun find(world: ServerWorld, pos: BlockPos, side: Direction?): ItemEndpoint? {
        val immutable = pos.toImmutable()
        val state = world.getBlockState(immutable)
        val be = world.getBlockEntity(immutable)
        val storage = ItemStorage.SIDED.find(world, immutable, state, be, side) ?: return null
        val block = state.block
        return FabricStorageEndpoint(storage) {
            Endpoints.isLoaded(world, immutable) && if (be != null) {
                !be.isRemoved && world.getBlockEntity(immutable) === be
            } else {
                world.getBlockState(immutable).block === block
            }
        }
    }

    override fun find(entity: Entity, side: Direction?): ItemEndpoint? {
        if (entity !is Inventory) return null
        return FabricStorageEndpoint(InventoryStorage.of(entity, side)) { !entity.isRemoved && entity.isAlive }
    }

    /** One transaction per key: extract then insert, commit only if the counts match. No refund path. */
    override fun atomicMove(from: ItemEndpoint, to: ItemEndpoint, key: ItemKey, amount: Int): Int? {
        if (from !is FabricStorageEndpoint || to !is FabricStorageEndpoint) return null
        val variant = FabricStorageEndpoint.variantOf(key) ?: return null
        if (amount <= 0) return 0
        if (!from.isValid() || !to.isValid()) return 0

        val first = tryMoveExactly(from.storage, to.storage, variant, amount.toLong())
        if (first.moved) return first.amount.toInt()
        // The target took less than the source gave: retry once with exactly what it took.
        if (first.amount <= 0L) return 0
        val second = tryMoveExactly(from.storage, to.storage, variant, first.amount)
        return if (second.moved) second.amount.toInt() else 0
    }

    private class Attempt(val moved: Boolean, val amount: Long)

    private fun tryMoveExactly(from: Storage<ItemVariant>, to: Storage<ItemVariant>, variant: ItemVariant, amount: Long): Attempt {
        Transaction.openNested(Transaction.getCurrentUnsafe()).use { tx ->
            val extracted = from.extract(variant, amount, tx)
            if (extracted <= 0L) return Attempt(false, 0L)
            val inserted = to.insert(variant, extracted, tx)
            if (inserted == extracted) {
                tx.commit()
                return Attempt(true, inserted)
            }
            return Attempt(false, inserted)
            // Closing without commit aborts: both sides roll back.
        }
    }
}

/** A Fabric Storage of ItemVariant as an ItemEndpoint. SIMULATE runs in a transaction that is aborted. */
class FabricStorageEndpoint(
    val storage: Storage<ItemVariant>,
    private val validity: () -> Boolean
) : ItemEndpoint {
    override fun isValid(): Boolean = validity()

    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0 || !isValid() || !storage.supportsInsertion()) return 0
        val variant = variantOf(key) ?: return 0
        Transaction.openNested(Transaction.getCurrentUnsafe()).use { tx ->
            val inserted = storage.insert(variant, amount.toLong(), tx)
            if (mode == Mode.COMMIT) tx.commit()
            return inserted.coerceIn(0L, amount.toLong()).toInt()
        }
    }

    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0 || !isValid() || !storage.supportsExtraction()) return 0
        val variant = variantOf(key) ?: return 0
        Transaction.openNested(Transaction.getCurrentUnsafe()).use { tx ->
            val extracted = storage.extract(variant, amount.toLong(), tx)
            if (mode == Mode.COMMIT) tx.commit()
            return extracted.coerceIn(0L, amount.toLong()).toInt()
        }
    }

    override fun contents(): List<ItemView> {
        if (!isValid() || !storage.supportsExtraction()) return emptyList()
        val views = ArrayList<ItemView>()
        for (view in storage) {
            if (view.isResourceBlank || view.amount <= 0L) continue
            val stack = view.resource.toStack(1)
            if (stack.isEmpty) continue
            views += ItemView(McItemKey.of(stack), view.amount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
        return mergeViews(views)
    }

    companion object {
        fun variantOf(key: ItemKey): ItemVariant? {
            if (key !is McItemKey) return null
            return ItemVariant.of(key.toStack(1))
        }
    }
}
