package com.cobblepalsworld

import net.minecraft.block.Block
import net.minecraft.item.Item
import net.minecraft.registry.RegistryKeys
import net.minecraft.registry.tag.TagKey
import net.minecraft.util.Identifier

object CobblePalsWorldTags {
    object Items {
        val MODULES: TagKey<Item> = TagKey.of(RegistryKeys.ITEM, id("modules"))
        val AUGMENTS: TagKey<Item> = TagKey.of(RegistryKeys.ITEM, id("augments"))

        /** Items an Activator never picks up or uses. */
        val ACTIVATOR_BLACKLIST: TagKey<Item> = TagKey.of(RegistryKeys.ITEM, id("activator_blacklist"))
    }

    object Blocks {
        /** Blocks a Breaker never breaks, on top of the built-in list in BreakerRules (which packs cannot remove). */
        val BREAKER_BLACKLIST: TagKey<Block> = TagKey.of(RegistryKeys.BLOCK, id("breaker_blacklist"))
    }

    private fun id(name: String): Identifier = Identifier.of(CobblePalsWorld.MODID, name)
}
