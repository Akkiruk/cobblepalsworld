package com.cobblepalsworld

import com.cobblemon.mod.common.api.events.CobblemonEvents
import com.cobblemon.mod.common.client.gui.interact.wheel.InteractWheelOption
import com.cobblepalsworld.gui.MenuTypes
import com.cobblepalsworld.gui.assignment.PokemonTagScreen
import com.cobblepalsworld.gui.assignment.PokemonTagScreenHandler
import com.cobblepalsworld.gui.crew.CrewSourceSnapshotCache
import com.cobblepalsworld.gui.crew.CommandPostCrewSnapshotCache
import com.cobblepalsworld.gui.filter.TagFilterScreen
import com.cobblepalsworld.gui.filter.TagFilterScreenHandler
import com.cobblepalsworld.gui.router.CommandPostPcScreen
import com.cobblepalsworld.gui.router.RouterScreenHandler
import com.cobblepalsworld.networking.CobblePalsNetworking
import com.cobblepalsworld.networking.packets.OpenPokemonTagsC2S
import com.cobblepalsworld.visual.WorkerOverlayRenderer
import dev.architectury.networking.NetworkManager
import dev.architectury.registry.menu.MenuRegistry
import net.minecraft.client.MinecraftClient
import net.minecraft.util.Identifier

object CobblePalsWorldClient {
    fun init() {
        MenuRegistry.registerScreenFactory(MenuTypes.TAG_FILTER.get()) { handler: TagFilterScreenHandler, inv, title ->
            TagFilterScreen(handler, inv, title)
        }
        MenuRegistry.registerScreenFactory(MenuTypes.POKEMON_TAG.get()) { handler: PokemonTagScreenHandler, inv, title ->
            PokemonTagScreen(handler, inv, title)
        }
        MenuRegistry.registerScreenFactory(MenuTypes.ROUTER.get()) { handler: RouterScreenHandler, inv, title ->
            CommandPostPcScreen(handler, inv, title)
        }

        CobblePalsNetworking.registerClient(
            onCrewSources = { routerPos, sources ->
                CrewSourceSnapshotCache.store(routerPos, sources)
            },
            onCommandPostCrew = { snapshot ->
                CommandPostCrewSnapshotCache.store(snapshot)
            },
            onWorkerVisuals = { worksitePos, visuals ->
                WorkerOverlayRenderer.replaceWorksiteVisuals(worksitePos, visuals)
            }
        )

        // the worker status screen lives on Cobblemon's shift+right-click wheel, so riding and held items still work
        CobblemonEvents.POKEMON_INTERACTION_GUI_CREATION.subscribe { event ->
            event.addFillingOption(InteractWheelOption(
                iconResource = Identifier.of(CobblePalsWorld.MODID, "textures/gui/wheel_tags.png"),
                tooltipText = "cobblepalsworld.ui.interact.tags",
                onPress = {
                    NetworkManager.sendToServer(OpenPokemonTagsC2S(event.pokemonID))
                    MinecraftClient.getInstance().setScreen(null)
                }
            ))
        }
    }
}
