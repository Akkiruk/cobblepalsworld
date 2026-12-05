package com.cobblepalsworld.behavior

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblemon.mod.common.pokemon.Pokemon
import com.cobblepalsworld.assignment.TagAssignmentManager
import com.cobblepalsworld.behavior.phase.PhaseContext
import com.cobblepalsworld.behavior.phase.PhaseRegistry
import com.cobblepalsworld.behavior.phase.PhaseSupport
import com.cobblepalsworld.behavior.state.WorkerPhase
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.behavior.state.WorkerStatusKind
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.crew.CrewRosterCache
import com.cobblepalsworld.inventory.CargoRecovery
import com.cobblepalsworld.inventory.InventoryManager
import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.mastery.WorkMasteryManager
import com.cobblepalsworld.navigation.ChunkGuard
import com.cobblepalsworld.navigation.ClaimManager
import com.cobblepalsworld.navigation.MovementPurpose
import com.cobblepalsworld.navigation.NavigationAttempt
import com.cobblepalsworld.navigation.NavigationBudget
import com.cobblepalsworld.navigation.NavigationHelper
import com.cobblepalsworld.navigation.SafePositionResolver
import com.cobblepalsworld.navigation.WorkerNavigationManager
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.runtime.ServerScaleRuntime
import com.cobblepalsworld.runtime.WorkScheduler
import com.cobblepalsworld.session.WorkerSessionManager
import com.cobblepalsworld.tag.RedstoneControlMode
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.TagType
import com.cobblepalsworld.visual.WorkVisualHandler
import com.mojang.authlib.GameProfile
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import net.minecraft.world.World
import java.util.UUID
import kotlin.math.abs

/**
 * Runs one worker for one scheduled tick. The Command Post (RouterExecutionEngine) decides who works
 * and when; this decides what the worker does now, through the phase handlers.
 */
object TagExecutionEngine {
    private val config get() = ConfigManager.config.general
    private const val ENTITY_LEASH_PADDING_BLOCKS = 10
    private const val MIN_ENTITY_LEASH_BLOCKS = 28
    private const val MIN_LOGISTICS_RANGE = 32
    private const val CUE_INTERVAL_TICKS = 60L
    /**
     * Planning, arriving and acting can all happen in one tick when nothing makes them wait (a worker
     * already standing at its leg, no arrival delay), instead of costing one worker interval each.
     */
    private const val MAX_PHASE_STEPS = 4

    /** The post's redstone, sampled every game tick by the post so short pulses are never missed. */
    data class RedstoneSample(val powered: Boolean, val risingEdges: Long)

    class WorkerTick(
        val world: ServerWorld,
        val entity: PokemonEntity,
        val pokemon: Pokemon,
        val tag: TagInstance,
        val origin: BlockPos,
        val owner: GameProfile,
        val navigationBudget: NavigationBudget,
        val redstone: RedstoneSample
    )

    // pacing (cached on WorkerState)
    fun defaultCooldownTicks(tag: TagInstance, state: WorkerState): Long {
        if (state.cachedCooldown < 0) {
            val mastery = WorkMasteryManager.tierFor(state.pokemonId, tag.type).cooldownMultiplier
            state.cachedCooldown = WorkPacing.cooldownTicks(config.workCooldownTicks, tag.augments.speedMultiplier(), mastery)
        }
        return state.cachedCooldown
    }

    fun defaultArrivalDelayTicks(): Long = config.arrivalDelayTicks.toLong()

    fun defaultIdleRetryTicks(): Long = config.idleSearchRetryTicks.toLong()

    fun effectiveRange(tag: TagInstance, state: WorkerState): Int {
        if (state.cachedRange < 0) {
            state.cachedRange = maxOf(ConfigManager.config.getTagConfig(tag.type).range, minimumBaseRange(tag.type)) +
                tag.augments.extraRange() +
                WorkMasteryManager.tierFor(state.pokemonId, tag.type).bonusRange
        }
        return state.cachedRange
    }

    fun effectiveMaxItems(tag: TagInstance, state: WorkerState): Int {
        if (state.cachedMaxItems < 0) {
            state.cachedMaxItems = ConfigManager.config.getTagConfig(tag.type).maxItemsPerTrip + tag.augments.extraItemsPerTrip()
        }
        return state.cachedMaxItems
    }

    fun isTagEnabled(type: TagType): Boolean = ConfigManager.config.getTagConfig(type).enabled

    /** Never loads a chunk. Every block the engine or navigation reads sits behind this. */
    fun isLoaded(world: World, pos: BlockPos): Boolean = ChunkGuard.isLoaded(world, pos)

    /** The worker's carried cargo as a transfer endpoint, creating its record if needed. */
    fun cargoFor(pokemon: Pokemon): ItemEndpoint {
        InventoryManager.getOrCreate(pokemon)
        return Endpoints.cargo(pokemon.uuid)
    }

    private fun minimumBaseRange(type: TagType): Int = when (type) {
        TagType.SENDER, TagType.PULLER, TagType.DISTRIBUTOR, TagType.DROPPER, TagType.VOID -> MIN_LOGISTICS_RANGE
        else -> 1
    }

    // the tick
    /** Runs the worker once. Returns the next deadline it waits on (for the scheduler), or WorkScheduler.NO_WAKE. */
    fun tick(input: WorkerTick): Long {
        val world = input.world
        val now = world.time
        val tag = input.tag
        val state = WorkerSessionManager.getOrCreateState(input.pokemon.uuid)
        val firstRun = state.lastRunTick == Long.MIN_VALUE
        val elapsed = WorkScheduler.elapsedSince(now, state.lastRunTick)
        state.lastRunTick = now
        state.lastSeenTick = now

        if (!isTagEnabled(tag.type)) {
            if (state.phase != WorkerPhase.IDLE) PhaseSupport.releaseClaimAndReset(world, state)
            state.setStatus(WorkerStatusReason.TAG_DISABLED, "status.cobblepalsworld.detail.tag_disabled")
            return WorkScheduler.NO_WAKE
        }
        val behavior = TagBehaviorRegistry.get(tag.type) ?: return WorkScheduler.NO_WAKE
        val ctx = PhaseContext(world, input.entity, input.pokemon, tag, behavior, state, input.origin, input.navigationBudget, input.owner)

        if (enforceWorksiteLeash(ctx)) return wakeHint(state, behavior, tag, now)

        val pulseMode = tag.augments.isRedstoneControlled() && tag.settings.redstoneMode == RedstoneControlMode.PULSE
        if (pulseMode && !firstRun && input.redstone.risingEdges > state.redstoneEdgesSeen) state.pulse.onRisingEdge()
        state.redstoneEdgesSeen = input.redstone.risingEdges
        if (!pulseMode) state.pulse.reset()

        if (!passesRedstoneGate(tag, state, input.redstone.powered)) {
            holdForRedstone(ctx)
            return WorkScheduler.NO_WAKE
        }
        state.targetPos?.let { ClaimManager.touch(it, state.pokemonId, world) }

        if (state.phase == WorkerPhase.IDLE) {
            state.idleTicks = (state.idleTicks.toLong() + elapsed).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (state.idleTicks >= config.ecoTimeoutTicks) state.ecoMode = true
            if (state.ecoMode && state.statusReason == WorkerStatusReason.READY) {
                state.setStatus(WorkerStatusReason.ECO_IDLE, "status.cobblepalsworld.detail.eco_idle")
            }
        }

        if (state.phase == WorkerPhase.ARRIVING) state.targetPos?.let { WorkVisualHandler.lookAt(input.entity, it) }
        if (state.phase != WorkerPhase.IDLE && now >= state.nextAmbientCueTick) {
            WorkVisualHandler.onWorking(world, input.entity, tag.type)
            state.nextAmbientCueTick = now + CUE_INTERVAL_TICKS
        }

        var steps = 0
        do {
            val before = state.phase
            PhaseRegistry.handlerFor(before).tick(ctx)
            steps++
        } while (steps < MAX_PHASE_STEPS && state.phase != before && state.phase != WorkerPhase.IDLE)

        if (pulseMode) state.pulse.afterTick(state.phase == WorkerPhase.IDLE, state.lastPlanMissTick == now)

        if (state.statusReason.kind == WorkerStatusKind.BLOCKED && now >= state.nextBlockedCueTick) {
            WorkVisualHandler.onBlocked(world, input.entity, state.statusReason)
            state.nextBlockedCueTick = now + CUE_INTERVAL_TICKS
        }
        return wakeHint(state, behavior, tag, now)
    }

    private fun wakeHint(state: WorkerState, behavior: TagBehavior, tag: TagInstance, now: Long): Long {
        if (state.ecoMode && state.phase == WorkerPhase.IDLE) return WorkScheduler.NO_WAKE
        val arrivalEnd = if (state.phase == WorkerPhase.ARRIVING) {
            (state.arrivalTick ?: now) + behavior.arrivalDelayTicks(tag, state)
        } else {
            WorkScheduler.NO_WAKE
        }
        return WorkScheduler.earliestAfter(now, state.cooldownUntil, state.nextTargetSearchTick, state.workReadyTick, arrivalEnd)
    }

    private fun passesRedstoneGate(tag: TagInstance, state: WorkerState, powered: Boolean): Boolean {
        if (!tag.augments.isRedstoneControlled()) return true
        return when (tag.settings.redstoneMode) {
            RedstoneControlMode.ALWAYS -> true
            RedstoneControlMode.HIGH -> powered
            RedstoneControlMode.LOW -> !powered
            RedstoneControlMode.NEVER -> false
            RedstoneControlMode.PULSE -> state.pulse.isOpen
        }
    }

    /** Gate closed: the worker stops where it is and keeps its cargo. */
    private fun holdForRedstone(ctx: PhaseContext) {
        val state = ctx.state
        if (state.phase != WorkerPhase.IDLE) PhaseSupport.releaseClaimAndReset(ctx.world, state)
        state.setStatus(WorkerStatusReason.REDSTONE_OFF, "status.cobblepalsworld.detail.redstone_off")
    }

    // lifecycle
    /**
     * The worker stops working for good (released, card pulled, fainted, post broken). Drops runtime
     * state and hands carried cargo back: the worker's post, then [pos], then the ground at [dropAt]
     * (or above [pos]). Cargo is kept, never deleted, when the drop point is not loaded or no world
     * is given; it stays in the save and is returned on a later cleanup.
     */
    fun cleanup(pokemonId: UUID, world: World? = null, pos: BlockPos? = null, dropAt: Vec3d? = null) {
        cleanupRuntimeOnly(pokemonId)
        val serverWorld = world as? ServerWorld ?: return
        if (pos == null) return
        returnCargo(serverWorld, pokemonId, pos, dropAt)
    }

    /** Returns true when the worker carries nothing afterwards. */
    fun returnCargo(world: ServerWorld, pokemonId: UUID, fallbackPos: BlockPos, dropAt: Vec3d? = null): Boolean {
        val inventory = InventoryManager.get(pokemonId) ?: return true
        if (inventory.isEmpty) {
            InventoryManager.remove(pokemonId)
            return true
        }
        val dimensionId = world.registryKey.value.toString()
        val post = TagAssignmentManager.getView(pokemonId)?.controllerBinding
            ?.takeIf { it.dimensionId == dimensionId }?.pos?.toImmutable()
        val drop = dropAt ?: Vec3d(fallbackPos.x + 0.5, fallbackPos.y + 1.0, fallbackPos.z + 0.5)
        if (!Endpoints.isLoaded(world, BlockPos.ofFloored(drop))) return false
        CargoRecovery.returnOrDrop(world, inventory, post, fallbackPos.toImmutable(), drop)
        InventoryManager.remove(pokemonId)
        CobblePalsSaveData.markDirty(world)
        return true
    }

    fun cleanupRuntimeOnly(pokemonId: UUID) {
        ClaimManager.releaseAll(pokemonId)
        WorkerSessionManager.removeState(pokemonId)
        TagBehaviorRegistry.all().forEach { it.onWorkerCleanup(pokemonId) }
    }

    fun pruneStaleRuntime(currentTime: Long, staleAfterTicks: Long) {
        val stalePokemonIds = WorkerSessionManager.pruneStaleRuntime(currentTime, staleAfterTicks)
        stalePokemonIds.forEach(::cleanupRuntimeOnly)
        ClaimManager.pruneStale(currentTime, staleAfterTicks)
    }

    fun resetRuntimeState() {
        WorkerSessionManager.clearStates()
        ClaimManager.clear()
        WorkerNavigationManager.clearFailureCache()
        CrewRosterCache.clear()
        ServerScaleRuntime.clearPostRuntimes()
        TagBehaviorRegistry.all().forEach { it.onRuntimeReset() }
    }

    // leash
    private fun enforceWorksiteLeash(ctx: PhaseContext): Boolean {
        val state = ctx.state
        val world = ctx.world
        val range = effectiveRange(ctx.tag, state)
        val retry = minOf(ctx.behavior.idleRetryTicks(ctx.tag, state), 40L)
        val activeTarget = state.targetPos

        if (activeTarget != null && !PhaseSupport.isWithinWorkRange(ctx.origin, activeTarget, range)) {
            PhaseSupport.abandon(world, state, retry, WorkerStatusReason.PATHING_STALLED, "status.cobblepalsworld.detail.pathing_cleared_out_of_range")
            return guideBackToWorksite(ctx, range)
        }

        if (!isEntityWithinLeash(ctx.entity, ctx.origin, range)) {
            PhaseSupport.abandon(world, state, retry, WorkerStatusReason.PATHING_STALLED, "status.cobblepalsworld.detail.pathing_returned_to_post")
            recallToWorksite(ctx)
            return true
        }
        return false
    }

    private fun guideBackToWorksite(ctx: PhaseContext, range: Int): Boolean {
        if (!isEntityWithinLeash(ctx.entity, ctx.origin, range)) {
            recallToWorksite(ctx)
            return true
        }
        val attempt = NavigationHelper.navigateTo(ctx.entity, ctx.origin, ctx.state, ctx.navigationBudget, MovementPurpose.RETURN_HOME)
        if (attempt == NavigationAttempt.UNREACHABLE) {
            recallToWorksite(ctx)
        } else {
            ctx.state.setStatus(WorkerStatusReason.PATHING_STALLED, "status.cobblepalsworld.detail.pathing_rejecting_distant")
        }
        return true
    }

    private fun recallToWorksite(ctx: PhaseContext) {
        val entity = ctx.entity
        val home = SafePositionResolver.standNear(entity.world, ctx.origin, ctx.origin) ?: ctx.origin.up()
        NavigationHelper.stopNavigation(entity, ctx.state)
        entity.teleport(home.x + 0.5, home.y.toDouble(), home.z + 0.5, false)
        entity.setVelocity(0.0, 0.0, 0.0)
    }

    private fun isEntityWithinLeash(entity: PokemonEntity, origin: BlockPos, range: Int): Boolean {
        val leash = maxOf(range + ENTITY_LEASH_PADDING_BLOCKS, MIN_ENTITY_LEASH_BLOCKS).toDouble()
        val dx = entity.x - (origin.x + 0.5)
        val dz = entity.z - (origin.z + 0.5)
        val dy = entity.y - origin.y
        return dx * dx + dz * dz <= leash * leash && abs(dy) <= maxOf(leash, 24.0)
    }
}
