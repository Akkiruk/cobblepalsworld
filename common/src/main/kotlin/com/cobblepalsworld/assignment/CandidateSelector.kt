package com.cobblepalsworld.assignment

import java.util.UUID

/**
 * Pure slot-to-worker dispatch for one Command Post. No Minecraft types, unit-tested directly.
 *
 * Per card slot, in order: keep the current worker if it is still usable and not Reserved; else the
 * best-mastered Preferred worker (Preferred without fallback only once it has mastered the role);
 * else the next General worker with fallback, round-robin from the post's cursor. At most [cap]
 * slots are staffed.
 */
object CandidateSelector {
    data class Candidate(
        val id: UUID,
        val mode: WorkerAssignmentMode,
        val allowFallback: Boolean,
        /** Bound to this post or to nothing. False for a worker held by another post or a manual card. */
        val eligible: Boolean
    )

    data class Result(
        val assignments: Map<Int, UUID>,
        val capLimited: Boolean,
        /** How far the round-robin cursor moved; the caller persists it. */
        val cursorAdvances: Int
    )

    fun dispatch(
        slotCount: Int,
        hasCard: (Int) -> Boolean,
        roster: List<Candidate>,
        current: (Int) -> UUID?,
        cap: Int,
        startIndex: Int,
        /** Mastery tier ordinal of a worker for the role in a slot (0 = Novice). */
        mastery: (UUID, Int) -> Int
    ): Result {
        val assignments = LinkedHashMap<Int, UUID>()
        val claimed = HashSet<UUID>()
        var cursor = if (roster.isEmpty()) 0 else Math.floorMod(startIndex, roster.size)
        var advances = 0
        var capLimited = false

        for (slot in 0 until slotCount) {
            if (!hasCard(slot)) continue
            if (assignments.size >= cap) {
                capLimited = true
                continue
            }
            val chosen = select(roster, current(slot), claimed, cursor) { mastery(it, slot) } ?: continue
            claimed += chosen
            assignments[slot] = chosen
            if (current(slot) != chosen && roster.isNotEmpty()) {
                cursor = (cursor + 1) % roster.size
                advances++
            }
        }
        return Result(assignments, capLimited, advances)
    }

    fun select(roster: List<Candidate>, currentId: UUID?, claimed: Set<UUID>, startIndex: Int, mastery: (UUID) -> Int): UUID? {
        fun usable(c: Candidate) = c.eligible && c.id !in claimed

        roster.firstOrNull { it.id == currentId }?.let { current ->
            if (current.mode != WorkerAssignmentMode.RESERVED && usable(current)) return current.id
        }
        if (roster.isEmpty()) return null

        roster.filter { c ->
            c.mode == WorkerAssignmentMode.PREFERRED && (c.allowFallback || mastery(c.id) > 0) && usable(c)
        }.maxByOrNull { mastery(it.id) }?.let { return it.id }

        for (offset in roster.indices) {
            val c = roster[(startIndex + offset) % roster.size]
            if (c.mode == WorkerAssignmentMode.GENERAL && c.allowFallback && usable(c)) return c.id
        }
        return null
    }
}
