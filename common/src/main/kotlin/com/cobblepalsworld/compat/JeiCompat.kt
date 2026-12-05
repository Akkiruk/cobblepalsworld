package com.cobblepalsworld.compat

import com.cobblepalsworld.CobblePalsWorld
import com.cobblepalsworld.gui.MenuTypes
import com.cobblepalsworld.gui.filter.TagFilterScreenHandler
import mezz.jei.api.IModPlugin
import mezz.jei.api.JeiPlugin
import mezz.jei.api.constants.RecipeTypes
import mezz.jei.api.gui.ingredient.IRecipeSlotsView
import mezz.jei.api.recipe.RecipeIngredientRole
import mezz.jei.api.recipe.transfer.IRecipeTransferError
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler
import mezz.jei.api.registration.IRecipeTransferRegistration
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.item.ItemStack
import net.minecraft.recipe.CraftingRecipe
import net.minecraft.recipe.RecipeEntry
import net.minecraft.util.Identifier
import java.util.Optional

@JeiPlugin
class JeiCompat : IModPlugin {
    override fun getPluginUid(): Identifier = Identifier.of(CobblePalsWorld.MODID, "jei")

    override fun registerRecipeTransferHandlers(registration: IRecipeTransferRegistration) {
        val helper = registration.transferHelper
        val handler = object : IRecipeTransferHandler<TagFilterScreenHandler, RecipeEntry<CraftingRecipe>> {
            override fun getContainerClass() = TagFilterScreenHandler::class.java
            override fun getMenuType() = Optional.of(MenuTypes.TAG_FILTER.get())
            override fun getRecipeType() = RecipeTypes.CRAFTING

            override fun transferRecipe(
                menu: TagFilterScreenHandler, recipe: RecipeEntry<CraftingRecipe>, slots: IRecipeSlotsView,
                player: PlayerEntity, maxTransfer: Boolean, doTransfer: Boolean
            ): IRecipeTransferError? {
                // other cards have no use for a recipe, so JEI hides the button there
                if (!CrafterRecipeFill.applies(menu)) return helper.createInternalError()
                val output = slots.getSlotViews(RecipeIngredientRole.OUTPUT)
                    .firstNotNullOfOrNull { it.displayedItemStack.orElse(null) } ?: ItemStack.EMPTY
                CrafterRecipeFill.problem(menu, output)?.let { return helper.createUserErrorWithTooltip(it) }
                if (doTransfer) CrafterRecipeFill.send(menu, output)
                return null
            }
        }
        registration.addRecipeTransferHandler(handler, RecipeTypes.CRAFTING)
    }
}
