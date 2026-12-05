package com.cobblepalsworld.compat

import com.cobblepalsworld.gui.MenuTypes
import com.cobblepalsworld.gui.filter.TagFilterScreenHandler
import dev.emi.emi.api.EmiEntrypoint
import dev.emi.emi.api.EmiPlugin
import dev.emi.emi.api.EmiRegistry
import dev.emi.emi.api.recipe.EmiPlayerInventory
import dev.emi.emi.api.recipe.EmiRecipe
import dev.emi.emi.api.recipe.VanillaEmiRecipeCategories
import dev.emi.emi.api.recipe.handler.EmiCraftContext
import dev.emi.emi.api.recipe.handler.EmiRecipeHandler
import net.minecraft.client.MinecraftClient
import net.minecraft.client.gui.screen.ingame.HandledScreen
import net.minecraft.client.gui.tooltip.TooltipComponent
import net.minecraft.item.ItemStack
import net.minecraft.text.Text

@EmiEntrypoint
class EmiCompat : EmiPlugin {
    override fun register(registry: EmiRegistry) {
        registry.addRecipeHandler(MenuTypes.TAG_FILTER.get(), object : EmiRecipeHandler<TagFilterScreenHandler> {
            override fun getInventory(screen: HandledScreen<TagFilterScreenHandler>) = EmiPlayerInventory(emptyList())

            // EMI asks this without the screen, so look at what's open to keep the + off other cards
            override fun supportsRecipe(recipe: EmiRecipe) = recipe.category == VanillaEmiRecipeCategories.CRAFTING &&
                CrafterRecipeFill.applies(MinecraftClient.getInstance().player?.currentScreenHandler)

            override fun canCraft(recipe: EmiRecipe, context: EmiCraftContext<TagFilterScreenHandler>): Boolean {
                val menu = context.screenHandler
                return CrafterRecipeFill.applies(menu) && CrafterRecipeFill.problem(menu, output(recipe)) == null
            }

            override fun craft(recipe: EmiRecipe, context: EmiCraftContext<TagFilterScreenHandler>): Boolean {
                if (!canCraft(recipe, context)) return false
                CrafterRecipeFill.send(context.screenHandler, output(recipe))
                return true
            }

            override fun getTooltip(recipe: EmiRecipe, context: EmiCraftContext<TagFilterScreenHandler>): List<TooltipComponent> {
                val line = CrafterRecipeFill.problem(context.screenHandler, output(recipe)) ?: Text.translatable("hint.cobblepalsworld.recipe_fill.add")
                return listOf(TooltipComponent.of(line.asOrderedText()))
            }
        })
    }

    private fun output(recipe: EmiRecipe): ItemStack =
        recipe.outputs.firstOrNull { !it.isEmpty }?.itemStack ?: ItemStack.EMPTY
}
