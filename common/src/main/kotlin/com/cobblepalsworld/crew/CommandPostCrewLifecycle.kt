package com.cobblepalsworld.crew

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblemon.mod.common.pokemon.Pokemon
import com.cobblepalsworld.CobblePalsWorld
import com.cobblepalsworld.assignment.TagAssignmentManager
import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.navigation.ChunkGuard
import com.cobblepalsworld.navigation.SafePositionResolver
import com.cobblepalsworld.router.RouterBlockEntity
import net.minecraft.registry.RegistryKey
import net.minecraft.registry.RegistryKeys
import net.minecraft.server.MinecraftServer
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.Identifier
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import java.util.UUID

object CommandPostCrewLifecycle {
    private const val HOME_DISTANCE_BLOCKS = 96.0
    // Cargo lifecycle: recall (recallAll at server stop) and chunk unload keep cargo in the save; the
    // entity is simply re-sent at the post. Death and release return it through TagExecutionEngine.cleanup.
    private const val HOME_DISTANCE_SQUARED = HOME_DISTANCE_BLOCKS * HOME_DISTANCE_BLOCKS

    /** Cached lookup (see [CrewRosterCache]); scans the owner's storage only on a cache miss. */
    fun resolvePokemon(world: ServerWorld, member: CommandPostCrewMember, fallbackOwnerUuid: UUID? = null): Pokemon? =
        CrewRosterCache.resolveNow(world, member, fallbackOwnerUuid)

    fun ensureEntity(world: ServerWorld, anchor: BlockPos, pokemon: Pokemon): PokemonEntity? {
        val current = pokemon.entity
        if (current != null && current.world === world && current.blockPos.getSquaredDistance(anchor) <= HOME_DISTANCE_SQUARED) {
            return current
        }

        if (current != null && current.world === world) {
            return teleportToAnchor(world, anchor, current)
        }

        if (current != null) {
            pokemon.tryRecallWithAnimation()
        }

        val spawnPos = SafePositionResolver.standNear(world, anchor.up(), anchor) ?: anchor.up()
        val spawnVec = Vec3d(spawnPos.x + 0.5, spawnPos.y.toDouble(), spawnPos.z + 0.5)
        return try {
            pokemon.sendOut(world, spawnVec, null) { }
        } catch (e: Exception) {
            CobblePalsWorld.LOGGER.warn("Failed to send out native Command Post crew member ${pokemon.uuid}", e)
            null
        }
    }

    fun recall(world: ServerWorld, member: CommandPostCrewMember, fallbackOwnerUuid: UUID? = null) {
        val pokemon = resolvePokemon(world, member, fallbackOwnerUuid) ?: return
        if (pokemon.entity != null) {
            pokemon.tryRecallWithAnimation()
        }
    }

    fun recallAll(server: MinecraftServer) {
        CommandPostCrewManager.forEachPost { binding, members ->
            val world = server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(binding.dimensionId))) ?: return@forEachPost
            val fallbackOwnerUuid = loadedRouter(world, binding.pos)?.ownerUuid()
            members.forEach { member ->
                recall(world, member, fallbackOwnerUuid)
            }
        }
    }

    /**
     * A worker died or fainted out of battle: its cargo goes back to its post now (overflow drops
     * where it fell), its assignment ends, and the post re-dispatches on its next tick.
     */
    fun handleWorkerDeath(entity: PokemonEntity) {
        val pokemonId = entity.pokemon.uuid
        val world = entity.world as? ServerWorld
        if (world == null) {
            TagExecutionEngine.cleanupRuntimeOnly(pokemonId)
            return
        }
        val binding = CommandPostCrewManager.bindingFor(pokemonId)
            ?.takeIf { it.dimensionId == world.registryKey.value.toString() }
        val fallback = binding?.pos ?: entity.blockPos
        TagExecutionEngine.cleanup(pokemonId, world, fallback, entity.pos)
        if (binding != null) {
            TagAssignmentManager.removeIfControlledBy(pokemonId, binding.dimensionId, binding.pos)
        }
        clearRouterAssignment(world, pokemonId)
    }

    /**
     * Drops a crew member whose Pokemon no longer exists for its owner (traded, released). Cargo goes
     * back to the post; the crew entry, assignment and profile are removed. Returns true if removed.
     */
    fun pruneVanishedMember(world: ServerWorld, anchor: BlockPos, member: CommandPostCrewMember): Boolean {
        val dimensionId = world.registryKey.value.toString()
        TagExecutionEngine.cleanup(member.pokemonId, world, anchor)
        TagAssignmentManager.removeIfControlledBy(member.pokemonId, dimensionId, anchor)
        TagAssignmentManager.resetProfile(member.pokemonId)
        CrewRosterCache.forget(member.pokemonId)
        val removed = CommandPostCrewManager.remove(member.pokemonId, dimensionId, anchor) != null
        if (removed) {
            CobblePalsWorld.LOGGER.info("Removed crew member {} from the Command Post at {}: no longer in its owner's party or PC",
                member.pokemonId, anchor.toShortString())
        }
        return removed
    }

    fun clearRuntimeState(server: MinecraftServer) {
        CommandPostCrewManager.forEachPost { binding, _ ->
            val world = server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(binding.dimensionId))) ?: return@forEachPost
            val router = loadedRouter(world, binding.pos) ?: return@forEachPost
            router.clearAssignedWorkers()
            router.cooldownTicks = 0
            router.updatePowered(false)
            router.markDirty()
        }
    }

    fun releaseFromCommandPost(world: ServerWorld, anchor: BlockPos, member: CommandPostCrewMember, fallbackOwnerUuid: UUID? = null) {
        recall(world, member, fallbackOwnerUuid)
    }

    fun releaseMembersFromCommandPost(
        world: ServerWorld,
        anchor: BlockPos,
        members: Iterable<CommandPostCrewMember>,
        fallbackOwnerUuid: UUID? = null
    ) {
        members.forEach { member ->
            releaseFromCommandPost(world, anchor, member, fallbackOwnerUuid)
        }
    }

    fun returnHome(world: ServerWorld, anchor: BlockPos, member: CommandPostCrewMember, fallbackOwnerUuid: UUID? = null): PokemonEntity? {
        val pokemon = resolvePokemon(world, member, fallbackOwnerUuid) ?: return null
        val spawnPos = SafePositionResolver.standNear(world, anchor.up(), anchor) ?: anchor.up()
        val spawnVec = Vec3d(spawnPos.x + 0.5, spawnPos.y.toDouble(), spawnPos.z + 0.5)
        val current = pokemon.entity
        if (current != null && current.world === world) {
            current.teleport(spawnVec.x, spawnVec.y, spawnVec.z, false)
            current.navigation.stop()
            return current
        }
        return ensureEntity(world, anchor, pokemon)
    }

    private fun loadedRouter(world: ServerWorld, pos: BlockPos): RouterBlockEntity? =
        if (ChunkGuard.isLoaded(world, pos)) world.getBlockEntity(pos) as? RouterBlockEntity else null

    private fun teleportToAnchor(world: ServerWorld, anchor: BlockPos, entity: PokemonEntity): PokemonEntity {
        val spawnPos = SafePositionResolver.standNear(world, anchor.up(), anchor) ?: anchor.up()
        entity.teleport(spawnPos.x + 0.5, spawnPos.y.toDouble(), spawnPos.z + 0.5, false)
        entity.navigation.stop()
        entity.setVelocity(0.0, 0.0, 0.0)
        return entity
    }

    private fun clearRouterAssignment(world: ServerWorld, pokemonId: UUID) {
        val binding = CommandPostCrewManager.bindingFor(pokemonId) ?: return
        if (binding.dimensionId != world.registryKey.value.toString()) return

        val router = loadedRouter(world, binding.pos) ?: return
        router.removeAssignedWorker(pokemonId)
        router.cooldownTicks = 0
        router.markDirty()
    }
}