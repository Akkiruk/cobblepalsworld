package com.cobblepalsworld.tag.filter

import com.cobblepalsworld.logistics.mc.McItemKey
import net.minecraft.item.ItemStack

enum class FilterMatchMode {
    ANY,
    ALL
}

/**
 * Filter configuration stored on a tag item.
 * @param items Ghost items to match against (up to 9). Only item and components matter, never count.
 * @param whitelist True = only matching items pass. False = matching items are blocked.
 * @param matchNbt Whether to compare component data
 * @param matchTags Minecraft item tag IDs to match (e.g. "minecraft:logs")
 * @param matchModIds Mod namespace IDs to match (e.g. "minecraft", "cobblemon")
 *
 * Equality compares ghost items by item and components, because ItemStack has no equals of its own.
 * Two parses of the same card are therefore equal.
 */
data class TagFilter(
    val items: List<ItemStack> = emptyList(),
    val whitelist: Boolean = true,
    val matchNbt: Boolean = false,
    val matchTags: List<String> = emptyList(),
    val matchModIds: List<String> = emptyList(),
    val matchMode: FilterMatchMode = FilterMatchMode.ANY
) {
    companion object {
        const val MAX_FILTER_SLOTS = 9
        val EMPTY = TagFilter()
    }

    /** Ghost items as keys, computed once. Filters are rebuilt, never edited, so this cannot go stale. */
    val ghostKeys: List<McItemKey> by lazy { items.mapNotNull(McItemKey::ofOrNull) }

    fun isEmpty(): Boolean = items.none { !it.isEmpty } && matchTags.isEmpty() && matchModIds.isEmpty()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TagFilter) return false
        return whitelist == other.whitelist &&
            matchNbt == other.matchNbt &&
            matchMode == other.matchMode &&
            matchTags == other.matchTags &&
            matchModIds == other.matchModIds &&
            ghostKeys == other.ghostKeys
    }

    override fun hashCode(): Int {
        var result = whitelist.hashCode()
        result = 31 * result + matchNbt.hashCode()
        result = 31 * result + matchMode.hashCode()
        result = 31 * result + matchTags.hashCode()
        result = 31 * result + matchModIds.hashCode()
        result = 31 * result + ghostKeys.hashCode()
        return result
    }
}
