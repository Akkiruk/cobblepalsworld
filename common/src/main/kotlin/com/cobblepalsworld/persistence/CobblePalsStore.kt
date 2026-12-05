package com.cobblepalsworld.persistence

import com.cobblepalsworld.assignment.TagAssignmentManager
import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.crew.CommandPostCrewLifecycle
import com.cobblepalsworld.crew.CommandPostCrewManager
import com.cobblepalsworld.inventory.InventoryManager
import com.cobblepalsworld.mastery.WorkMasteryManager
import com.cobblepalsworld.navigation.ClaimManager
import com.cobblepalsworld.runtime.ServerScaleRuntime
import com.cobblepalsworld.session.WorkerSessionManager
import net.minecraft.server.MinecraftServer
import net.minecraft.server.network.ServerPlayerEntity
import org.apache.logging.log4j.LogManager

/**
 * The server-scoped store. One session exists per running server: it is opened on server start
 * (before any world loads), loaded once the worlds exist, and dropped only after the final world
 * save on server stop. The world-state tables (assignments, crews, cargo, mastery, pending returns)
 * are cleared at both ends of a session and nowhere else, so:
 *
 * - the last save of a session always sees the live data (mastery is no longer wiped on a clean
 *   shutdown), and
 * - a second world opened in the same client process starts empty instead of inheriting the
 *   previous world's crews and cargo.
 *
 * The tables themselves still live in their owning managers; this object is the only place that
 * resets them.
 */
object CobblePalsStore {
    private val LOGGER = LogManager.getLogger("cobblepalsworld/store")

    private class Session(val server: MinecraftServer) {
        var loaded = false
        var stopping = false
    }

    @Volatile
    private var session: Session? = null

    fun isActive(server: MinecraftServer): Boolean = session?.server === server

    /** SERVER_STARTING: worlds are not loaded yet. */
    fun onServerStarting(server: MinecraftServer) {
        if (session != null) {
            LOGGER.warn("A CobblePals store session was still open at server start; discarding it")
        }
        resetWorldState(server)
        session = Session(server)
    }

    /** SERVER_STARTED: load the save so crews and mastery exist before the first tick. */
    fun onServerStarted(server: MinecraftServer) {
        ensureLoaded(server)
    }

    /**
     * Loads the save data for [server] once. Safe to call from anywhere on the server thread. If no
     * session was opened (an event was missed), one is opened here with a clean slate.
     */
    fun ensureLoaded(server: MinecraftServer) {
        var current = session
        if (current == null || current.server !== server) {
            resetWorldState(server)
            current = Session(server)
            session = current
        }
        if (current.loaded || current.stopping) return
        current.loaded = true
        CobblePalsSaveData.get(server)
    }

    /** SERVER_STOPPING: worlds are still alive and the final save has not happened yet. */
    fun onServerStopping(server: MinecraftServer) {
        val current = session ?: return
        if (current.server !== server) return
        ensureLoaded(server)
        current.stopping = true
        CommandPostCrewLifecycle.recallAll(server)
        CommandPostCrewLifecycle.clearRuntimeState(server)
        // Nothing persistent is cleared here: the final save runs after this event.
        CobblePalsSaveData.markDirty(server)
    }

    /** SERVER_STOPPED: the final save is done; drop the session and everything it held. */
    fun onServerStopped(server: MinecraftServer) {
        if (session?.server !== server) return
        resetWorldState(server)
        session = null
    }

    fun onPlayerJoin(player: ServerPlayerEntity) {
        if (!isActive(player.server)) return
        PendingReturns.deliver(player)
    }

    /** Clears every world-scoped table. Called only at session boundaries and on load. */
    internal fun resetWorldState(server: MinecraftServer?) {
        TagExecutionEngine.resetRuntimeState()
        WorkerSessionManager.clearAll()
        TagAssignmentManager.clear()
        CommandPostCrewManager.clear()
        InventoryManager.clear()
        ClaimManager.clear()
        WorkMasteryManager.clear()
        PendingReturns.clear()
        if (server != null) ServerScaleRuntime.clear(server) else ServerScaleRuntime.clearTransient()
    }
}
