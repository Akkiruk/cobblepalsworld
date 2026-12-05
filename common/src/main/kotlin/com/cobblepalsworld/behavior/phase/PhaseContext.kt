package com.cobblepalsworld.behavior.phase

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblemon.mod.common.pokemon.Pokemon
import com.cobblepalsworld.behavior.TagBehavior
import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.navigation.NavigationBudget
import com.cobblepalsworld.tag.TagInstance
import com.mojang.authlib.GameProfile
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos

/** One worker tick's inputs, handed to the phase handler for the worker's current phase. */
class PhaseContext(
    val world: ServerWorld,
    val entity: PokemonEntity,
    val pokemon: Pokemon,
    val tag: TagInstance,
    val behavior: TagBehavior,
    val state: WorkerState,
    /** The Command Post. */
    val origin: BlockPos,
    val navigationBudget: NavigationBudget,
    /** Profile every world action runs as. */
    val owner: GameProfile
) {
    private var cachedWorkContext: WorkContext? = null

    /** The behavior-facing view of this tick. Creates the worker's cargo record on first use. */
    fun workContext(): WorkContext = cachedWorkContext ?: WorkContext(
        world = world,
        entity = entity,
        pokemonId = pokemon.uuid,
        owner = owner,
        post = origin,
        tag = tag,
        cargo = TagExecutionEngine.cargoFor(pokemon),
        state = state
    ).also { cachedWorkContext = it }
}
