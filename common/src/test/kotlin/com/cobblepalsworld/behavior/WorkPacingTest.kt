package com.cobblepalsworld.behavior

import com.cobblepalsworld.augment.AugmentSet
import com.cobblepalsworld.augment.AugmentType
import com.cobblepalsworld.mastery.MasteryTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorkPacingTest {
    private fun speed(level: Int): Double =
        if (level == 0) AugmentSet.EMPTY.speedMultiplier()
        else AugmentSet(listOf(AugmentSet.AugmentEntry(AugmentType.SPEED, level))).speedMultiplier()

    @Test
    fun `speed augment levels give 40, 30, 20 and 10 tick cooldowns at default config`() {
        val cooldowns = (0..3).map { WorkPacing.cooldownTicks(40, speed(it), MasteryTier.NOVICE.cooldownMultiplier) }
        assertEquals(listOf(40L, 30L, 20L, 10L), cooldowns)
    }

    @Test
    fun `every mastery tier shortens the default cooldown`() {
        val cooldowns = MasteryTier.entries.map { WorkPacing.cooldownTicks(40, 1.0, it.cooldownMultiplier) }
        assertEquals(listOf(40L, 38L, 36L, 34L, 30L), cooldowns)
        assertEquals(cooldowns.size, cooldowns.toSet().size)
    }

    @Test
    fun `perks stack and never go below the floor`() {
        val master3 = WorkPacing.cooldownTicks(40, speed(3), MasteryTier.MASTER.cooldownMultiplier)
        assertTrue(master3 < WorkPacing.cooldownTicks(40, speed(3), 1.0))
        assertEquals(WorkPacing.MIN_COOLDOWN_TICKS, WorkPacing.cooldownTicks(1, speed(3), MasteryTier.MASTER.cooldownMultiplier))
        assertEquals(WorkPacing.MIN_COOLDOWN_TICKS, WorkPacing.cooldownTicks(0, 1.0, 1.0))
    }
}
