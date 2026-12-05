package com.cobblepalsworld.tag.filter

/**
 * The filter decision, free of Minecraft types so it can be tested on a bare JVM.
 * [FilterMatcher] supplies [FilterTraits] for real item keys.
 *
 * Rules:
 * - An empty filter denies everything as a whitelist and allows everything as a blacklist.
 * - Each configured criterion (ghost items, item tags, mod ids) is one check. ANY passes when one
 *   check passes, ALL when every configured check passes.
 * - Ghost items compare by item, plus components when [matchComponents] is on. Amounts never take
 *   part: callers pass item keys, which carry no count.
 */
interface FilterTraits<K> {
    fun sameItem(candidate: K, ghost: K): Boolean
    fun sameComponents(candidate: K, ghost: K): Boolean
    fun inTag(candidate: K, tagId: String): Boolean
    fun namespace(candidate: K): String
}

object FilterLogic {
    fun <K> matches(
        candidate: K,
        ghosts: List<K>,
        whitelist: Boolean,
        matchComponents: Boolean,
        tags: List<String>,
        modIds: List<String>,
        mode: FilterMatchMode,
        traits: FilterTraits<K>
    ): Boolean {
        if (ghosts.isEmpty() && tags.isEmpty() && modIds.isEmpty()) return !whitelist

        var configured = 0
        var passed = 0
        if (ghosts.isNotEmpty()) {
            configured++
            if (ghosts.any { ghost ->
                    traits.sameItem(candidate, ghost) && (!matchComponents || traits.sameComponents(candidate, ghost))
                }) passed++
        }
        if (tags.isNotEmpty()) {
            configured++
            if (tags.any { traits.inTag(candidate, it) }) passed++
        }
        if (modIds.isNotEmpty()) {
            configured++
            val namespace = traits.namespace(candidate)
            if (modIds.any { it == namespace }) passed++
        }

        val found = when (mode) {
            FilterMatchMode.ANY -> passed > 0
            FilterMatchMode.ALL -> passed == configured
        }
        return if (whitelist) found else !found
    }
}
