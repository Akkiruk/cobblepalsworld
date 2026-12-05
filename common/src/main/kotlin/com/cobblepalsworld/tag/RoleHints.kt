package com.cobblepalsworld.tag

import net.minecraft.entity.EntityType
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.item.SpawnEggItem
import net.minecraft.recipe.RecipeType
import net.minecraft.text.Text
import net.minecraft.world.World

/** Plain-words summaries for the Crafter and Fighter cards, shared by the tooltip and the editor. */
object RoleHints {
    const val NO_LIMIT = 64

    fun huntedTypes(items: List<ItemStack>): List<EntityType<*>> =
        items.mapNotNull { (it.item as? SpawnEggItem)?.getEntityType(it) }.distinct()

    fun hasNonEggs(items: List<ItemStack>): Boolean = items.any { !it.isEmpty && it.item !is SpawnEggItem }

    fun huntLine(items: List<ItemStack>): Text {
        val types = huntedTypes(items)
        if (types.isEmpty()) return Text.translatable("hint.cobblepalsworld.fighter.hostile")
        return Text.translatable("hint.cobblepalsworld.fighter.hunts", names(types.map { it.name }))
    }

    fun craftLine(items: List<ItemStack>): Text? {
        val wanted = items.filterNot { it.isEmpty }
        if (wanted.isEmpty()) return null
        return Text.translatable("hint.cobblepalsworld.crafter.crafts", names(wanted.map { it.name }))
    }

    fun keepLine(amount: Int): Text =
        if (amount >= NO_LIMIT) Text.translatable("hint.cobblepalsworld.crafter.no_limit")
        else Text.translatable("hint.cobblepalsworld.crafter.keep", amount)

    /** First ghost item no crafting table recipe makes, so the editor can point at it. */
    fun firstUncraftable(world: World, items: List<ItemStack>): ItemStack? {
        val manager = world.recipeManager
        // the editor asks every frame, so only rebuild when the recipes were reloaded
        if (outputsFor !== manager) {
            outputs = manager.listAllOfType(RecipeType.CRAFTING).mapTo(HashSet()) { it.value.getResult(world.registryManager).item }
            outputsFor = manager
        }
        return items.firstOrNull { !it.isEmpty && it.item !in outputs }
    }

    private var outputsFor: Any? = null
    private var outputs: Set<Item> = emptySet()

    private fun names(parts: List<Text>): String {
        val shown = parts.take(3).joinToString(", ") { it.string }
        return if (parts.size > 3) "$shown +${parts.size - 3}" else shown
    }
}
