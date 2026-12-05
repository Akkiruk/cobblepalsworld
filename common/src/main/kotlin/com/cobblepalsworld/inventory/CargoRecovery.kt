package com.cobblepalsworld.inventory

import com.cobblepalsworld.logistics.core.Transfers
import com.cobblepalsworld.logistics.mc.AccessIntent
import com.cobblepalsworld.logistics.mc.Endpoints
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d

/**
 * Where carried cargo goes when a worker stops carrying it for good (recall, faint, release, card
 * pulled, post broken). Order: the worker's Command Post, then storage at a fallback position, then
 * item entities at [dropAt]. Nothing is ever deleted.
 */
object CargoRecovery {
    /** Empties [inventory]. Returns how many items had to be dropped in the world. */
    fun returnOrDrop(
        world: ServerWorld,
        inventory: PokemonInventory,
        postPos: BlockPos?,
        fallbackPos: BlockPos? = null,
        dropAt: Vec3d
    ): Int {
        val bag = inventory.bag
        if (bag.isEmpty()) return 0
        val drop = Endpoints.worldDrop(world, dropAt)

        for (pos in listOfNotNull(postPos, fallbackPos?.takeIf { it != postPos })) {
            if (bag.isEmpty()) break
            val target = Endpoints.at(world, pos, AccessIntent.INSERT) ?: continue
            Transfers.move(bag, target, Int.MAX_VALUE, { true }, drop)
        }

        var dropped = 0
        for (view in bag.drain()) {
            drop.accept(view.key, view.amount)
            dropped += view.amount
        }
        bag.flush()
        inventory.markDirty()
        return dropped
    }
}
