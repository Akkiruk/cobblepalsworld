package com.cobblepalsworld.router

import com.cobblemon.mod.common.entity.PoseType
import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblemon.mod.common.pokemon.Pokemon
import com.cobblepalsworld.CobblePalsWorld
import com.cobblepalsworld.assignment.AssignmentChange
import com.cobblepalsworld.assignment.AssignmentDecision
import com.cobblepalsworld.assignment.CandidateSelector
import com.cobblepalsworld.assignment.CardIdentity
import com.cobblepalsworld.assignment.TagAssignmentManager
import com.cobblepalsworld.assignment.WorkerAssignmentMode
import com.cobblepalsworld.augment.AugmentSet
import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.behavior.state.WorkerPhase
import com.cobblepalsworld.behavior.state.WorkerStatusKind
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.crew.CommandPostCrewLifecycle
import com.cobblepalsworld.crew.CommandPostCrewManager
import com.cobblepalsworld.crew.CommandPostCrewMember
import com.cobblepalsworld.crew.CrewRosterCache
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.McItemKey
import com.cobblepalsworld.mastery.WorkMasteryManager
import com.cobblepalsworld.networking.CobblePalsNetworking
import com.cobblepalsworld.networking.packets.WorkerVisualSnapshot
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.runtime.ActiveWorker
import com.cobblepalsworld.runtime.CachedCard
import com.cobblepalsworld.runtime.IdleCrewMember
import com.cobblepalsworld.runtime.PostRuntime
import com.cobblepalsworld.runtime.ServerScaleRuntime
import com.cobblepalsworld.runtime.WorkScheduler
import com.cobblepalsworld.session.WorkerSessionManager
import com.cobblepalsworld.tag.TagItem
import net.minecraft.block.BlockState
import net.minecraft.component.DataComponentTypes
import net.minecraft.registry.Registries
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import java.util.UUID

/**
 * The Command Post loop, called every game tick by the block entity.
 *
 * Dispatch (every WorkScheduler.DISPATCH_INTERVAL_TICKS, or at once after a card slot changes): parse
 * the cards (cached per slot), resolve the crew (cached, no per-tick storage scans), pick a worker per
 * card, and settle assignments by card identity. Worker pass (every tick, cheap): run each staffed
 * worker whose own schedule is due.
 */
object RouterExecutionEngine {
    private val general get() = ConfigManager.config.general

    fun tick(world: ServerWorld, pos: BlockPos, @Suppress("UNUSED_PARAMETER") blockState: BlockState, router: RouterBlockEntity) {
        CobblePalsSaveData.ensureLoaded(world)
        ServerScaleRuntime.beforeWorksiteTick(world)
        val now = world.time
        val runtime = ServerScaleRuntime.postRuntime(world, pos)
        runtime.lastTick = now
        runtime.samplePower(world.isReceivingRedstonePower(pos))

        if (router.cooldownTicks > 0) router.cooldownTicks -= 1
        if (router.cooldownTicks <= 0) {
            runtime.playersNear = ServerScaleRuntime.nearbyWorksitePlayers(world, pos).isNotEmpty()
            try {
                dispatch(world, pos.toImmutable(), router, runtime, now)
            } catch (e: Exception) {
                CobblePalsWorld.LOGGER.error("Command Post dispatch failed at {}", pos.toShortString(), e)
                runtime.workers = emptyList()
            }
            router.cooldownTicks = WorkScheduler.dispatchInterval(runtime.playersNear, general.distantTickMultiplier).toInt()
        }
        if (runtime.workers.isNotEmpty()) tickWorkers(world, pos.toImmutable(), router, runtime, now)
    }

    // dispatch
    private fun dispatch(world: ServerWorld, pos: BlockPos, router: RouterBlockEntity, runtime: PostRuntime, now: Long) {
        val dimensionId = world.registryKey.value.toString()
        var changed = false
        val members = CommandPostCrewManager.findMembers(dimensionId, pos)
        if (members.isEmpty()) {
            if (releaseControlledWorkers(world, router, pos, TagAssignmentManager.findControlledBy(dimensionId, pos))) changed = true
            router.clearAssignedWorkers()
            router.updateStatus(false, 0, 0, 0)
            router.updatePowered(false)
            runtime.workers = emptyList()
            runtime.idleCrew = emptyList()
            if (changed) CobblePalsSaveData.markDirty(world)
            return
        }

        val roster = resolveRoster(world, router, pos, members, now)
        if (roster.pruned) changed = true
        val augments = router.installedAugments()
        val cards = arrayOfNulls<CachedCard>(RouterBlockEntity.MODULE_SLOT_COUNT)
        for (slot in 0 until RouterBlockEntity.MODULE_SLOT_COUNT) {
            val card = cardFor(world, router, runtime, slot, augments) ?: continue
            if (ConfigManager.config.getTagConfig(card.tag.type).enabled) cards[slot] = card
        }

        val candidates = roster.workers.map { worker ->
            val profile = TagAssignmentManager.getProfile(worker.pokemonId)
            val binding = TagAssignmentManager.getControllerBinding(worker.pokemonId)
            CandidateSelector.Candidate(
                id = worker.pokemonId,
                mode = profile.mode,
                allowFallback = profile.allowFallback,
                // A Pokemon still holding a manual card is never drafted, so the card is not overwritten.
                eligible = if (binding == null) !TagAssignmentManager.has(worker.pokemonId)
                else binding.dimensionId == dimensionId && binding.pos == pos
            )
        }
        val result = CandidateSelector.dispatch(
            slotCount = RouterBlockEntity.MODULE_SLOT_COUNT,
            hasCard = { cards[it] != null },
            roster = candidates,
            current = router::assignedWorker,
            cap = general.maxWorkersPerPasture,
            startIndex = router.dispatchCursorStart(candidates.size),
            mastery = { id, slot -> cards[slot]?.let { WorkMasteryManager.tierFor(id, it.tag.type).ordinal } ?: 0 }
        )
        repeat(result.cursorAdvances) { router.advanceDispatchCursor(candidates.size) }

        val byId = roster.workers.associateBy { it.pokemonId }
        val active = ArrayList<ActiveWorker>(result.assignments.size)
        for (slot in 0 until RouterBlockEntity.MODULE_SLOT_COUNT) {
            val card = cards[slot]
            val chosen = result.assignments[slot]
            if (router.assignedWorker(slot) != chosen) {
                router.setAssignedWorker(slot, chosen)
                changed = true
            }
            if (card == null) continue
            val worker = chosen?.let(byId::get) ?: continue
            if (ensureAssignment(world, pos, worker.pokemonId, card)) changed = true
            active += ActiveWorker(slot, worker.pokemonId, worker.pokemon, card.tag, worker.owner)
        }

        val activeIds = active.mapTo(HashSet()) { it.pokemonId }
        val released = TagAssignmentManager.findControlledBy(dimensionId, pos) - activeIds
        if (releaseControlledWorkers(world, router, pos, released)) changed = true

        runtime.workers = active
        runtime.idleCrew = roster.workers.filter { it.pokemonId !in activeIds }.map { IdleCrewMember(it.pokemonId, it.pokemon) }
        markIdleCrew(runtime.idleCrew, result.capLimited, now)
        router.updateStatus(true, members.size, active.size, countActive(active))
        if (changed) CobblePalsSaveData.markDirty(world)
    }

    private class RosterEntry(val pokemonId: UUID, val pokemon: Pokemon, val owner: com.mojang.authlib.GameProfile)
    private class Roster(val workers: List<RosterEntry>, val pruned: Boolean)

    private fun resolveRoster(world: ServerWorld, router: RouterBlockEntity, pos: BlockPos, members: List<CommandPostCrewMember>, now: Long): Roster {
        val fallbackOwner = router.ownerUuid()
        var pruned = false
        val workers = members.mapNotNull { member ->
            val pokemon = when (val lookup = CrewRosterCache.resolve(world, member, fallbackOwner, now)) {
                is CrewRosterCache.Lookup.Found -> lookup.pokemon
                CrewRosterCache.Lookup.Pending -> return@mapNotNull null
                CrewRosterCache.Lookup.Gone -> {
                    if (CommandPostCrewLifecycle.pruneVanishedMember(world, pos, member)) pruned = true
                    return@mapNotNull null
                }
            }
            if (pokemon.isFainted()) return@mapNotNull null
            val entity = CommandPostCrewLifecycle.ensureEntity(world, pos, pokemon) ?: return@mapNotNull null
            if (entity.dataTracker.get(PokemonEntity.POSE_TYPE) == PoseType.SLEEP) return@mapNotNull null
            val owner = CrewRosterCache.ownerProfile(world.server, CrewRosterCache.ownerOf(member, fallbackOwner))
            RosterEntry(member.pokemonId, pokemon, owner)
        }
        return Roster(workers, pruned)
    }

    /** Parsed card for [slot], reused while the stack and its custom data are the same objects. */
    private fun cardFor(world: ServerWorld, router: RouterBlockEntity, runtime: PostRuntime, slot: Int, augments: AugmentSet): CachedCard? {
        val stack = router.getStack(RouterBlockEntity.MODULE_SLOT_START + slot)
        if (stack.isEmpty || stack.item !is TagItem) {
            runtime.cards[slot] = null
            return null
        }
        val data = stack.get(DataComponentTypes.CUSTOM_DATA)
        runtime.cards[slot]?.let { cached ->
            if (cached.stack === stack && cached.data === data && cached.augments == augments) return cached
        }
        val tag = router.tagInModuleSlot(slot, world.registryManager, augments)
            ?.forDimension(world.registryKey.value.toString())
        if (tag == null) {
            runtime.cards[slot] = null
            return null
        }
        // Reading the card may normalize the slot or stamp its data version: cache what is there now.
        val current = router.getStack(RouterBlockEntity.MODULE_SLOT_START + slot)
        val currentData = current.get(DataComponentTypes.CUSTOM_DATA)
        val trackingId = TagItem.getTrackingId(current)
        val identity = CardIdentity(
            typeId = tag.type.id,
            trackingId = trackingId,
            revision = TagItem.getRevision(current),
            untrackedData = if (trackingId == null) currentData else null
        )
        return CachedCard(current, currentData, augments, tag, identity).also { runtime.cards[slot] = it }
    }

    /** Settles [pokemonId]'s assignment to [card] by card identity. Returns true if anything changed. */
    private fun ensureAssignment(world: ServerWorld, pos: BlockPos, pokemonId: UUID, card: CachedCard): Boolean {
        val dimensionId = world.registryKey.value.toString()
        val existing = TagAssignmentManager.getView(pokemonId)
        val sameBinding = existing?.controllerBinding?.let { it.dimensionId == dimensionId && it.pos == pos } == true &&
            existing.worksiteBinding?.let { it.dimensionId == dimensionId && it.pos == pos } == true
        val change = AssignmentDecision.decide(
            hasExisting = existing != null,
            existingTypeId = existing?.tag?.type?.id,
            existingIdentity = TagAssignmentManager.getCardIdentity(pokemonId),
            incoming = card.identity,
            sameBinding = sameBinding,
            sameAugments = existing?.tag?.augments == card.tag.augments
        )
        when (change) {
            AssignmentChange.UNCHANGED -> return false
            AssignmentChange.RESET -> TagExecutionEngine.cleanup(pokemonId, world, pos)
            AssignmentChange.REFRESH, AssignmentChange.ADOPT -> WorkerSessionManager.getState(pokemonId)?.invalidateCache()
            AssignmentChange.NEW -> Unit
        }
        TagAssignmentManager.assignFromController(pokemonId, card.tag, dimensionId, pos, card.identity)
        TagAssignmentManager.associateWithWorksite(pokemonId, dimensionId, pos)
        return true
    }

    private fun releaseControlledWorkers(world: ServerWorld, router: RouterBlockEntity, pos: BlockPos, pokemonIds: Set<UUID>): Boolean {
        if (pokemonIds.isEmpty()) return false
        val dimensionId = world.registryKey.value.toString()
        var changed = false
        pokemonIds.forEach { pokemonId ->
            TagExecutionEngine.cleanup(pokemonId, world, pos)
            if (TagAssignmentManager.removeIfControlledBy(pokemonId, dimensionId, router.pos) != null) changed = true
        }
        return changed
    }

    private fun markIdleCrew(idle: List<IdleCrewMember>, capLimited: Boolean, now: Long) {
        idle.forEach { member ->
            val state = WorkerSessionManager.getOrCreateState(member.pokemonId)
            state.lastSeenTick = now
            if (state.phase != WorkerPhase.IDLE) return@forEach
            val profile = TagAssignmentManager.getProfile(member.pokemonId)
            when {
                profile.mode == WorkerAssignmentMode.RESERVED ->
                    state.setStatus(WorkerStatusReason.RESERVED_DUTY, "status.cobblepalsworld.detail.reserved_duty")
                !profile.allowFallback ->
                    state.setStatus(WorkerStatusReason.ROLE_LOCKED, "status.cobblepalsworld.detail.role_locked")
                capLimited ->
                    state.setStatus(WorkerStatusReason.WORKER_CAP, "status.cobblepalsworld.detail.worker_cap")
                else ->
                    state.setStatus(WorkerStatusReason.READY, "status.cobblepalsworld.detail.awaiting_role")
            }
        }
    }

    // worker pass
    private fun tickWorkers(world: ServerWorld, pos: BlockPos, router: RouterBlockEntity, runtime: PostRuntime, now: Long) {
        var budget: com.cobblepalsworld.navigation.NavigationBudget? = null
        var ticked = false
        val redstone = TagExecutionEngine.RedstoneSample(runtime.powered, runtime.risingEdges)

        for (worker in runtime.workers) {
            val state = WorkerSessionManager.getOrCreateState(worker.pokemonId)
            if (now < state.nextRunTick) continue
            val baseInterval = WorkScheduler.workerInterval(
                general.tickInterval, runtime.playersNear, general.distantTickMultiplier, eco = false, ecoMultiplier = 1
            )
            val entity = worker.pokemon.entity
            if (entity == null || entity.isRemoved || entity.world !== world || worker.pokemon.isFainted()) {
                // Re-sent or released by the next dispatch.
                state.nextRunTick = now + baseInterval
                continue
            }
            val navigation = budget ?: ServerScaleRuntime.navigationBudget(world, general.maxPathStartsPerPastureTick).also { budget = it }
            val wake = try {
                TagExecutionEngine.tick(
                    TagExecutionEngine.WorkerTick(world, entity, worker.pokemon, worker.tag, pos, worker.owner, navigation, redstone)
                )
            } catch (e: Exception) {
                CobblePalsWorld.LOGGER.error("Error ticking Command Post worker {}", worker.pokemonId, e)
                WorkScheduler.NO_WAKE
            }
            val interval = WorkScheduler.workerInterval(
                general.tickInterval, runtime.playersNear, general.distantTickMultiplier, state.ecoMode, general.ecoTickMultiplier
            )
            state.nextRunTick = WorkScheduler.nextRun(now, interval, wake)
            ticked = true
        }
        if (!ticked) return

        val activeCount = countActive(runtime.workers)
        router.updateStatus(true, CommandPostCrewManager.countAt(world.registryKey.value.toString(), pos), runtime.workers.size, activeCount)
        router.updatePowered(activeCount > 0)
        sendVisuals(world, pos, runtime)
    }

    private fun countActive(workers: List<ActiveWorker>): Int = workers.count { worker ->
        WorkerSessionManager.getState(worker.pokemonId)?.phase?.let { it != WorkerPhase.IDLE } == true
    }

    private fun sendVisuals(world: ServerWorld, pos: BlockPos, runtime: PostRuntime) {
        val players = ServerScaleRuntime.nearbyWorksitePlayers(world, pos)
        if (players.isEmpty()) return
        val visuals = ArrayList<WorkerVisualSnapshot>()
        runtime.workers.forEach { w -> w.pokemon.entity?.let { e -> buildWorkerVisual(e, w.pokemonId)?.let(visuals::add) } }
        runtime.idleCrew.forEach { m -> m.pokemon.entity?.let { e -> buildWorkerVisual(e, m.pokemonId)?.let(visuals::add) } }
        if (ServerScaleRuntime.shouldSendWorksiteVisuals(world, pos, visuals)) {
            CobblePalsNetworking.sendWorkerVisuals(players, pos, visuals)
        }
    }

    private fun buildWorkerVisual(entity: PokemonEntity, pokemonId: UUID): WorkerVisualSnapshot? {
        val assignmentView = TagAssignmentManager.getView(pokemonId) ?: return null
        val state = WorkerSessionManager.getState(pokemonId)

        var primaryCarriedItemId: String? = null
        var carriedItemCount = 0
        for (view in Endpoints.cargo(pokemonId).contents()) {
            carriedItemCount += view.amount
            if (primaryCarriedItemId == null) {
                (view.key as? McItemKey)?.let { primaryCarriedItemId = Registries.ITEM.getId(it.item).toString() }
            }
        }

        val phase = state?.phase ?: WorkerPhase.IDLE
        val statusKind = state?.statusReason?.kind
        if (phase == WorkerPhase.IDLE && primaryCarriedItemId == null && statusKind != WorkerStatusKind.BLOCKED && statusKind != WorkerStatusKind.STANDBY) {
            return null
        }

        return WorkerVisualSnapshot(
            entityId = entity.id,
            tagTypeId = assignmentView.tag.type.id,
            phaseOrdinal = phase.ordinal,
            statusReasonOrdinal = state?.statusReason?.ordinal ?: WorkerStatusReason.READY.ordinal,
            primaryCarriedItemId = primaryCarriedItemId,
            carriedItemCount = carriedItemCount
        )
    }
}
