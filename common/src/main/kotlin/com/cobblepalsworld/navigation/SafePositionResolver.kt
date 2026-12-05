package com.cobblepalsworld.navigation

import net.minecraft.util.math.BlockPos
import net.minecraft.world.World
import kotlin.math.abs

/**
 * Finds a standable block near a target. Never reads an unloaded chunk (positions there are simply
 * not safe), and the choice depends only on the target and [origin], never on where the worker
 * stands right now, so a travel target cannot flip while the worker walks.
 */
object SafePositionResolver {
    /** Down to three below the target, so the top of a full-grown sugar cane or a high cocoa pod is worked from the ground. */
    private val STAND_OFFSETS: List<BlockPos> = buildOffsets(2, -3..2).filterNot { it.x == 0 && it.z == 0 }
    private val ESCAPE_OFFSETS: List<BlockPos> = buildOffsets(2, -1..2)

    /** [origin] is only a tiebreak and should be a fixed point (the post), not the worker's position. */
    fun standNear(world: World, target: BlockPos, origin: BlockPos? = null): BlockPos? {
        if (!ChunkGuard.isLoaded(world, target)) return null
        if (isSafeStandPosition(world, target)) return target.toImmutable()

        var best: BlockPos? = null
        for (offset in STAND_OFFSETS) {
            val candidate = target.add(offset.x, offset.y, offset.z)
            if (best != null && compareStand(candidate, best, target, origin) >= 0) continue
            if (isSafeStandPosition(world, candidate)) best = candidate
        }
        return best?.toImmutable()
    }

    fun escapeNear(world: World, current: BlockPos, destination: BlockPos): BlockPos? {
        var best: BlockPos? = null
        for (offset in ESCAPE_OFFSETS) {
            val candidate = current.add(offset.x, offset.y, offset.z)
            if (best != null && compareStand(candidate, best, destination, current) >= 0) continue
            if (isSafeStandPosition(world, candidate)) best = candidate
        }
        return best?.toImmutable()
    }

    fun isSafeStandPosition(world: World, pos: BlockPos): Boolean {
        val floorPos = pos.down()
        val headPos = pos.up()
        if (!ChunkGuard.isLoaded(world, pos)) return false

        val feet = world.getBlockState(pos).getCollisionShape(world, pos)
        if (!feet.isEmpty) return false

        val head = world.getBlockState(headPos).getCollisionShape(world, headPos)
        if (!head.isEmpty) return false

        val floor = world.getBlockState(floorPos).getCollisionShape(world, floorPos)
        return !floor.isEmpty
    }

    /** Closest horizontally to [target], then vertically, then to [origin], then by coordinates (total order). */
    private fun compareStand(a: BlockPos, b: BlockPos, target: BlockPos, origin: BlockPos?): Int {
        horizontalDistanceSquared(a, target).compareTo(horizontalDistanceSquared(b, target)).let { if (it != 0) return it }
        abs(a.y - target.y).compareTo(abs(b.y - target.y)).let { if (it != 0) return it }
        if (origin != null) {
            a.getSquaredDistance(origin).compareTo(b.getSquaredDistance(origin)).let { if (it != 0) return it }
        }
        a.x.compareTo(b.x).let { if (it != 0) return it }
        a.z.compareTo(b.z).let { if (it != 0) return it }
        return a.y.compareTo(b.y)
    }

    private fun horizontalDistanceSquared(pos: BlockPos, target: BlockPos): Int {
        val dx = pos.x - target.x
        val dz = pos.z - target.z
        return dx * dx + dz * dz
    }

    private fun buildOffsets(radius: Int, heights: IntRange): List<BlockPos> {
        val offsets = mutableListOf<BlockPos>()
        for (y in heights) {
            for (x in -radius..radius) {
                for (z in -radius..radius) {
                    if (x == 0 && y == 0 && z == 0) continue
                    if (abs(x) + abs(z) > radius + 1) continue
                    offsets += BlockPos(x, y, z)
                }
            }
        }
        return offsets
    }
}
