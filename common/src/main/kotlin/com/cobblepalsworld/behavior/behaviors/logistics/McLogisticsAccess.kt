package com.cobblepalsworld.behavior.behaviors.logistics

import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.OverflowSink
import com.cobblepalsworld.logistics.core.Pos
import com.cobblepalsworld.logistics.mc.AccessIntent
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.McItemKey
import com.cobblepalsworld.logistics.mc.toBlockPos
import net.minecraft.entity.ItemEntity
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d

/**
 * [LogisticsAccess] over a live world. Built per plan/act call and dropped afterward, so no endpoint
 * outlives the tick it was looked up in. [approachFrom] is the worker's block, used by the insert
 * face policy (furnace fuel from the side).
 */
class McLogisticsAccess(
    private val world: ServerWorld,
    private val approachFrom: BlockPos?,
    workerPos: Vec3d
) : LogisticsAccess {
    override fun source(pos: Pos): ItemEndpoint? = Endpoints.at(world, pos.toBlockPos(), AccessIntent.EXTRACT, approachFrom)

    override fun destination(pos: Pos): ItemEndpoint? = Endpoints.at(world, pos.toBlockPos(), AccessIntent.INSERT, approachFrom)

    override fun dropPoint(pos: Pos): ItemEndpoint? {
        val block = pos.toBlockPos()
        if (!Endpoints.isLoaded(world, block)) return null
        return WorldDropPoint(world, block, DROP_POINT_ENTITY_CAP)
    }

    override val overflow: OverflowSink = Endpoints.worldDrop(world, workerPos)

    companion object {
        /** Item entities allowed to sit on one drop point before a Dropper waits. */
        const val DROP_POINT_ENTITY_CAP = 16
    }
}

/**
 * Drops items as entities on top of the block at [pos] (into a hopper's intake when the block is a
 * hopper), with no velocity. Counts item entities within the block and the space above it.
 */
class WorldDropPoint(
    private val world: ServerWorld,
    private val pos: BlockPos,
    cap: Int
) : CappedDropPoint(cap) {
    private val area = Box(pos).stretch(0.0, 1.0, 0.0)

    private val spawnAt: Vec3d by lazy {
        val shape = world.getBlockState(pos).getCollisionShape(world, pos)
        val top = if (shape.isEmpty) 0.25 else shape.getMax(net.minecraft.util.math.Direction.Axis.Y).coerceAtMost(1.0) + 0.05
        Vec3d(pos.x + 0.5, pos.y + top, pos.z + 0.5)
    }

    override fun isValid(): Boolean = Endpoints.isLoaded(world, pos)

    override fun canDrop(key: ItemKey): Boolean = key is McItemKey

    override fun countEntities(): Int = world.getEntitiesByClass(ItemEntity::class.java, area) { it.isAlive }.size

    override fun spawn(key: ItemKey, amount: Int) {
        val stack = (key as McItemKey).toStack(amount)
        val entity = ItemEntity(world, spawnAt.x, spawnAt.y, spawnAt.z, stack, 0.0, 0.0, 0.0)
        entity.setToDefaultPickupDelay()
        world.spawnEntity(entity)
    }
}
