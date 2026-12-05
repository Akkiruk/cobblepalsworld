package com.cobblepalsworld.runtime

import com.cobblemon.mod.common.pokemon.Pokemon
import com.cobblepalsworld.assignment.CardIdentity
import com.cobblepalsworld.augment.AugmentSet
import com.cobblepalsworld.tag.TagInstance
import com.mojang.authlib.GameProfile
import net.minecraft.item.ItemStack
import java.util.UUID

/**
 * Transient per-Command-Post state between dispatches: parsed cards, the staffed workers, the idle
 * crew, and the post's redstone edge counter. Rebuilt freely; never saved.
 */
class PostRuntime(slotCount: Int) {
    /** Parsed role card per slot, reused until the slot's stack or its data component changes. */
    val cards = arrayOfNulls<CachedCard>(slotCount)
    var workers: List<ActiveWorker> = emptyList()
    var idleCrew: List<IdleCrewMember> = emptyList()
    var playersNear: Boolean = true
    var lastTick: Long = 0L

    var powered: Boolean = false
    var poweredSampled: Boolean = false
    /** Count of rising redstone edges seen at the post, sampled every game tick. */
    var risingEdges: Long = 0L

    fun samplePower(nowPowered: Boolean) {
        if (poweredSampled && nowPowered && !powered) risingEdges++
        powered = nowPowered
        poweredSampled = true
    }
}

/**
 * [stack] and [data] are compared by reference: data components are immutable, so any edit to the
 * card replaces the component object and misses the cache.
 */
class CachedCard(
    val stack: ItemStack,
    val data: Any?,
    val augments: AugmentSet,
    val tag: TagInstance,
    val identity: CardIdentity
)

class ActiveWorker(
    val slot: Int,
    val pokemonId: UUID,
    val pokemon: Pokemon,
    val tag: TagInstance,
    val owner: GameProfile
)

class IdleCrewMember(val pokemonId: UUID, val pokemon: Pokemon)
