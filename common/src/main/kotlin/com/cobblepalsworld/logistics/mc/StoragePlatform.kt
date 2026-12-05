package com.cobblepalsworld.logistics.mc

import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.ItemKey
import net.minecraft.entity.Entity
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction

/** Which face a worker uses. Default behaves like a hopper would. */
enum class AccessIntent { INSERT, EXTRACT }

/**
 * Loader hook, set from each entrypoint. Fabric answers through the Transfer API
 * (Storage of ItemVariant), NeoForge through the IItemHandler capability. Whatever a loader
 * returns here wins over the vanilla Inventory fallback, so modded storage works.
 *
 * find() is only called after Endpoints has done the loaded check.
 */
interface StoragePlatform {
    fun find(world: ServerWorld, pos: BlockPos, side: Direction?): ItemEndpoint?

    fun find(entity: Entity, side: Direction?): ItemEndpoint?

    /** Optional single-transaction move when both ends are native to this loader. Null = not supported. */
    fun atomicMove(from: ItemEndpoint, to: ItemEndpoint, key: ItemKey, amount: Int): Int? = null

    /** No loader storage: only the vanilla fallback. Used before an entrypoint installs one, and in tests. */
    object None : StoragePlatform {
        override fun find(world: ServerWorld, pos: BlockPos, side: Direction?): ItemEndpoint? = null
        override fun find(entity: Entity, side: Direction?): ItemEndpoint? = null
    }
}
