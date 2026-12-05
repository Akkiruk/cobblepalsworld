package com.cobblepalsworld.behavior.state

import com.cobblepalsworld.logistics.core.TripPlan
import net.minecraft.util.math.BlockPos
import java.util.UUID

class WorkerState(val pokemonId: UUID) {
    var phase: WorkerPhase = WorkerPhase.IDLE
    var statusReason: WorkerStatusReason = WorkerStatusReason.READY
    var statusDetail: String = ""
    /** Why the last plan found nothing, when the role can say better than "nothing in range". */
    var idleDetail: String? = null
    var targetPos: BlockPos? = null
    var cooldownUntil: Long = 0L
    var arrivalTick: Long? = null
    var lastPathfindTick: Long = 0L
    var lastSeenTick: Long = 0L
    var nextTargetSearchTick: Long = 0L

    /** The planned trip, positioned at the leg being walked to or worked. Null between trips. */
    var trip: TripPlan? = null
    /** A leg that answered Retry is not acted on again before this tick. */
    var workReadyTick: Long = 0L

    // WorkScheduler
    /** Game tick at which the Command Post runs this worker next. */
    var nextRunTick: Long = 0L
    /** Game tick of this worker's previous run, for real elapsed-time accounting. */
    var lastRunTick: Long = Long.MIN_VALUE
    /** Tick on which the last plan call came back empty (PULSE uses it). */
    var lastPlanMissTick: Long = Long.MIN_VALUE
    var nextAmbientCueTick: Long = 0L
    var nextBlockedCueTick: Long = 0L

    var navigationDestination: BlockPos? = null
    var navigationTravelTarget: BlockPos? = null
    var navigationPurpose: String = ""
    var navigationStartedTick: Long = 0L
    var navigationLastProgressTick: Long = 0L
    var navigationLastX: Double = Double.NaN
    var navigationLastY: Double = Double.NaN
    var navigationLastZ: Double = Double.NaN
    var navigationRecoveryStage: Int = 0
    var navigationRecoveryCooldownUntil: Long = 0L
    var navigationFailedAttempts: Int = 0

    // eco mode: idle workers run on a stretched interval
    /** Game ticks spent idle since this worker last did useful work. Reset on any successful action. */
    var idleTicks: Int = 0
    /** When true, the scheduler stretches this worker's interval by ecoTickMultiplier. */
    var ecoMode: Boolean = false

    // recomputed when the tag's augments change, -1 = not cached
    var cachedCooldown: Long = -1L
    var cachedRange: Int = -1
    var cachedMaxItems: Int = -1

    // so big scans like harvest boxes pick up where they left off
    var searchCursor: Int = 0

    /** How many of the post's rising redstone edges this worker has already seen. */
    var redstoneEdgesSeen: Long = 0L
    /** PULSE mode: one full job per rising edge. */
    val pulse: PulseLatch = PulseLatch()

    fun reset() {
        phase = WorkerPhase.IDLE
        statusReason = WorkerStatusReason.READY
        statusDetail = ""
        targetPos = null
        arrivalTick = null
        trip = null
        workReadyTick = 0L
        nextTargetSearchTick = 0L
        idleTicks = 0
        ecoMode = false
        resetNavigationSession()
    }

    fun markDidWork() {
        idleTicks = 0
        ecoMode = false
    }

    fun setStatus(reason: WorkerStatusReason, detail: String = "") {
        statusReason = reason
        statusDetail = detail
    }

    fun invalidateCache() {
        cachedCooldown = -1L
        cachedRange = -1
        cachedMaxItems = -1
    }

    fun resetNavigationSession() {
        navigationDestination = null
        navigationTravelTarget = null
        navigationPurpose = ""
        navigationStartedTick = 0L
        navigationLastProgressTick = 0L
        navigationLastX = Double.NaN
        navigationLastY = Double.NaN
        navigationLastZ = Double.NaN
        navigationRecoveryStage = 0
        navigationRecoveryCooldownUntil = 0L
        navigationFailedAttempts = 0
    }
}
