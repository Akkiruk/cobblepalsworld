package com.cobblepalsworld.behavior

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.tag.BoundArea
import com.cobblepalsworld.tag.TagInstance
import com.mojang.authlib.GameProfile
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import java.util.UUID

/**
 * Everything a behavior may use for one plan/act call. Built by the engine per call; do not keep it.
 *
 * [cargo] is the worker's carried items (Endpoints.cargo(pokemonId)). [owner] is the profile every
 * world action runs as (WorldActions.platform.actorFor(world, owner)).
 */
class WorkContext(
    val world: ServerWorld,
    val entity: PokemonEntity,
    val pokemonId: UUID,
    val owner: GameProfile,
    val post: BlockPos,
    val tag: TagInstance,
    val cargo: ItemEndpoint,
    val state: WorkerState
) {
    private val range: Int get() = TagExecutionEngine.effectiveRange(tag, state)

    /** True if the engine will walk the worker to [pos] (same box as the leash check). */
    fun inWorkRange(pos: BlockPos): Boolean = com.cobblepalsworld.behavior.phase.PhaseSupport.isWithinWorkRange(post, pos, range)

    /** [area] cut down to the part the worker may reach, or null when none of it is in range. */
    fun clipToWorkRange(area: BoundArea): BoundArea? {
        val box = com.cobblepalsworld.behavior.phase.PhaseSupport.workBox(post, range)
        val min = BlockPos(maxOf(area.min.x, box.min.x), maxOf(area.min.y, box.min.y), maxOf(area.min.z, box.min.z))
        val max = BlockPos(minOf(area.max.x, box.max.x), minOf(area.max.y, box.max.y), minOf(area.max.z, box.max.z))
        if (min.x > max.x || min.y > max.y || min.z > max.z) return null
        return BoundArea(min, max)
    }
}
