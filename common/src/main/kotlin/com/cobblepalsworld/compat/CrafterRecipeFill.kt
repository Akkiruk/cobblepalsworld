package com.cobblepalsworld.compat

import com.cobblepalsworld.gui.filter.TagFilterScreenHandler
import com.cobblepalsworld.networking.packets.FillCrafterOutputC2S
import com.cobblepalsworld.tag.TagType
import dev.architectury.networking.NetworkManager
import net.minecraft.item.ItemStack
import net.minecraft.text.Text

/**
 * What JEI, REI and EMI share for the + button on a crafting recipe: with a Crafter card open,
 * it puts the recipe's output on the card instead of moving any items.
 */
object CrafterRecipeFill {
    fun applies(menu: Any?): Boolean = menu is TagFilterScreenHandler && menu.tagType == TagType.CRAFTER

    /** Why the + can't add this, or null when it can. */
    fun problem(menu: TagFilterScreenHandler, output: ItemStack): Text? = when {
        output.isEmpty -> Text.translatable("hint.cobblepalsworld.recipe_fill.no_output")
        menu.ghostItems.any { ItemStack.areItemsAndComponentsEqual(it, output) } -> Text.translatable("hint.cobblepalsworld.recipe_fill.already")
        menu.filterItemCount >= TagFilterScreenHandler.GHOST_SLOT_COUNT -> Text.translatable("hint.cobblepalsworld.recipe_fill.full")
        else -> null
    }

    fun send(menu: TagFilterScreenHandler, output: ItemStack) {
        NetworkManager.sendToServer(FillCrafterOutputC2S(menu.syncId, output.copyWithCount(1)))
    }
}
