package com.cobblepalsworld.tag.filter

import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.mc.McItemKey
import net.minecraft.item.ItemStack
import net.minecraft.registry.Registries
import net.minecraft.registry.RegistryKeys
import net.minecraft.registry.tag.TagKey
import net.minecraft.util.Identifier

/**
 * Evaluates a [TagFilter] against items. The decision itself is [FilterLogic]; this supplies the
 * Minecraft facts. Matching works on [McItemKey] (item plus components, never count), so "match
 * components" compares components only.
 */
object FilterMatcher {
    private object McTraits : FilterTraits<McItemKey> {
        override fun sameItem(candidate: McItemKey, ghost: McItemKey): Boolean = candidate.item === ghost.item
        override fun sameComponents(candidate: McItemKey, ghost: McItemKey): Boolean = candidate == ghost
        override fun inTag(candidate: McItemKey, tagId: String): Boolean {
            val id = Identifier.tryParse(tagId) ?: return false
            @Suppress("DEPRECATION")
            return candidate.item.registryEntry.isIn(TagKey.of(RegistryKeys.ITEM, id))
        }
        override fun namespace(candidate: McItemKey): String = Registries.ITEM.getId(candidate.item).namespace
    }

    /** True if [key] passes [filter]. */
    fun matches(key: McItemKey, filter: TagFilter): Boolean = FilterLogic.matches(
        candidate = key,
        ghosts = filter.ghostKeys,
        whitelist = filter.whitelist,
        matchComponents = filter.matchNbt,
        tags = filter.matchTags,
        modIds = filter.matchModIds,
        mode = filter.matchMode,
        traits = McTraits
    )

    /** True if [stack] passes [filter]. Empty stacks never pass. */
    fun matches(stack: ItemStack, filter: TagFilter): Boolean {
        val key = McItemKey.ofOrNull(stack) ?: return false
        return matches(key, filter)
    }

    /** [filter] as a transfer predicate. Keys that are not Minecraft item keys never pass. */
    fun predicate(filter: TagFilter): (ItemKey) -> Boolean = { key -> key is McItemKey && matches(key, filter) }
}
