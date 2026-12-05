package com.cobblepalsworld.behavior.behaviors.world

import com.cobblepalsworld.logistics.core.CargoBag
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.ItemView
import com.cobblepalsworld.logistics.core.K
import com.cobblepalsworld.logistics.core.OverflowSink
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorldRolePlanningTest {
    private val wheat = K("wheat")
    private val seeds = K("wheat_seeds")
    private val cobble = K("cobblestone")
    private val pearl = K("ender_pearl", maxStackSize = 16)

    private class Overflow : OverflowSink {
        val got = LinkedHashMap<ItemKey, Int>()
        override fun accept(key: ItemKey, amount: Int) { got[key] = (got[key] ?: 0) + amount }
    }

    // trip planning
    @Test fun `acts while there is a target, room and budget`() {
        assertEquals(TripStep.ACT, TripPlanner.nextStep(hasTarget = true, carried = 10, tripBudget = 64, roomForNext = true))
    }

    @Test fun `unloads once the trip budget is reached even with a target`() {
        assertEquals(TripStep.UNLOAD, TripPlanner.nextStep(true, 64, 64, true))
    }

    @Test fun `unloads when cargo has no room for the next yield`() {
        assertEquals(TripStep.UNLOAD, TripPlanner.nextStep(true, 5, 64, roomForNext = false))
    }

    @Test fun `unloads leftovers when the target is gone, idles when empty`() {
        assertEquals(TripStep.UNLOAD, TripPlanner.nextStep(false, 3, 64, true))
        assertEquals(TripStep.IDLE, TripPlanner.nextStep(false, 0, 64, true))
        assertEquals(TripStep.IDLE, TripPlanner.nextStep(true, 0, 64, roomForNext = false))
    }

    @Test fun `zero budget still acts once instead of looping on empty unloads`() {
        assertEquals(TripStep.ACT, TripPlanner.nextStep(true, 0, 0, true))
    }

    // harvest scan over a fake grid
    @Test fun `scan finds the first mature cell from the cursor and moves past it`() {
        val mature = setOf(3, 7)
        val r = HarvestScan.find(volume = 10, cursor = 4, scanLimit = 512) { it in mature }
        assertEquals(7, r.foundIndex)
        assertEquals(8, r.nextCursor)
    }

    @Test fun `scan wraps around the end of the area`() {
        val r = HarvestScan.find(10, cursor = 8, scanLimit = 512) { it == 2 }
        assertEquals(2, r.foundIndex)
        assertEquals(3, r.nextCursor)
    }

    @Test fun `found cell at the last index wraps the cursor to zero`() {
        val r = HarvestScan.find(10, 0, 512) { it == 9 }
        assertEquals(9, r.foundIndex)
        assertEquals(0, r.nextCursor)
    }

    @Test fun `scan limit bounds the work and resumes where it stopped`() {
        val visited = ArrayList<Int>()
        val r = HarvestScan.find(1000, cursor = 990, scanLimit = 20) { visited += it; false }
        assertNull(r.foundIndex)
        assertEquals(20, visited.size)
        assertEquals(10, r.nextCursor)
        assertEquals((990 until 1000).toList() + (0 until 10).toList(), visited)
    }

    @Test fun `negative or huge cursor is normalised, empty area finds nothing`() {
        assertEquals(9, HarvestScan.find(10, -1, 512) { it == 9 }.foundIndex)
        assertNull(HarvestScan.find(0, 5, 512) { true }.foundIndex)
    }

    @Test fun `each cell is visited once even when the limit exceeds the volume`() {
        var calls = 0
        HarvestScan.find(5, 0, 512) { calls++; false }
        assertEquals(5, calls)
    }

    // replant
    @Test fun `replant spends exactly one seed`() {
        val d = Replant.consumeSeed(listOf(ItemView(wheat, 1), ItemView(seeds, 3)), seeds, allowed = true)
        assertTrue(d.replant)
        assertEquals(listOf(ItemView(wheat, 1), ItemView(seeds, 2)), d.drops)
    }

    @Test fun `replant removes a lone seed entirely`() {
        val d = Replant.consumeSeed(listOf(ItemView(seeds, 1), ItemView(wheat, 1)), seeds, true)
        assertTrue(d.replant)
        assertEquals(listOf(ItemView(wheat, 1)), d.drops)
    }

    @Test fun `no seed in the drops means no replant and nothing created`() {
        val drops = listOf(ItemView(wheat, 1))
        val d = Replant.consumeSeed(drops, seeds, true)
        assertFalse(d.replant)
        assertEquals(drops, d.drops)
    }

    @Test fun `protection or bad soil skips replant and keeps every seed`() {
        val drops = listOf(ItemView(seeds, 2))
        val d = Replant.consumeSeed(drops, seeds, allowed = false)
        assertFalse(d.replant)
        assertEquals(drops, d.drops)
    }

    @Test fun `unknown seed skips replant`() {
        assertFalse(Replant.consumeSeed(listOf(ItemView(seeds, 2)), null, true).replant)
    }

    // vacuum pickup against a CargoBag
    @Test fun `vacuum takes what fits and splits the last stack`() {
        val bag = CargoBag(slotLimit = 2)
        val taken = VacuumPickup.take(bag, listOf(ItemView(cobble, 64), ItemView(wheat, 40), ItemView(seeds, 10)), budget = Int.MAX_VALUE)
        assertArrayEquals(intArrayOf(64, 40, 0), taken)
        assertEquals(2, bag.usedSlots())
    }

    @Test fun `vacuum tops up a partial stack before refusing a new kind`() {
        val bag = CargoBag(slotLimit = 1)
        bag.forceAdd(cobble, 50)
        val taken = VacuumPickup.take(bag, listOf(ItemView(cobble, 30), ItemView(wheat, 5)), Int.MAX_VALUE)
        assertArrayEquals(intArrayOf(14, 0), taken)
        assertEquals(64, bag.count(cobble))
    }

    @Test fun `vacuum respects the trip budget across stacks`() {
        val bag = CargoBag(slotLimit = 9)
        val taken = VacuumPickup.take(bag, listOf(ItemView(cobble, 20), ItemView(wheat, 20), ItemView(seeds, 20)), budget = 30)
        assertArrayEquals(intArrayOf(20, 10, 0), taken)
        assertEquals(30, bag.totalCount())
    }

    @Test fun `vacuum honours small stack sizes`() {
        val bag = CargoBag(slotLimit = 1)
        val taken = VacuumPickup.take(bag, listOf(ItemView(pearl, 16), ItemView(pearl, 5)), Int.MAX_VALUE)
        assertArrayEquals(intArrayOf(16, 0), taken)
    }

    // stashing world-action drops
    @Test fun `stash keeps what fits and overflows the rest, nothing lost`() {
        val bag = CargoBag(slotLimit = 1)
        val overflow = Overflow()
        val stored = Stash.intoCargo(bag, listOf(ItemView(cobble, 70), ItemView(wheat, 3)), overflow)
        assertEquals(64, stored)
        assertEquals(mapOf<ItemKey, Int>(cobble to 6, wheat to 3), overflow.got)
        assertEquals(73, bag.totalCount() + overflow.got.values.sum())
    }

    // breaker ban list
    @Test fun `breaker refuses the built-in list, unbreakables, tagged blocks and command posts`() {
        assertTrue(BreakerRules.isBanned("minecraft:bedrock", 1f, false, false)) // even if a mod made it breakable
        assertTrue(BreakerRules.isBanned("minecraft:spawner", 5f, false, false))
        assertTrue(BreakerRules.isBanned("minecraft:stone", -1f, false, false))
        assertTrue(BreakerRules.isBanned("minecraft:obsidian", 50f, inBlacklistTag = true, isCommandPost = false))
        assertTrue(BreakerRules.isBanned("cobblepalsworld:command_post", 2f, false, isCommandPost = true))
    }

    @Test fun `breaker bans every shulker box colour and pastures by pattern`() {
        assertTrue(BreakerRules.isBanned("minecraft:red_shulker_box", 2f, false, false))
        assertTrue(BreakerRules.isBanned("minecraft:shulker_box", 2f, false, false))
        assertTrue(BreakerRules.isBanned("cobblemon:pasture", 2f, false, false))
    }

    @Test fun `breaker allows ordinary blocks`() {
        assertFalse(BreakerRules.isBanned("minecraft:cobblestone", 2f, false, false))
        assertFalse(BreakerRules.isBanned("minecraft:diamond_ore", 3f, false, false))
        assertFalse(BreakerRules.isBanned("minecraft:sugar_cane", 0f, false, false))
    }
}
