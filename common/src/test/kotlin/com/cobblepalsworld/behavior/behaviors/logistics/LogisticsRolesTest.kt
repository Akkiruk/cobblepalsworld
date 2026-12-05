package com.cobblepalsworld.behavior.behaviors.logistics

import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.logistics.core.CargoBag
import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.K
import com.cobblepalsworld.logistics.core.MemEndpoint
import com.cobblepalsworld.logistics.core.Pos
import com.cobblepalsworld.logistics.core.RecordingSink
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.core.TripPlan.Leg
import com.cobblepalsworld.tag.TargetStrategy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

/** A scripted world of in-memory endpoints. */
private class World {
    val post = Pos(0, 64, 0)
    val storages = HashMap<Pos, ItemEndpoint>()
    val dropped = ArrayList<Pair<ItemKey, Int>>()
    val dropCaps = HashMap<Pos, Int>()
    val sink = RecordingSink()
    val cargo = CargoBag(9)
    val worker: UUID = UUID.randomUUID()

    val access = object : LogisticsAccess {
        override fun source(pos: Pos) = storages[pos]
        override fun destination(pos: Pos) = storages[pos]
        override fun dropPoint(pos: Pos): ItemEndpoint? {
            val cap = dropCaps[pos] ?: return null
            return object : CappedDropPoint(cap) {
                override fun isValid() = true
                override fun countEntities() = dropped.size
                override fun spawn(key: ItemKey, amount: Int) { dropped += key to amount }
            }
        }
        override val overflow = sink
    }

    fun input(filter: KeyFilter = ACCEPT_ALL, budget: Int = 64) = RoleInput(worker, post, cargo, access, filter, budget)

    fun droppedCount(key: ItemKey) = dropped.filter { it.first == key }.sumOf { it.second }
}

/** Walks every leg of [plan] until the role ends the trip. */
private fun walk(plan: TripPlan?, act: (Leg) -> WorkResult): WorkResult {
    var current = plan ?: error("expected a plan")
    while (true) {
        val result = act(current.current)
        if (result != WorkResult.NextLeg) return result
        current = current.advance() ?: return result
    }
}

private val stone = K("stone")
private val dirt = K("dirt")
private val onlyStone: KeyFilter = { it == stone }

class LogisticsRolesTest {
    @Nested
    inner class Sender {
        @Test
        fun `moves only filtered items`() {
            val w = World()
            val bound = Pos(5, 64, 0)
            val post = MemEndpoint(stone to 64, dirt to 64).also { w.storages[w.post] = it }
            val chest = MemEndpoint().also { w.storages[bound] = it }

            val plan = SenderLogic.plan(w.input(onlyStone), bound)
            assertEquals(listOf(Leg.Load(w.post), Leg.Unload(bound)), plan?.legs)
            val result = walk(plan) { SenderLogic.act(w.input(onlyStone), bound, it) }

            assertEquals(WorkResult.Done(true), result)
            assertEquals(64, chest.count(stone))
            assertEquals(0, chest.count(dirt))
            assertEquals(64, post.count(dirt))
            assertTrue(w.cargo.isEmpty())
        }

        @Test
        fun `returns leftovers to the post`() {
            val w = World()
            val bound = Pos(5, 64, 0)
            val post = MemEndpoint(stone to 64).also { w.storages[w.post] = it }
            val chest = MemEndpoint(capacity = 10).also { w.storages[bound] = it }

            assertEquals(WorkResult.Done(true), walk(SenderLogic.plan(w.input(), bound)) { SenderLogic.act(w.input(), bound, it) })
            assertEquals(10, chest.count(stone))
            assertEquals(54, w.cargo.count(stone))

            val back = SenderLogic.plan(w.input(), bound)
            assertEquals(listOf(Leg.Unload(w.post)), back?.legs)
            assertEquals(WorkResult.Done(false), walk(back) { SenderLogic.act(w.input(), bound, it) })
            assertEquals(54, post.count(stone))
            assertTrue(w.cargo.isEmpty())
            assertEquals(0, w.sink.total())
        }

        @Test
        fun `cargo that no longer matches the filter goes home`() {
            val w = World()
            val bound = Pos(5, 64, 0)
            w.storages[w.post] = MemEndpoint()
            w.storages[bound] = MemEndpoint()
            w.cargo.forceAdd(dirt, 5)
            assertEquals(listOf(Leg.Unload(w.post)), SenderLogic.plan(w.input(onlyStone), bound)?.legs)
        }

        @Test
        fun `does not set out when the target is full or unbound`() {
            val w = World()
            val bound = Pos(5, 64, 0)
            val post = MemEndpoint(stone to 64).also { w.storages[w.post] = it }
            w.storages[bound] = MemEndpoint(capacity = 0)
            assertNull(SenderLogic.plan(w.input(), bound))
            assertNull(SenderLogic.plan(w.input(), null))
            assertEquals(64, post.count(stone))
        }

        @Test
        fun `target filling up in transit holds cargo`() {
            val w = World()
            val bound = Pos(5, 64, 0)
            w.storages[w.post] = MemEndpoint(stone to 64)
            val chest = MemEndpoint().also { w.storages[bound] = it }
            val plan = SenderLogic.plan(w.input(), bound)!!
            assertEquals(WorkResult.NextLeg, SenderLogic.act(w.input(), bound, plan.current))
            chest.capacity = 0
            assertEquals(WorkResult.Blocked, SenderLogic.act(w.input(), bound, plan.advance()!!.current))
            assertEquals(64, w.cargo.count(stone))
        }
    }

    @Nested
    inner class Puller {
        @Test
        fun `pulls filtered items into the post`() {
            val w = World()
            val bound = Pos(-4, 64, 0)
            val post = MemEndpoint().also { w.storages[w.post] = it }
            val source = MemEndpoint(stone to 30, dirt to 30).also { w.storages[bound] = it }
            val plan = PullerLogic.plan(w.input(onlyStone), bound)
            assertEquals(listOf(Leg.Load(bound), Leg.Unload(w.post)), plan?.legs)
            assertEquals(WorkResult.Done(true), walk(plan) { PullerLogic.act(w.input(onlyStone), bound, it) })
            assertEquals(30, post.count(stone))
            assertEquals(30, source.count(dirt))
            assertEquals(0, source.count(stone))
        }

        @Test
        fun `stops when the post is full and leaves the source intact`() {
            val w = World()
            val bound = Pos(-4, 64, 0)
            w.storages[w.post] = MemEndpoint(dirt to 10, capacity = 10)
            val source = MemEndpoint(stone to 30).also { w.storages[bound] = it }
            assertNull(PullerLogic.plan(w.input(), bound))
            assertEquals(30, source.count(stone))
        }

        @Test
        fun `post filling mid-trip keeps the rest in cargo`() {
            val w = World()
            val bound = Pos(-4, 64, 0)
            val post = MemEndpoint(capacity = 20).also { w.storages[w.post] = it }
            w.storages[bound] = MemEndpoint(stone to 64)
            assertEquals(WorkResult.Done(true), walk(PullerLogic.plan(w.input(), bound)) { PullerLogic.act(w.input(), bound, it) })
            assertEquals(20, post.count(stone))
            assertEquals(44, w.cargo.count(stone))
            assertNull(PullerLogic.plan(w.input(), bound), "post full: hold, do not fetch more")
            post.capacity = 100
            assertEquals(listOf(Leg.Unload(w.post)), PullerLogic.plan(w.input(), bound)?.legs)
        }
    }

    @Nested
    inner class Distributor {
        private val a = Pos(2, 64, 0)
        private val b = Pos(5, 64, 0)
        private val c = Pos(10, 64, 0)

        private fun world(): Triple<World, Map<Pos, MemEndpoint>, MemEndpoint> {
            val w = World()
            val post = MemEndpoint(stone to 640).also { w.storages[w.post] = it }
            val targets = mapOf(a to MemEndpoint(), b to MemEndpoint(capacity = 0), c to MemEndpoint())
            w.storages.putAll(targets)
            return Triple(w, targets, post)
        }

        private fun settings(strategy: TargetStrategy, terminate: Boolean = true, regulate: Int? = null) =
            DistributorLogic.Settings(listOf(a, b, c), strategy, regulate, terminate)

        private fun trip(w: World, logic: DistributorLogic, s: DistributorLogic.Settings, budget: Int = 16): List<Pos> {
            val plan = logic.plan(w.input(budget = budget), s)
            val unloads = plan!!.legs.filterIsInstance<Leg.Unload>().map { it.pos }
            walk(plan) { logic.act(w.input(budget = budget), s, it) }
            return unloads
        }

        @Test
        fun `round robin rotates and skips the full target`() {
            val (w, targets, _) = world()
            val logic = DistributorLogic()
            val s = settings(TargetStrategy.ROUND_ROBIN)
            assertEquals(listOf(a), trip(w, logic, s))
            assertEquals(listOf(c), trip(w, logic, s))
            assertEquals(listOf(a), trip(w, logic, s))
            assertEquals(32, targets.getValue(a).count(stone))
            assertEquals(16, targets.getValue(c).count(stone))
            assertEquals(0, targets.getValue(b).count(stone))
        }

        @Test
        fun `round robin without terminate visits every open target`() {
            val (w, targets, _) = world()
            targets.getValue(a).capacity = 10
            val logic = DistributorLogic()
            val s = settings(TargetStrategy.ROUND_ROBIN, terminate = false)
            assertEquals(listOf(a, c), trip(w, logic, s))
            assertEquals(10, targets.getValue(a).count(stone))
            assertEquals(6, targets.getValue(c).count(stone))
        }

        @Test
        fun `nearest first and furthest first sort by distance from the post`() {
            val (w, targets, _) = world()
            val logic = DistributorLogic()
            assertEquals(listOf(a), trip(w, logic, settings(TargetStrategy.NEAREST_FIRST)))
            assertEquals(listOf(a), trip(w, logic, settings(TargetStrategy.NEAREST_FIRST)))
            assertEquals(listOf(c), trip(w, logic, settings(TargetStrategy.FURTHEST_FIRST)))
            targets.getValue(a).capacity = targets.getValue(a).total()
            assertEquals(listOf(c), trip(w, logic, settings(TargetStrategy.NEAREST_FIRST)), "nearest full, b full: c")
        }

        @Test
        fun `random only picks open targets`() {
            val (w, _, _) = world()
            val logic = DistributorLogic(Random(7))
            repeat(20) { assertTrue(trip(w, logic, settings(TargetStrategy.RANDOM)).single() != b) }
        }

        @Test
        fun `regulator tops up to N and no further`() {
            val (w, targets, post) = world()
            targets.getValue(a).insert(stone, 10, com.cobblepalsworld.logistics.core.Mode.COMMIT)
            val s = DistributorLogic.Settings(listOf(a), TargetStrategy.ROUND_ROBIN, 32, false)
            val logic = DistributorLogic()

            assertEquals(WorkResult.Done(true), walk(logic.plan(w.input(budget = 64), s)) { logic.act(w.input(budget = 64), s, it) })
            assertEquals(32, targets.getValue(a).count(stone))
            assertEquals(42, w.cargo.count(stone))

            val back = logic.plan(w.input(budget = 64), s)
            assertEquals(listOf(Leg.Unload(w.post)), back?.legs, "nothing to top up: leftovers go home")
            walk(back) { logic.act(w.input(budget = 64), s, it) }
            assertTrue(w.cargo.isEmpty())
            assertNull(logic.plan(w.input(budget = 64), s))
            assertEquals(640 - 22, post.count(stone))
        }
    }

    @Nested
    inner class Void {
        @Test
        fun `empties matching items and nothing else`() {
            val w = World()
            val post = MemEndpoint(stone to 40, dirt to 10).also { w.storages[w.post] = it }
            var trips = 0
            while (true) {
                val plan = VoidLogic.plan(w.input(onlyStone, budget = 16)) ?: break
                assertEquals(listOf(Leg.Act(w.post)), plan.legs, "one leg at the post")
                assertEquals(WorkResult.Done(true), walk(plan) { VoidLogic.act(w.input(onlyStone, budget = 16), it) })
                trips++
            }
            assertEquals(3, trips)
            assertEquals(0, post.count(stone))
            assertEquals(10, post.count(dirt))
            assertTrue(w.cargo.isEmpty(), "void never routes through cargo")
        }
    }

    @Nested
    inner class Dropper {
        @Test
        fun `loads from the post and drops at the bound block, never pulling from it`() {
            val w = World()
            val bound = Pos(3, 64, 3)
            val post = MemEndpoint(stone to 20).also { w.storages[w.post] = it }
            val hopper = MemEndpoint(dirt to 5).also { w.storages[bound] = it }
            w.dropCaps[bound] = 4
            val plan = DropperLogic.plan(w.input(), bound)
            assertEquals(listOf(Leg.Load(w.post), Leg.Act(bound)), plan?.legs)
            assertEquals(WorkResult.Done(true), walk(plan) { DropperLogic.act(w.input(), bound, it) })
            assertEquals(20, w.droppedCount(stone))
            assertEquals(0, post.count(stone))
            assertEquals(5, hopper.count(dirt))
        }

        @Test
        fun `unbound drops at the post`() {
            val w = World()
            w.storages[w.post] = MemEndpoint(stone to 8)
            w.dropCaps[w.post] = 4
            assertEquals(WorkResult.Done(true), walk(DropperLogic.plan(w.input(), null)) { DropperLogic.act(w.input(), null, it) })
            assertEquals(8, w.droppedCount(stone))
        }

        @Test
        fun `refuses past the entity cap`() {
            val w = World()
            val bound = Pos(3, 64, 3)
            w.storages[w.post] = MemEndpoint(stone to 320)
            w.dropCaps[bound] = 2
            assertEquals(WorkResult.Done(true), walk(DropperLogic.plan(w.input(budget = 320), bound)) { DropperLogic.act(w.input(budget = 320), bound, it) })
            assertEquals(2, w.dropped.size)
            assertEquals(128, w.droppedCount(stone))
            assertEquals(320 - 128, w.cargo.count(stone) + (w.storages[w.post] as MemEndpoint).count(stone))
            assertNull(DropperLogic.plan(w.input(budget = 320), bound), "crowded drop point: hold and wait")
            w.dropped.clear()
            assertEquals(listOf(Leg.Act(bound)), DropperLogic.plan(w.input(budget = 320), bound)?.legs)
        }
    }

    @Nested
    inner class Deposit {
        @Test
        fun `delivers into the post`() {
            val cargo = CargoBag(9).apply { forceAdd(stone, 100) }
            val post = MemEndpoint()
            assertEquals(DepositOutcome.DELIVERED, DepositLogic.deposit(cargo, post, null, { null }, RecordingSink()))
            assertEquals(100, post.count(stone))
        }

        @Test
        fun `full post holds cargo, never drops`() {
            val cargo = CargoBag(9).apply { forceAdd(stone, 100) }
            val sink = RecordingSink()
            assertEquals(DepositOutcome.FULL, DepositLogic.deposit(cargo, MemEndpoint(capacity = 0), null, { null }, sink))
            assertEquals(100, cargo.count(stone))
            assertEquals(0, sink.total())
            assertEquals(DepositOutcome.FULL, DepositLogic.deposit(cargo, null, null, { null }, sink), "unloaded post")
            assertEquals(100, cargo.count(stone))
        }

        @Test
        fun `partial deposit then push target`() {
            val cargo = CargoBag(9).apply { forceAdd(stone, 100) }
            val post = MemEndpoint(capacity = 30)
            assertEquals(DepositOutcome.PARTIAL, DepositLogic.deposit(cargo, post, null, { null }, RecordingSink()))
            assertEquals(70, cargo.count(stone))
            val cart = MemEndpoint()
            assertEquals(DepositOutcome.DELIVERED, DepositLogic.deposit(cargo, post, null, { cart }, RecordingSink()))
            assertEquals(70, cart.count(stone))
        }

        @Test
        fun `regulated deposit stops at the amount`() {
            val cargo = CargoBag(9).apply { forceAdd(stone, 100) }
            val post = MemEndpoint(stone to 50)
            assertEquals(DepositOutcome.PARTIAL, DepositLogic.deposit(cargo, post, 64, { null }, RecordingSink()))
            assertEquals(64, post.count(stone))
            assertEquals(86, cargo.count(stone))
        }
    }
}
