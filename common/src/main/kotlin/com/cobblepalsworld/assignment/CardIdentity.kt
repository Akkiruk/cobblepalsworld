package com.cobblepalsworld.assignment

/**
 * Which physical role card an assignment came from. Replaces TagInstance equality, which never held
 * once a filter had an item in it (ItemStack has no equals), so every dispatch reset the worker.
 *
 * [trackingId] and [revision] come from the card's custom data; every edit bumps the revision.
 * [untrackedData] is only set for a card without a tracking id, and must have structural equals
 * (the card's NbtComponent does).
 */
data class CardIdentity(
    val typeId: String,
    val trackingId: String?,
    val revision: Long,
    val untrackedData: Any? = null
)

enum class AssignmentChange {
    /** Same card, same post, same augments: nothing to do. */
    UNCHANGED,
    /** Same card, but augments or binding changed: swap the tag in place, keep the trip and cargo. */
    REFRESH,
    /** The assignment has no identity yet (loaded from a save): take this card's, keep state. */
    ADOPT,
    /** A different or edited card: clean the worker up (cargo returned) and start over. */
    RESET,
    /** No assignment yet. */
    NEW
}

object AssignmentDecision {
    fun decide(
        hasExisting: Boolean,
        existingTypeId: String?,
        existingIdentity: CardIdentity?,
        incoming: CardIdentity,
        sameBinding: Boolean,
        sameAugments: Boolean
    ): AssignmentChange = when {
        !hasExisting -> AssignmentChange.NEW
        existingIdentity == null ->
            if (existingTypeId == incoming.typeId && sameBinding) AssignmentChange.ADOPT else AssignmentChange.RESET
        existingIdentity != incoming -> AssignmentChange.RESET
        sameBinding && sameAugments -> AssignmentChange.UNCHANGED
        else -> AssignmentChange.REFRESH
    }
}
