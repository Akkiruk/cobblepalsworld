package com.cobblepalsworld.runtime

import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.crew.CrewRosterCache
import com.cobblepalsworld.inventory.InventoryManager
import com.cobblepalsworld.navigation.ClaimManager
import com.cobblepalsworld.navigation.NavigationBudget
import com.cobblepalsworld.navigation.WorkerNavigationManager
import com.cobblepalsworld.networking.packets.WorkerVisualSnapshot
import com.cobblepalsworld.assignment.TagAssignmentManager
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.persistence.PendingReturns
import com.cobblepalsworld.persistence.StackCodec
import com.cobblepalsworld.router.RouterBlockEntity
import net.minecraft.registry.RegistryKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.world.World
import java.util.concurrent.ConcurrentHashMap

private data class WorldPosKey(val dimension: RegistryKey<World>, val pos: BlockPos)
private data class PathBudgetState(var tick: Long = Long.MIN_VALUE, var remaining: Int = 0)
private data class VisualState(var tick: Long = Long.MIN_VALUE, var signature: Int = 0)
private data class NearbyPlayersState(val tick: Long, val players: List<ServerPlayerEntity>)

object ServerScaleRuntime {
    private const val MAINTENANCE_INTERVAL = 200L
    private const val STALE_ENTRY_TTL = 20L * 30L

    private val lastMaintenanceTick = ConcurrentHashMap<MinecraftServer, Long>()
    private val pathBudgets = ConcurrentHashMap<MinecraftServer, PathBudgetState>()
    private val visualStates = ConcurrentHashMap<WorldPosKey, VisualState>()
    private val nearbyPlayerCache = ConcurrentHashMap<WorldPosKey, NearbyPlayersState>()
    private val postRuntimes = HashMap<WorldPosKey, PostRuntime>()

    fun beforeWorksiteTick(world: ServerWorld) {
        CobblePalsSaveData.ensureLoaded(world)
        val server = world.server
        if (lastMaintenanceTick.put(server, world.time) == world.time) return
        if (world.time % MAINTENANCE_INTERVAL != 0L) return

        CobblePalsSaveData.markDirty(server)
        TagExecutionEngine.pruneStaleRuntime(world.time, STALE_ENTRY_TTL)
        ClaimManager.pruneStale(world.time, STALE_ENTRY_TTL)
        WorkerNavigationManager.pruneFailureCache(world.time)
        // Never delete carried items: cargo of a Pokemon with no assignment goes to PendingReturns,
        // which hands it to the owner on login; then the empty record is dropped.
        InventoryManager.pruneStale { pokemonId, inventory ->
            if (TagAssignmentManager.has(pokemonId)) return@pruneStale true
            if (!inventory.isEmpty) stashOrphanCargo(world, pokemonId, inventory)
            // Anything that could not be queued keeps its record (and stays in the save).
            !inventory.isEmpty
        }
        CrewRosterCache.prune(world.time, STALE_ENTRY_TTL)
        pruneTransientCaches(world.time)
    }

    /** Transient state for the post at [pos], created on first use and dropped once the post stops ticking. */
    fun postRuntime(world: ServerWorld, pos: BlockPos): PostRuntime =
        postRuntimes.getOrPut(WorldPosKey(world.registryKey, pos.toImmutable())) { PostRuntime(RouterBlockEntity.MODULE_SLOT_COUNT) }

    fun clearPostRuntimes() {
        postRuntimes.clear()
    }

    fun navigationBudget(world: ServerWorld, localStarts: Int): NavigationBudget {
        return NavigationBudget(localStarts) { consumeGlobalPathStart(world) }
    }

    fun shouldSendWorksiteVisuals(
        world: ServerWorld,
        worksitePos: BlockPos,
        visuals: List<WorkerVisualSnapshot>
    ): Boolean {
        val key = WorldPosKey(world.registryKey, worksitePos.toImmutable())
        val signature = visuals.fold(visuals.size) { acc, visual -> 31 * acc + visual.hashCode() }
        val interval = ConfigManager.config.general.visualUpdateIntervalTicks.toLong()
        val current = visualStates[key]
        if (current != null && current.signature == signature && world.time - current.tick < interval) {
            return false
        }
        visualStates[key] = VisualState(world.time, signature)
        return true
    }

    fun nearbyWorksitePlayers(world: ServerWorld, worksitePos: BlockPos): List<ServerPlayerEntity> {
        val key = WorldPosKey(world.registryKey, worksitePos.toImmutable())
        val cached = nearbyPlayerCache[key]
        if (cached != null && world.time - cached.tick < 10L) {
            return cached.players.filterNot { it.isRemoved }
        }

        val range = ConfigManager.config.general.nearbyPlayerRange.toDouble()
        val rangeSq = range * range
        val centerX = worksitePos.x + 0.5
        val centerY = worksitePos.y + 0.5
        val centerZ = worksitePos.z + 0.5
        val players = world.players.filter { player ->
            !player.isSpectator && player.squaredDistanceTo(centerX, centerY, centerZ) <= rangeSq
        }
        nearbyPlayerCache[key] = NearbyPlayersState(world.time, players)
        return players
    }

    fun clear(server: MinecraftServer) {
        lastMaintenanceTick.remove(server)
        pathBudgets.remove(server)
        visualStates.clear()
        nearbyPlayerCache.clear()
        postRuntimes.clear()
        CrewRosterCache.clear()
    }

    fun clearTransient() {
        pathBudgets.clear()
        visualStates.clear()
        nearbyPlayerCache.clear()
        postRuntimes.clear()
    }

    /**
     * Moves an orphan's cargo into PendingReturns. Each kind is encoded first and only taken out of
     * the bag once it has been queued, so a key that cannot be encoded stays in the bag (and in the
     * save) instead of being lost.
     */
    private fun stashOrphanCargo(world: ServerWorld, pokemonId: java.util.UUID, inventory: com.cobblepalsworld.inventory.PokemonInventory) {
        val registries = world.registryManager
        val encoded = net.minecraft.nbt.NbtList()
        val taken = ArrayList<com.cobblepalsworld.logistics.core.ItemView>()
        for (view in inventory.bag.contents()) {
            val key = view.key as? com.cobblepalsworld.logistics.mc.McItemKey ?: continue
            val parts = ArrayList<net.minecraft.nbt.NbtElement>()
            var left = view.amount
            val max = key.maxStackSize.coerceAtLeast(1)
            var ok = true
            while (left > 0 && ok) {
                val n = minOf(left, max)
                val nbt = StackCodec.encodeGuarded(key.toStack(n), registries)
                if (nbt.isEmpty()) ok = false else parts += nbt
                left -= n
            }
            if (!ok) continue
            parts.forEach(encoded::add)
            taken += view
        }
        if (taken.isEmpty()) return
        val owner = com.cobblepalsworld.crew.CommandPostCrewManager.memberFor(pokemonId)?.ownerUuid
        PendingReturns.stashEncoded(pokemonId, owner, encoded)
        for (view in taken) inventory.bag.extract(view.key, view.amount, com.cobblepalsworld.logistics.core.Mode.COMMIT)
        inventory.bag.flush()
        CobblePalsSaveData.markDirty(world)
    }

    private fun pruneTransientCaches(currentTime: Long) {
        visualStates.entries.removeIf { (_, state) -> currentTime - state.tick > STALE_ENTRY_TTL }
        nearbyPlayerCache.entries.removeIf { (_, state) -> currentTime - state.tick > STALE_ENTRY_TTL }
        postRuntimes.entries.removeIf { (_, runtime) -> currentTime - runtime.lastTick > STALE_ENTRY_TTL }
    }

    private fun consumeGlobalPathStart(world: ServerWorld): Boolean {
        val limit = ConfigManager.config.general.maxGlobalPathStartsPerTick
        if (limit < 0) return true
        val budget = pathBudgets.compute(world.server) { _, current ->
            val state = current ?: PathBudgetState()
            if (state.tick != world.time) {
                state.tick = world.time
                state.remaining = limit
            }
            state
        } ?: return false
        if (budget.remaining <= 0) return false
        budget.remaining -= 1
        return true
    }
}