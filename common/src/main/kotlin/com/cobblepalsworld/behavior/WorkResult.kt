package com.cobblepalsworld.behavior

/** Outcome of [TagBehavior.act] for one leg. */
sealed interface WorkResult {
    /** Trip finished. [didWork] drives mastery and eco mode: true only if items moved or the world changed. */
    data class Done(val didWork: Boolean) : WorkResult

    /** This leg is complete; walk to the next leg of the plan. */
    data object NextLeg : WorkResult

    /** Try this leg again after the cooldown (target busy, nothing ready yet). */
    data object Retry : WorkResult

    /** Cannot proceed (destination full, protection denied): hold cargo, report, back off. */
    data object Blocked : WorkResult
}
