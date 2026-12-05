package com.cobblepalsworld.crew

import com.cobblemon.mod.common.Cobblemon
import com.cobblemon.mod.common.pokemon.Pokemon
import com.cobblepalsworld.CobblePalsWorld
import com.mojang.authlib.GameProfile
import net.minecraft.server.MinecraftServer
import net.minecraft.server.world.ServerWorld
import java.lang.ref.WeakReference
import java.util.UUID

/**
 * Resolves crew members to their live Pokemon without scanning storage on the hot path.
 *
 * A resolved Pokemon is kept (weakly) and re-validated in O(1): same UUID, still owned by the same
 * player. Only a miss scans the owner's party and PC, and misses back off for [LOOKUP_BACKOFF_TICKS].
 * A member that is definitively gone (scanned, not found) [MISSES_BEFORE_GONE] times in a row is
 * reported as [Lookup.Gone] so the post can prune it (traded, released).
 */
object CrewRosterCache {
    const val LOOKUP_BACKOFF_TICKS = 200L
    const val MISSES_BEFORE_GONE = 3
    private const val FALLBACK_NAME = "CobblePals"

    sealed interface Lookup {
        data class Found(val pokemon: Pokemon) : Lookup
        /** Not available right now (backing off, owner unknown, storage error). Try again later. */
        data object Pending : Lookup
        /** Scanned and missing several times: no longer in the owner's party or PC. */
        data object Gone : Lookup
    }

    private class Entry {
        var ref: WeakReference<Pokemon>? = null
        var nextLookupTick: Long = Long.MIN_VALUE
        var misses: Int = 0
        var lastUsedTick: Long = 0L
    }

    private val entries = HashMap<UUID, Entry>()
    private val profiles = HashMap<UUID, GameProfile>()

    fun ownerOf(member: CommandPostCrewMember, fallbackOwnerUuid: UUID?): UUID? {
        val stored = member.ownerUuid
        return if (stored.mostSignificantBits == 0L && stored.leastSignificantBits == 0L) fallbackOwnerUuid else stored
    }

    /** Dispatch-path lookup: cheap when cached, throttled storage scan when not. */
    fun resolve(world: ServerWorld, member: CommandPostCrewMember, fallbackOwnerUuid: UUID?, now: Long): Lookup {
        val owner = ownerOf(member, fallbackOwnerUuid) ?: return Lookup.Pending
        val entry = entries.getOrPut(member.pokemonId) { Entry() }
        entry.lastUsedTick = now
        cached(entry, member.pokemonId, owner)?.let { return Lookup.Found(it) }
        if (now < entry.nextLookupTick) return if (entry.misses >= MISSES_BEFORE_GONE) Lookup.Gone else Lookup.Pending

        return when (val scanned = scan(world, owner, member.pokemonId)) {
            is ScanResult.Hit -> {
                entry.ref = WeakReference(scanned.pokemon)
                entry.misses = 0
                Lookup.Found(scanned.pokemon)
            }
            ScanResult.Miss -> {
                entry.misses++
                entry.nextLookupTick = now + LOOKUP_BACKOFF_TICKS
                if (entry.misses >= MISSES_BEFORE_GONE) Lookup.Gone else Lookup.Pending
            }
            ScanResult.Error -> {
                entry.nextLookupTick = now + LOOKUP_BACKOFF_TICKS
                Lookup.Pending
            }
        }
    }

    /** Unthrottled lookup for screens and commands; still answers from the cache when it can. */
    fun resolveNow(world: ServerWorld, member: CommandPostCrewMember, fallbackOwnerUuid: UUID?): Pokemon? {
        val owner = ownerOf(member, fallbackOwnerUuid) ?: return null
        val entry = entries.getOrPut(member.pokemonId) { Entry() }
        cached(entry, member.pokemonId, owner)?.let { return it }
        val scanned = scan(world, owner, member.pokemonId) as? ScanResult.Hit ?: return null
        entry.ref = WeakReference(scanned.pokemon)
        entry.misses = 0
        return scanned.pokemon
    }

    /** The profile world actions run as. Online player first, then the server's user cache. */
    fun ownerProfile(server: MinecraftServer, ownerUuid: UUID?): GameProfile {
        if (ownerUuid == null) return com.cobblepalsworld.platform.WorldActions.DEFAULT_PROFILE
        profiles[ownerUuid]?.let { return it }
        val known = server.playerManager.getPlayer(ownerUuid)?.gameProfile
            ?: server.userCache?.getByUuid(ownerUuid)?.orElse(null)
        if (known != null) {
            profiles[ownerUuid] = known
            return known
        }
        return GameProfile(ownerUuid, FALLBACK_NAME)
    }

    fun forget(pokemonId: UUID) {
        entries.remove(pokemonId)
    }

    fun prune(now: Long, staleAfterTicks: Long) {
        entries.entries.removeIf { (_, entry) -> now - entry.lastUsedTick > staleAfterTicks && entry.ref?.get() == null }
    }

    fun clear() {
        entries.clear()
        profiles.clear()
    }

    private fun cached(entry: Entry, pokemonId: UUID, owner: UUID): Pokemon? {
        val pokemon = entry.ref?.get() ?: return null
        if (pokemon.uuid == pokemonId && pokemon.getOwnerUUID() == owner) return pokemon
        entry.ref = null
        return null
    }

    private sealed interface ScanResult {
        data class Hit(val pokemon: Pokemon) : ScanResult
        data object Miss : ScanResult
        data object Error : ScanResult
    }

    private fun scan(world: ServerWorld, owner: UUID, pokemonId: UUID): ScanResult = try {
        val storage = Cobblemon.storage
        val found = storage.getParty(owner, world.registryManager).firstOrNull { it.uuid == pokemonId }
            ?: storage.getPC(owner, world.registryManager).firstOrNull { it.uuid == pokemonId }
        if (found != null) ScanResult.Hit(found) else ScanResult.Miss
    } catch (e: Exception) {
        CobblePalsWorld.LOGGER.debug("Crew lookup for {} failed", pokemonId, e)
        ScanResult.Error
    }
}
