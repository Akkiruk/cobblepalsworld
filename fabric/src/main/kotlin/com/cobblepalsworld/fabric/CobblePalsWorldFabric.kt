package com.cobblepalsworld.fabric

import com.cobblepalsworld.CobblePalsWorld
import com.cobblepalsworld.command.CobblePalsCommand
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.networking.CobblePalsNetworking
import com.cobblepalsworld.fabric.storage.FabricStoragePlatform
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.platform.WorldActions
import com.cobblepalsworld.router.RouterBlockEntity
import com.cobblepalsworld.router.RouterRegistry
import net.fabricmc.api.EnvType
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.transfer.v1.item.InventoryStorage
import net.fabricmc.fabric.api.transfer.v1.item.ItemStorage
import net.fabricmc.loader.api.FabricLoader

object CobblePalsWorldFabric : ModInitializer {
    override fun onInitialize() {
        ConfigManager.init(FabricLoader.getInstance().configDir)
        Endpoints.platform = FabricStoragePlatform
        WorldActions.platform = FabricWorldActionPlatform
        CobblePalsWorld.init()
        // Automation reaches the 27 storage slots only, never the card or augment slots.
        RouterRegistry.ROUTER_BLOCK_ENTITY.listen { type ->
            ItemStorage.SIDED.registerForBlockEntity({ be: RouterBlockEntity, _ -> InventoryStorage.of(be.storageInventory(), null) }, type)
        }
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            CobblePalsCommand.register(dispatcher)
        }
        // On dedicated server, register S2C type here since client init won't run
        if (FabricLoader.getInstance().environmentType == EnvType.SERVER) {
            CobblePalsNetworking.registerS2CType()
        }
    }
}
