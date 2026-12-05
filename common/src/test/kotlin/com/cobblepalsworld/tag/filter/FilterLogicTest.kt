package com.cobblepalsworld.tag.filter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Filter matrix: whitelist/blacklist x ANY/ALL x components on/off, with candidates of count 1 and 64.
 * A candidate is an item key (identity only); count is carried beside it to show it never matters.
 */
class FilterLogicTest {
    private data class Item(val id: String, val components: Map<String, String> = emptyMap(), val tags: Set<String> = emptySet()) {
        val namespace: String get() = id.substringBefore(':')
    }

    private data class Stack(val key: Item, val count: Int)

    private object Traits : FilterTraits<Item> {
        override fun sameItem(candidate: Item, ghost: Item) = candidate.id == ghost.id
        override fun sameComponents(candidate: Item, ghost: Item) = candidate == ghost
        override fun inTag(candidate: Item, tagId: String) = tagId in candidate.tags
        override fun namespace(candidate: Item) = candidate.namespace
    }

    private val plainSword = Item("minecraft:iron_sword")
    private val namedSword = Item("minecraft:iron_sword", mapOf("custom_name" to "Bob"))
    private val oakLog = Item("minecraft:oak_log", tags = setOf("minecraft:logs"))
    private val modLog = Item("othermod:red_log", tags = setOf("minecraft:logs"))

    private fun matches(
        stack: Stack,
        ghosts: List<Item> = emptyList(),
        whitelist: Boolean = true,
        components: Boolean = false,
        tags: List<String> = emptyList(),
        mods: List<String> = emptyList(),
        mode: FilterMatchMode = FilterMatchMode.ANY
    ) = FilterLogic.matches(stack.key, ghosts, whitelist, components, tags, mods, mode, Traits)

    @Test
    fun `empty filter denies as whitelist and allows as blacklist`() {
        assertEquals(false, matches(Stack(oakLog, 1)))
        assertEquals(true, matches(Stack(oakLog, 1), whitelist = false))
    }

    @Test
    fun `ghost matrix over whitelist, components and count`() {
        for (count in listOf(1, 64)) {
            for (whitelist in listOf(true, false)) {
                for (components in listOf(false, true)) {
                    val ghost = listOf(namedSword)
                    val sameKey = matches(Stack(namedSword, count), ghost, whitelist, components)
                    val otherComponents = matches(Stack(plainSword, count), ghost, whitelist, components)
                    val otherItem = matches(Stack(oakLog, count), ghost, whitelist, components)

                    val label = "count=$count whitelist=$whitelist components=$components"
                    assertEquals(whitelist, sameKey, "same item and components: $label")
                    assertEquals(if (components) !whitelist else whitelist, otherComponents, "same item, other components: $label")
                    assertEquals(!whitelist, otherItem, "other item: $label")
                }
            }
        }
    }

    @Test
    fun `any versus all across criteria`() {
        for (count in listOf(1, 64)) {
            for (whitelist in listOf(true, false)) {
                fun check(item: Item, mode: FilterMatchMode) =
                    matches(Stack(item, count), tags = listOf("minecraft:logs"), mods = listOf("minecraft"), whitelist = whitelist, mode = mode)

                // oak log passes both checks, the modded log only the tag check.
                assertEquals(whitelist, check(oakLog, FilterMatchMode.ANY))
                assertEquals(whitelist, check(oakLog, FilterMatchMode.ALL))
                assertEquals(whitelist, check(modLog, FilterMatchMode.ANY))
                assertEquals(!whitelist, check(modLog, FilterMatchMode.ALL))
                // the sword is in minecraft's namespace but not a log: ANY passes, ALL fails.
                assertEquals(whitelist, check(plainSword, FilterMatchMode.ANY))
                assertEquals(!whitelist, check(plainSword, FilterMatchMode.ALL))
            }
        }
    }

    @Test
    fun `all with ghosts and tag requires both`() {
        val ghosts = listOf(oakLog)
        assertEquals(true, matches(Stack(oakLog, 64), ghosts, tags = listOf("minecraft:logs"), mode = FilterMatchMode.ALL))
        assertEquals(false, matches(Stack(modLog, 64), ghosts, tags = listOf("minecraft:logs"), mode = FilterMatchMode.ALL))
        assertEquals(true, matches(Stack(modLog, 1), ghosts, tags = listOf("minecraft:logs"), mode = FilterMatchMode.ANY))
    }
}
