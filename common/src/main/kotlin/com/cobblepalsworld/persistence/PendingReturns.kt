package com.cobblepalsworld.persistence

import com.cobblemon.mod.common.Cobblemon
import com.cobblepalsworld.augment.AugmentRegistry
import com.cobblepalsworld.augment.AugmentSerializer
import com.cobblepalsworld.tag.BoundArea
import com.cobblepalsworld.tag.TagItem
import com.cobblepalsworld.tag.TagRegistry
import com.cobblepalsworld.tag.TagSettings
import com.cobblepalsworld.tag.TagSettingsSerializer
import com.cobblepalsworld.tag.TagSpec
import com.cobblepalsworld.tag.TagType
import com.cobblepalsworld.tag.filter.FilterSerializer
import net.minecraft.item.ItemStack
import net.minecraft.nbt.NbtCompound
import net.minecraft.nbt.NbtElement
import net.minecraft.nbt.NbtList
import net.minecraft.registry.RegistryWrapper
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.text.Text
import net.minecraft.util.Formatting
import net.minecraft.util.math.BlockPos
import org.apache.logging.log4j.LogManager
import java.util.UUID

/**
 * Items that belong to a player but have nowhere to live: cargo of a Pokemon that lost its
 * assignment, cargo that did not fit back into its bag on load, and the role card and augments of
 * a retired manual assignment. Nothing in here is ever deleted; each entry waits until its owner
 * is online and then goes into their inventory (or at their feet when it is full).
 *
 * Entries stay as raw NBT until delivery, so a stack that cannot be decoded today is kept rather
 * than lost. Part of the server-scoped store: cleared by [CobblePalsStore] between servers.
 */
object PendingReturns {
    private val LOGGER = LogManager.getLogger("cobblepalsworld/returns")

    private class Entry(val pokemonId: UUID, var owner: UUID?, val card: NbtCompound?, val items: NbtList)

    private val entries = mutableListOf<Entry>()

    fun count(): Int = entries.size

    fun clear() = entries.clear()

    fun readNbt(list: NbtList) {
        for (index in 0 until list.size) {
            val nbt = list.getCompound(index)
            if (!nbt.containsUuid(PendingReturnCodec.POKEMON_ID)) continue
            entries += Entry(
                pokemonId = nbt.getUuid(PendingReturnCodec.POKEMON_ID),
                owner = if (nbt.containsUuid(PendingReturnCodec.OWNER)) nbt.getUuid(PendingReturnCodec.OWNER) else null,
                card = if (nbt.contains(PendingReturnCodec.CARD, NbtElement.COMPOUND_TYPE.toInt())) nbt.getCompound(PendingReturnCodec.CARD) else null,
                items = nbt.getList(PendingReturnCodec.ITEMS, NbtElement.COMPOUND_TYPE.toInt())
            )
        }
    }

    fun writeNbt(): NbtList {
        val list = NbtList()
        entries.forEach { list.add(PendingReturnCodec.entry(it.pokemonId, it.owner, it.card, it.items.copy())) }
        return list
    }

    /** Queues stacks for return. Stacks are encoded one by one; see [StackCodec.encodeGuarded]. */
    fun stash(pokemonId: UUID, owner: UUID?, stacks: List<ItemStack>, registries: RegistryWrapper.WrapperLookup) {
        val items = NbtList()
        stacks.filterNot { it.isEmpty }.forEach { stack -> StackCodec.encodeGuarded(stack, registries).forEach(items::add) }
        if (items.isEmpty()) return
        entries += Entry(pokemonId, owner, null, items)
    }

    /** Queues already-encoded item compounds. */
    fun stashEncoded(pokemonId: UUID, owner: UUID?, items: NbtList) {
        if (items.isEmpty()) return
        entries += Entry(pokemonId, owner, null, items)
    }

    /**
     * Gives [player] everything addressed to them: entries with their id as owner, and ownerless
     * entries whose Pokemon is in their party or PC. Returns the number of stacks handed over.
     */
    fun deliver(player: ServerPlayerEntity): Int {
        if (entries.isEmpty()) return 0
        val owned by lazy { ownedPokemonIds(player) }
        val registries = player.registryManager
        var delivered = 0
        val kept = mutableListOf<Entry>()
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val mine = entry.owner == player.uuid || (entry.owner == null && entry.pokemonId in owned)
            if (!mine) continue
            val built = buildStacks(entry, registries)
            if (built.stacks.isEmpty()) continue // nothing decodable yet; keep the entry as it is
            iterator.remove()
            // Whatever could not be decoded stays queued under the same Pokemon and owner.
            if (built.keptCard != null || !built.keptItems.isEmpty()) {
                kept += Entry(entry.pokemonId, entry.owner, built.keptCard, built.keptItems)
            }
            built.stacks.forEach { stack ->
                player.inventory.offerOrDrop(stack)
                delivered++
            }
        }
        entries += kept
        if (delivered > 0) {
            player.sendMessage(Text.translatable("message.cobblepalsworld.items_returned", delivered).formatted(Formatting.YELLOW), false)
            CobblePalsSaveData.markDirty(player.server)
        }
        return delivered
    }

    private fun ownedPokemonIds(player: ServerPlayerEntity): Set<UUID> = runCatching {
        val registries = player.server.registryManager
        val ids = mutableSetOf<UUID>()
        Cobblemon.storage.getParty(player.uuid, registries).forEach { ids += it.uuid }
        Cobblemon.storage.getPC(player.uuid, registries).forEach { ids += it.uuid }
        ids
    }.getOrElse {
        LOGGER.warn("Could not read Pokemon storage for {}", player.name.string, it)
        emptySet()
    }

    private class Built(val stacks: List<ItemStack>, val keptCard: NbtCompound?, val keptItems: NbtList)

    /** Decodes what it can; anything that does not decode today is handed back to be kept. */
    private fun buildStacks(entry: Entry, registries: RegistryWrapper.WrapperLookup): Built {
        val stacks = mutableListOf<ItemStack>()
        var keptCard: NbtCompound? = null
        val keptItems = NbtList()
        entry.card?.let { card ->
            val rebuilt = runCatching { rebuildCard(card, registries) }.getOrNull()
            if (rebuilt == null) keptCard = card else stacks += rebuilt
        }
        for (index in 0 until entry.items.size) {
            val nbt = entry.items.getCompound(index)
            val decoded = runCatching { ItemStack.fromNbt(registries, nbt) }.getOrNull()
            if (decoded != null && decoded.isPresent) stacks += decoded.get() else keptItems.add(nbt)
        }
        val failures = keptItems.size + (if (keptCard != null) 1 else 0)
        if (failures > 0) {
            LOGGER.warn("{} pending stacks for Pokemon {} could not be decoded yet and stay queued", failures, entry.pokemonId)
        }
        return Built(stacks, keptCard, keptItems)
    }

    /** The role card a retired manual assignment was made from, plus its installed augments. */
    private fun rebuildCard(card: NbtCompound, registries: RegistryWrapper.WrapperLookup): List<ItemStack>? {
        val type = TagType.fromId(card.getString("Type")) ?: return null
        val item = TagRegistry.getItem(type) ?: return null
        val stack = ItemStack(item)
        val boundPos = if (card.contains("BoundX")) BlockPos(card.getInt("BoundX"), card.getInt("BoundY"), card.getInt("BoundZ")) else null
        val boundArea = if (card.contains("AreaMinX") && card.contains("AreaMaxX")) {
            BoundArea(
                BlockPos(card.getInt("AreaMinX"), card.getInt("AreaMinY"), card.getInt("AreaMinZ")),
                BlockPos(card.getInt("AreaMaxX"), card.getInt("AreaMaxY"), card.getInt("AreaMaxZ"))
            )
        } else null
        val spec = TagSpec(
            type = type,
            filter = FilterSerializer.fromNbt(card.getCompound("Filter"), registries),
            boundPos = boundPos,
            boundArea = boundArea,
            settings = if (card.contains("Settings")) TagSettingsSerializer.fromNbt(card.getCompound("Settings")) else TagSettings.EMPTY
        )
        TagItem.setSpec(stack, spec, registries)
        val result = mutableListOf(stack)
        if (card.contains("Augments")) {
            AugmentSerializer.fromNbt(card.getCompound("Augments")).augments.forEach { augment ->
                val augmentItem = AugmentRegistry.getItem(augment.type) ?: return@forEach
                if (augment.level > 0) result += ItemStack(augmentItem, augment.level)
            }
        }
        return result
    }
}
