package com.cobblepalsworld

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblepalsworld.augment.AugmentRegistry
import com.cobblepalsworld.behavior.TagBehaviorRegistry
import com.cobblepalsworld.behavior.behaviors.*
import com.cobblepalsworld.crew.CommandPostCrewLifecycle
import com.cobblepalsworld.gui.MenuTypes
import com.cobblepalsworld.gui.assignment.PokemonTagScreenHandler
import com.cobblepalsworld.networking.CobblePalsNetworking
import com.cobblepalsworld.persistence.CobblePalsStore
import com.cobblepalsworld.router.RouterRegistry
import com.cobblepalsworld.tag.TagRegistry
import dev.architectury.event.EventResult
import dev.architectury.event.events.common.EntityEvent
import dev.architectury.event.events.common.InteractionEvent
import dev.architectury.event.events.common.LifecycleEvent
import dev.architectury.event.events.common.PlayerEvent
import net.minecraft.screen.SimpleNamedScreenHandlerFactory
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.text.Text
import net.minecraft.util.Hand
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger

object CobblePalsWorld {
    const val MODID = "cobblepalsworld"

    @JvmField
    val LOGGER: Logger = LogManager.getLogger(MODID)

    fun init() {
        LOGGER.info("Launching {}...", MODID)
        RouterRegistry.init()
        TagRegistry.init()
        AugmentRegistry.init()
        MenuTypes.init()
        CobblePalsNetworking.registerServer()
        registerBehaviors()
        registerInteractions()
        registerLifecycle()
    }

    private fun registerBehaviors() {
        TagBehaviorRegistry.register(BreakerBehavior)
        TagBehaviorRegistry.register(HarvesterBehavior)
        TagBehaviorRegistry.register(VacuumBehavior)
        TagBehaviorRegistry.register(SenderBehavior)
        TagBehaviorRegistry.register(PullerBehavior)
        TagBehaviorRegistry.register(DistributorBehavior)
        TagBehaviorRegistry.register(DropperBehavior)
        TagBehaviorRegistry.register(VoidBehavior)
        TagBehaviorRegistry.register(ActivatorBehavior)
        TagBehaviorRegistry.register(CrafterBehavior)
        TagBehaviorRegistry.register(FighterBehavior)
    }

    private fun registerInteractions() {
        // Shift + right-click an owned Pokemon: open its read-only worker status view.
        InteractionEvent.INTERACT_ENTITY.register { player, entity, hand ->
            if (!player.isSneaking || hand != Hand.MAIN_HAND || entity !is PokemonEntity) {
                return@register EventResult.pass()
            }
            val pokemon = entity.pokemon
            if (pokemon.getOwnerPlayer()?.uuid != player.uuid) return@register EventResult.pass()

            if (player is ServerPlayerEntity) {
                PokemonTagScreenHandler.open(player, pokemon.uuid)
            }
            EventResult.interruptTrue()
        }
    }

    private fun registerLifecycle() {
        EntityEvent.LIVING_DEATH.register { entity, _ ->
            if (entity is PokemonEntity) {
                CommandPostCrewLifecycle.handleWorkerDeath(entity)
            }
            EventResult.pass()
        }

        // The store owns the world-state lifecycle. Order matters: nothing persistent is cleared
        // before the final world save, which runs between STOPPING and STOPPED.
        LifecycleEvent.SERVER_STARTING.register(CobblePalsStore::onServerStarting)
        LifecycleEvent.SERVER_STARTED.register(CobblePalsStore::onServerStarted)
        LifecycleEvent.SERVER_STOPPING.register(CobblePalsStore::onServerStopping)
        LifecycleEvent.SERVER_STOPPED.register(CobblePalsStore::onServerStopped)
        PlayerEvent.PLAYER_JOIN.register(CobblePalsStore::onPlayerJoin)
    }
}
