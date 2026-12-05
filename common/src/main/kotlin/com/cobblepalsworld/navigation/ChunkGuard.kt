package com.cobblepalsworld.navigation

import com.cobblepalsworld.logistics.mc.Endpoints
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.world.World

/**
 * Loaded-chunk guard for worker code. A server-side getBlockState on an unloaded position loads or
 * generates the chunk synchronously; everything here asks first. Same rule as the logistics layer.
 */
object ChunkGuard {
    fun isLoaded(world: World, pos: BlockPos): Boolean {
        val serverWorld = world as? ServerWorld ?: return !world.isOutOfHeightLimit(pos)
        return Endpoints.isLoaded(serverWorld, pos)
    }
}
