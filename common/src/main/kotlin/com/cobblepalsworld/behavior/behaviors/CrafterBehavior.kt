package com.cobblepalsworld.behavior.behaviors

import com.cobblepalsworld.behavior.TagBehavior
import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.Mode
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.AccessIntent
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.McItemKey
import com.cobblepalsworld.logistics.mc.toBlockPos
import com.cobblepalsworld.logistics.mc.toPos
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.tag.RoleHints
import com.cobblepalsworld.tag.TagType
import net.minecraft.item.ItemStack
import net.minecraft.recipe.CraftingRecipe
import net.minecraft.recipe.RecipeEntry
import net.minecraft.recipe.RecipeType
import net.minecraft.recipe.ShapedRecipe
import net.minecraft.recipe.input.CraftingRecipeInput
import net.minecraft.server.world.ServerWorld

/**
 * Crafts the ghost items on the card out of what the Command Post holds, standing at the post.
 * Any crafting table recipe works, modded ones too. Leftovers like empty buckets go back in the post.
 * The card's Keep amount stops it once the post holds that many of an item (64 means no limit).
 */
object CrafterBehavior : TagBehavior {
    override val tagType = TagType.CRAFTER
    override val defaultRange get() = ConfigManager.config.getTagConfig(tagType).range

    private class Craft(val used: Map<McItemKey, Int>, val result: ItemStack, val leftovers: List<ItemStack>)

    override fun plan(ctx: WorkContext): TripPlan? {
        val wanted = ctx.tag.filter.ghostKeys
        if (wanted.isEmpty()) {
            ctx.state.idleDetail = "status.cobblepalsworld.detail.crafter_empty"
            return null
        }
        val post = Endpoints.at(ctx.world, ctx.post, AccessIntent.EXTRACT) ?: return null
        val pool = pool(post)
        val keep = keepAmount(ctx)
        val open = wanted.filterNot { stocked(it, pool, keep) }
        if (open.isEmpty()) {
            ctx.state.idleDetail = "status.cobblepalsworld.detail.crafter_stocked"
            return null
        }
        if (open.none { findCraft(ctx.world, it, pool, post) != null }) {
            ctx.state.idleDetail = "status.cobblepalsworld.detail.crafter_missing"
            return null
        }
        return TripPlan.of(TripPlan.Leg.Act(ctx.post.toPos()))
    }

    private fun keepAmount(ctx: WorkContext): Int? =
        ctx.tag.settings.regulatorAmount.takeIf { it < RoleHints.NO_LIMIT }

    private fun stocked(want: McItemKey, pool: Map<McItemKey, Int>, keep: Int?): Boolean =
        keep != null && pool.entries.sumOf { if (it.key.item === want.item) it.value else 0 } >= keep

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult {
        val post = Endpoints.at(ctx.world, leg.pos.toBlockPos(), AccessIntent.EXTRACT) ?: return WorkResult.Done(false)
        val cap = effectiveMaxItems(ctx.tag, ctx.state).coerceAtLeast(1)
        val keep = keepAmount(ctx)
        var made = 0
        // go round the card's outputs so one recipe doesn't hog every ingredient
        var progress = true
        while (made < cap && progress) {
            progress = false
            for (want in ctx.tag.filter.ghostKeys) {
                if (made >= cap) break
                val pool = pool(post)
                if (stocked(want, pool, keep)) continue
                val craft = findCraft(ctx.world, want, pool, post) ?: continue
                for ((key, n) in craft.used) post.extract(key, n, Mode.COMMIT)
                post.insert(McItemKey.of(craft.result), craft.result.count, Mode.COMMIT)
                for (rest in craft.leftovers) post.insert(McItemKey.of(rest), rest.count, Mode.COMMIT)
                made += craft.result.count
                progress = true
            }
        }
        post.flush()
        if (made > 0) CobblePalsSaveData.markDirty(ctx.world)
        return WorkResult.Done(made > 0)
    }

    override fun isStillValid(ctx: WorkContext, leg: TripPlan.Leg): Boolean =
        Endpoints.isLoaded(ctx.world, leg.pos.toBlockPos())

    private fun pool(post: ItemEndpoint): MutableMap<McItemKey, Int> {
        val pool = HashMap<McItemKey, Int>()
        for (view in post.contents()) {
            val key = view.key as? McItemKey ?: continue
            if (view.amount > 0) pool.merge(key, view.amount, Int::plus)
        }
        return pool
    }

    private fun findCraft(world: ServerWorld, want: McItemKey, pool: Map<McItemKey, Int>, post: ItemEndpoint): Craft? {
        val registries = world.registryManager
        for (entry in recipesFor(world, want)) {
            val recipe = entry.value
            val left = HashMap(pool)
            val used = HashMap<McItemKey, Int>()
            val stacks = ArrayList<ItemStack>()
            var ok = true
            for (ingredient in recipe.ingredients) {
                if (ingredient.isEmpty) { stacks += ItemStack.EMPTY; continue }
                // the most plentiful match, so a mixed stack of planks gets used evenly
                val key = left.entries.filter { it.value > 0 && ingredient.test(it.key.toStack(1)) }.maxByOrNull { it.value }?.key
                if (key == null) { ok = false; break }
                left[key] = left.getValue(key) - 1
                used.merge(key, 1, Int::plus)
                stacks += key.toStack(1)
            }
            if (!ok) continue

            val input = if (recipe is ShapedRecipe) {
                CraftingRecipeInput.create(recipe.width, recipe.height, stacks)
            } else {
                if (stacks.size > 9) continue
                CraftingRecipeInput.create(3, 3, stacks + List(9 - stacks.size) { ItemStack.EMPTY })
            }
            if (!recipe.matches(input, world)) continue
            val result = recipe.craft(input, registries)
            if (result.isEmpty) continue
            val leftovers = recipe.getRemainder(input).filterNot { it.isEmpty }

            for ((key, n) in used) if (post.extract(key, n, Mode.SIMULATE) < n) { ok = false; break }
            if (!ok) continue
            // a full post just stalls the crafter, nothing gets eaten without a place to put the result
            if (post.insert(McItemKey.of(result), result.count, Mode.SIMULATE) < result.count) continue
            if (leftovers.any { post.insert(McItemKey.of(it), it.count, Mode.SIMULATE) < it.count }) continue
            return Craft(used, result, leftovers)
        }
        return null
    }

    private var cachedFor: Any? = null
    private val byOutput = HashMap<net.minecraft.item.Item, List<RecipeEntry<CraftingRecipe>>>()

    // the recipe list only changes on /reload, which hands out a new RecipeManager
    private fun recipesFor(world: ServerWorld, want: McItemKey): List<RecipeEntry<CraftingRecipe>> {
        val manager = world.recipeManager
        if (cachedFor !== manager) {
            byOutput.clear()
            cachedFor = manager
        }
        return byOutput.getOrPut(want.item) {
            manager.listAllOfType(RecipeType.CRAFTING).filter {
                val out = it.value.getResult(world.registryManager)
                !out.isEmpty && out.item === want.item && !it.value.isIgnoredInRecipeBook
            }
        }
    }

    override fun onRuntimeReset() {
        byOutput.clear()
        cachedFor = null
    }
}
