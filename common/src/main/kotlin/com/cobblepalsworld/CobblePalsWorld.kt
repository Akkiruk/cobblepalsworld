package com.cobblepalsworld

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblepalsworld.augment.AugmentRegistry
import com.cobblepalsworld.behavior.TagBehaviorRegistry
import com.cobblepalsworld.behavior.behaviors.*
import com.cobblepalsworld.crew.CommandPostCrewLifecycle
import com.cobblepalsworld.gui.MenuTypes
import com.cobblepalsworld.networking.CobblePalsNetworking
import com.cobblepalsworld.persistence.CobblePalsStore
import com.cobblepalsworld.router.RouterRegistry
import com.cobblepalsworld.tag.TagRegistry
import dev.architectury.event.EventResult
import dev.architectury.event.events.common.EntityEvent
import dev.architectury.event.events.common.LifecycleEvent
import dev.architectury.event.events.common.PlayerEvent
import net.minecraft.screen.SimpleNamedScreenHandlerFactory
import net.minecraft.text.Text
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
