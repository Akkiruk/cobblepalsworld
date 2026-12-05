package com.cobblepalsworld.compat

import com.cobblepalsworld.gui.filter.TagFilterScreenHandler
import me.shedaniel.rei.api.client.plugins.REIClientPlugin
import me.shedaniel.rei.api.client.registry.transfer.TransferHandler
import me.shedaniel.rei.api.client.registry.transfer.TransferHandlerRegistry
import me.shedaniel.rei.api.common.entry.type.VanillaEntryTypes
import net.minecraft.item.ItemStack
import net.minecraft.util.Identifier

open class ReiCompat : REIClientPlugin {
    private val crafting = Identifier.of("minecraft", "plugins/crafting")

    override fun registerTransferHandlers(registry: TransferHandlerRegistry) {
        registry.register(TransferHandler { ctx ->
            val menu = ctx.menu
            if (menu !is TagFilterScreenHandler || !CrafterRecipeFill.applies(menu) || ctx.display.categoryIdentifier.identifier != crafting) {
                return@TransferHandler TransferHandler.Result.createNotApplicable()
            }
            val output = ctx.display.outputEntries.flatten()
                .firstOrNull { it.type == VanillaEntryTypes.ITEM }?.castValue<ItemStack>() ?: ItemStack.EMPTY
            val problem = CrafterRecipeFill.problem(menu, output)
            if (problem != null) return@TransferHandler TransferHandler.Result.createFailed(problem)
            if (ctx.isActuallyCrafting) CrafterRecipeFill.send(menu, output)
            // stay on the editor so you can see what landed on the card
            TransferHandler.Result.createSuccessful().blocksFurtherHandling()
        })
    }
}
