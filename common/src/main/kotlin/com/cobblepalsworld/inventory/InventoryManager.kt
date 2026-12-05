package com.cobblepalsworld.inventory

import com.cobblemon.mod.common.pokemon.Pokemon
import com.cobblepalsworld.logistics.core.CargoBag
import com.cobblepalsworld.session.WorkerSessionManager
import java.util.UUID

/**
 * The cargo store. Each worker's carried items live in one [PokemonInventory], whose [CargoBag]
 * is what Endpoints.cargo(pokemonId) hands to transfers.
 */
object InventoryManager {
    /** The worker's cargo bag, or null when it carries nothing and has no record yet. */
    fun cargo(pokemonId: UUID): CargoBag? = get(pokemonId)?.bag

    /** The worker's cargo bag, created (sized from its stats) if missing. */
    fun cargoOrCreate(pokemon: Pokemon): CargoBag = getOrCreate(pokemon).bag

    fun getOrCreate(pokemon: Pokemon): PokemonInventory {
        return WorkerSessionManager.getOrCreateInventory(pokemon)
    }

    fun get(pokemonId: UUID): PokemonInventory? = WorkerSessionManager.getInventory(pokemonId)

    fun remove(pokemonId: UUID): PokemonInventory? = WorkerSessionManager.removeInventory(pokemonId)

    fun put(pokemonId: UUID, inventory: PokemonInventory) {
        WorkerSessionManager.putInventory(pokemonId, inventory)
    }

    fun count(): Int = WorkerSessionManager.countInventories()

    fun forEach(action: (UUID, PokemonInventory) -> Unit) = WorkerSessionManager.forEachInventory(action)

    fun pruneStale(shouldKeep: (UUID, PokemonInventory) -> Boolean) {
        WorkerSessionManager.pruneInventories(shouldKeep)
    }

    fun clear() = WorkerSessionManager.clearInventories()
}
