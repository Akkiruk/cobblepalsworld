package com.cobblepalsworld.behavior.behaviors.logistics

import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.ItemView
import com.cobblepalsworld.logistics.core.Mode
import com.cobblepalsworld.logistics.core.OverflowSink
import com.cobblepalsworld.logistics.core.Pos
import com.cobblepalsworld.logistics.core.Transfers
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.core.TripPlan.Leg
import com.cobblepalsworld.logistics.core.VoidEndpoint
import com.cobblepalsworld.tag.TargetStrategy
import java.util.UUID
import kotlin.random.Random

/*
 * Decision logic of the five logistics roles, free of Minecraft types so it runs on a bare JVM.
 * The role objects (SenderBehavior and the rest) only build a RoleInput from the world and hand
 * the answer to the engine.
 *
 * Leg meaning is fixed per role, so a leg never has to be guessed from what sits at its position:
 *   Load(p)   take from storage at p into cargo
 *   Unload(p) put cargo into storage at p; Unload(post) is always "bring cargo home"
 *   Act(p)    Dropper drops at p, Void deletes from the post
 *
 * Every move goes through Transfers. A role only sets out when at least one item can finish the
 * trip (Transfers.canMoveAny), and anything left in cargo is brought back to the post on the next
 * plan, never deleted and never dropped.
 */

typealias KeyFilter = (ItemKey) -> Boolean

val ACCEPT_ALL: KeyFilter = { true }

/** How a role reaches storage. Each call looks the endpoint up fresh; null = unloaded or no storage. */
interface LogisticsAccess {
    fun source(pos: Pos): ItemEndpoint?
    fun destination(pos: Pos): ItemEndpoint?
    /** A drop point at [pos] that turns inserts into item entities, refusing past its cap. */
    fun dropPoint(pos: Pos): ItemEndpoint?
    fun voidSink(): ItemEndpoint = VoidEndpoint
    /** Last resort for a refund neither end takes back. Must never refuse. */
    val overflow: OverflowSink
}

/** Everything a role decision needs. [budget] is the per-trip item limit (effectiveMaxItems). */
class RoleInput(
    val worker: UUID,
    val post: Pos,
    val cargo: ItemEndpoint,
    val access: LogisticsAccess,
    val filter: KeyFilter,
    val budget: Int
)

internal fun ItemEndpoint.holdsNothing(): Boolean = contents().none { it.amount > 0 }

internal fun ItemEndpoint.holdsAny(filter: KeyFilter): Boolean = contents().any { it.amount > 0 && filter(it.key) }

/** Shared legs: bring cargo home. */
object CargoReturn {
    /** Plan to bring leftover cargo to the post, or null if there is none or the post cannot take any. */
    fun plan(input: RoleInput): TripPlan? {
        if (input.cargo.holdsNothing()) return null
        val post = input.access.destination(input.post) ?: return null
        return if (Transfers.canMoveAny(input.cargo, post, ACCEPT_ALL)) TripPlan.of(Leg.Unload(input.post)) else null
    }

    /** Unload everything at the post. [didWork] marks a delivery that counts as the role's job. */
    fun act(input: RoleInput, didWork: Boolean): WorkResult {
        val post = input.access.destination(input.post) ?: return WorkResult.Blocked
        val result = Transfers.move(input.cargo, post, Int.MAX_VALUE, ACCEPT_ALL, input.access.overflow)
        // Whatever the post refused stays in cargo; the next plan tries again.
        return if (result.didMove) WorkResult.Done(didWork) else WorkResult.Blocked
    }
}

/** Shared leg: load from a source into cargo, then continue the trip. */
internal fun loadLeg(input: RoleInput, from: Pos, filter: KeyFilter): WorkResult {
    val source = input.access.source(from) ?: return WorkResult.Done(false)
    val result = Transfers.move(source, input.cargo, input.budget, filter, input.access.overflow)
    return if (result.didMove) WorkResult.NextLeg else WorkResult.Done(false)
}

/** Sender: post to bound storage. */
object SenderLogic {
    fun plan(input: RoleInput, bound: Pos?): TripPlan? {
        if (bound == null || bound == input.post) return CargoReturn.plan(input)
        if (!input.cargo.holdsNothing()) {
            val dest = input.access.destination(bound)
            if (dest != null && Transfers.canMoveAny(input.cargo, dest, input.filter)) return TripPlan.of(Leg.Unload(bound))
            // Filter changed mid-trip, or the target filled up: take it home.
            return CargoReturn.plan(input)
        }
        val source = input.access.source(input.post) ?: return null
        val dest = input.access.destination(bound) ?: return null
        return if (Transfers.canMoveAny(source, dest, input.filter)) TripPlan.of(Leg.Load(input.post), Leg.Unload(bound)) else null
    }

    fun act(input: RoleInput, bound: Pos?, leg: Leg): WorkResult = when {
        leg is Leg.Load && leg.pos == input.post -> loadLeg(input, input.post, input.filter)
        leg is Leg.Unload && leg.pos == input.post -> CargoReturn.act(input, didWork = false)
        leg is Leg.Unload && leg.pos == bound -> {
            val dest = input.access.destination(bound)
            if (dest == null) {
                WorkResult.Blocked
            } else {
                val result = Transfers.move(input.cargo, dest, Int.MAX_VALUE, input.filter, input.access.overflow)
                if (result.didMove) WorkResult.Done(true) else WorkResult.Blocked
            }
        }
        else -> WorkResult.Done(false)
    }
}

/** Puller: bound storage to post. Holds when the post is full and leaves the source alone. */
object PullerLogic {
    fun plan(input: RoleInput, bound: Pos?): TripPlan? {
        if (!input.cargo.holdsNothing()) return CargoReturn.plan(input)
        if (bound == null || bound == input.post) return null
        val source = input.access.source(bound) ?: return null
        val post = input.access.destination(input.post) ?: return null
        return if (Transfers.canMoveAny(source, post, input.filter)) TripPlan.of(Leg.Load(bound), Leg.Unload(input.post)) else null
    }

    fun act(input: RoleInput, bound: Pos?, leg: Leg): WorkResult = when {
        leg is Leg.Load && leg.pos == bound -> loadLeg(input, bound, input.filter)
        leg is Leg.Unload && leg.pos == input.post -> CargoReturn.act(input, didWork = true)
        else -> WorkResult.Done(false)
    }
}

/** Void: deletes matching items straight out of the post. One leg, at the post. */
object VoidLogic {
    fun plan(input: RoleInput): TripPlan? {
        if (!input.cargo.holdsNothing()) return CargoReturn.plan(input)
        val source = input.access.source(input.post) ?: return null
        return if (Transfers.canMoveAny(source, input.access.voidSink(), input.filter)) TripPlan.of(Leg.Act(input.post)) else null
    }

    fun act(input: RoleInput, leg: Leg): WorkResult = when {
        leg is Leg.Act && leg.pos == input.post -> {
            val source = input.access.source(input.post)
            if (source == null) {
                WorkResult.Done(false)
            } else {
                val result = Transfers.move(source, input.access.voidSink(), input.budget, input.filter, input.access.overflow)
                WorkResult.Done(result.didMove)
            }
        }
        leg is Leg.Unload && leg.pos == input.post -> CargoReturn.act(input, didWork = false)
        else -> WorkResult.Done(false)
    }
}

/** Dropper: post to item entities at the drop point (the bound block, or the post when unbound). */
object DropperLogic {
    fun dropPos(input: RoleInput, bound: Pos?): Pos = bound ?: input.post

    fun plan(input: RoleInput, bound: Pos?): TripPlan? {
        val at = dropPos(input, bound)
        if (!input.cargo.holdsNothing()) {
            val drop = input.access.dropPoint(at)
            if (drop != null && Transfers.canMoveAny(input.cargo, drop, input.filter)) return TripPlan.of(Leg.Act(at))
            if (input.cargo.holdsAny(input.filter) && drop != null) return null // drop point crowded: wait
            return CargoReturn.plan(input)
        }
        val source = input.access.source(input.post) ?: return null
        val drop = input.access.dropPoint(at) ?: return null
        return if (Transfers.canMoveAny(source, drop, input.filter)) TripPlan.of(Leg.Load(input.post), Leg.Act(at)) else null
    }

    fun act(input: RoleInput, bound: Pos?, leg: Leg): WorkResult {
        val at = dropPos(input, bound)
        return when {
            leg is Leg.Load && leg.pos == input.post -> loadLeg(input, input.post, input.filter)
            leg is Leg.Act && leg.pos == at -> {
                val drop = input.access.dropPoint(at)
                if (drop == null) {
                    WorkResult.Blocked
                } else {
                    val result = Transfers.move(input.cargo, drop, Int.MAX_VALUE, input.filter, input.access.overflow)
                    if (result.didMove) WorkResult.Done(true) else WorkResult.Blocked
                }
            }
            leg is Leg.Unload && leg.pos == input.post -> CargoReturn.act(input, didWork = false)
            else -> WorkResult.Done(false)
        }
    }
}

/**
 * A drop point that refuses once [cap] item entities sit there. Pure: the world side supplies
 * the current entity count and the spawn. Inserts are split into legal stacks, one entity each.
 */
abstract class CappedDropPoint(private val cap: Int) : ItemEndpoint {
    private var spawnedThisBatch = 0
    private val existing: Int by lazy { countEntities() }

    protected abstract fun countEntities(): Int
    /** Spawns one entity holding [amount] of [key]; amount is at most key.maxStackSize. */
    protected abstract fun spawn(key: ItemKey, amount: Int)
    protected open fun canDrop(key: ItemKey): Boolean = true

    private fun freeEntities(): Int = (cap - existing - spawnedThisBatch).coerceAtLeast(0)

    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0 || !isValid() || !canDrop(key)) return 0
        val stack = key.maxStackSize.coerceAtLeast(1)
        val room = freeEntities().toLong() * stack
        val take = minOf(amount.toLong(), room).toInt()
        if (take <= 0 || mode == Mode.SIMULATE) return take
        var left = take
        while (left > 0) {
            val n = minOf(left, stack)
            spawn(key, n)
            spawnedThisBatch++
            left -= n
        }
        return take
    }

    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int = 0
    override fun contents(): List<ItemView> = emptyList()
}

/**
 * Distributor: post to an explicit target list (no range scan), in the card's strategy order,
 * skipping targets that cannot take anything. Round-robin rotates the starting target after every
 * trip; nearest and furthest sort by distance from the post. With a regulator amount, each
 * target is only topped up to that many of each item.
 */
class DistributorLogic(private val random: Random = Random.Default) {
    private val cursors = HashMap<UUID, Int>()
    private val trips = HashMap<UUID, Trip>()

    private class Trip(val targets: List<Pos>, var moved: Boolean = false)

    class Settings(
        val targets: List<Pos>,
        val strategy: TargetStrategy,
        val regulateTo: Int?,
        val terminateAfterSuccess: Boolean
    )

    fun forget(worker: UUID) {
        cursors.remove(worker)
        trips.remove(worker)
    }

    fun reset() {
        cursors.clear()
        trips.clear()
    }

    private fun candidates(input: RoleInput, settings: Settings): List<Pos> =
        settings.targets.filter { it != input.post }.distinct()

    fun order(input: RoleInput, settings: Settings): List<Pos> {
        val targets = candidates(input, settings)
        if (targets.isEmpty()) return targets
        return when (settings.strategy) {
            TargetStrategy.ROUND_ROBIN -> {
                val start = Math.floorMod(cursors[input.worker] ?: 0, targets.size)
                targets.drop(start) + targets.take(start)
            }
            TargetStrategy.NEAREST_FIRST -> targets.sortedBy { distSq(it, input.post) }
            TargetStrategy.FURTHEST_FIRST -> targets.sortedByDescending { distSq(it, input.post) }
            TargetStrategy.RANDOM -> targets.shuffled(random)
        }
    }

    fun plan(input: RoleInput, settings: Settings): TripPlan? {
        val carrying = !input.cargo.holdsNothing()
        val from = if (carrying) input.cargo else input.access.source(input.post) ?: return null
        if (carrying && !input.cargo.holdsAny(input.filter)) return CargoReturn.plan(input)

        var accepting = order(input, settings).filter { pos ->
            val dest = input.access.destination(pos) ?: return@filter false
            canAccept(from, dest, settings.regulateTo, input.filter)
        }
        if (settings.terminateAfterSuccess) accepting = accepting.take(1)
        if (accepting.isEmpty()) {
            trips.remove(input.worker)
            return if (carrying) CargoReturn.plan(input) else null
        }
        trips[input.worker] = Trip(accepting)
        val unloads = accepting.map { Leg.Unload(it) }
        return if (carrying) TripPlan(unloads) else TripPlan(listOf(Leg.Load(input.post)) + unloads)
    }

    fun act(input: RoleInput, settings: Settings, leg: Leg): WorkResult {
        if (leg is Leg.Load && leg.pos == input.post) return loadLeg(input, input.post, input.filter)
        if (leg !is Leg.Unload) return WorkResult.Done(false)
        val trip = trips[input.worker]
        if (leg.pos == input.post && (trip == null || input.post !in trip.targets)) {
            return CargoReturn.act(input, didWork = false)
        }
        if (trip == null || leg.pos !in trip.targets) return WorkResult.Done(false)

        val dest = input.access.destination(leg.pos)
        if (dest != null) {
            val result = settings.regulateTo?.let {
                Transfers.moveUpTo(input.cargo, dest, it, Int.MAX_VALUE, input.filter, input.access.overflow)
            } ?: Transfers.move(input.cargo, dest, Int.MAX_VALUE, input.filter, input.access.overflow)
            if (result.didMove && !trip.moved) {
                trip.moved = true
                advanceCursor(input, settings, leg.pos)
            }
        }

        val last = leg.pos == trip.targets.last()
        if (last || !input.cargo.holdsAny(input.filter)) {
            trips.remove(input.worker)
            return WorkResult.Done(trip.moved)
        }
        return WorkResult.NextLeg
    }

    /** Round-robin: the next trip starts after the first target served by this one. */
    private fun advanceCursor(input: RoleInput, settings: Settings, served: Pos) {
        if (settings.strategy != TargetStrategy.ROUND_ROBIN) return
        val all = candidates(input, settings)
        val index = all.indexOf(served)
        if (index >= 0) cursors[input.worker] = (index + 1) % all.size
    }

    companion object {
        fun canAccept(from: ItemEndpoint, dest: ItemEndpoint, regulateTo: Int?, filter: KeyFilter): Boolean {
            if (regulateTo == null) return Transfers.canMoveAny(from, dest, filter)
            return canTopUpAny(from, dest, regulateTo, filter)
        }

        /** True if [to] holds fewer than [target] of some key [from] can give and [to] would take. */
        fun canTopUpAny(from: ItemEndpoint, to: ItemEndpoint, target: Int, filter: KeyFilter): Boolean {
            if (target <= 0 || !from.isValid() || !to.isValid()) return false
            val held = HashMap<ItemKey, Int>()
            for (view in to.contents()) held[view.key] = (held[view.key] ?: 0) + view.amount
            for (view in from.contents()) {
                if (view.amount <= 0 || !filter(view.key)) continue
                val want = minOf(view.amount, target - (held[view.key] ?: 0))
                if (want <= 0) continue
                if (from.extract(view.key, want, Mode.SIMULATE) <= 0) continue
                if (to.insert(view.key, want, Mode.SIMULATE) > 0) return true
            }
            return false
        }

        private fun distSq(a: Pos, b: Pos): Long {
            val dx = (a.x - b.x).toLong()
            val dy = (a.y - b.y).toLong()
            val dz = (a.z - b.z).toLong()
            return dx * dx + dy * dy + dz * dz
        }
    }
}

enum class DepositOutcome { DELIVERED, PARTIAL, FULL }

/** Deposit for the world roles: into the post (optionally regulated), then a push target, else hold. */
object DepositLogic {
    fun deposit(
        cargo: ItemEndpoint,
        post: ItemEndpoint?,
        regulateTo: Int?,
        pushTarget: () -> ItemEndpoint?,
        overflow: OverflowSink
    ): DepositOutcome {
        var moved = 0
        if (post != null) {
            moved += (regulateTo?.let { Transfers.moveUpTo(cargo, post, it, Int.MAX_VALUE, ACCEPT_ALL, overflow) }
                ?: Transfers.move(cargo, post, Int.MAX_VALUE, ACCEPT_ALL, overflow)).moved
        }
        if (!cargo.holdsNothing()) {
            pushTarget()?.let { moved += Transfers.move(cargo, it, Int.MAX_VALUE, ACCEPT_ALL, overflow).moved }
        }
        return when {
            cargo.holdsNothing() -> DepositOutcome.DELIVERED
            moved > 0 -> DepositOutcome.PARTIAL
            else -> DepositOutcome.FULL
        }
    }
}
