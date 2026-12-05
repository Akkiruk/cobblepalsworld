package com.cobblepalsworld.behavior.state

/**
 * Redstone PULSE mode: each rising edge lets the worker run exactly one full job (every leg, up to
 * the start of its cooldown). Pure state, no Minecraft types.
 *
 * WAITING: gate closed. ARMED: an edge arrived, the worker may plan. RUNNING: a job is under way.
 * An edge that arrives while RUNNING is queued (at most one), so a pulse is never lost mid-job.
 */
class PulseLatch {
    enum class Stage { WAITING, ARMED, RUNNING }

    var stage: Stage = Stage.WAITING
        private set
    private var queued = false

    val isOpen: Boolean get() = stage != Stage.WAITING

    fun onRisingEdge() {
        when (stage) {
            Stage.RUNNING -> queued = true
            else -> stage = Stage.ARMED
        }
    }

    /** A trip was planned. Marks the pulse spent even if the whole job finishes within this tick. */
    fun onJobStarted() {
        if (stage == Stage.ARMED) stage = Stage.RUNNING
    }

    /**
     * Called after each worker tick in PULSE mode. [workerIdle] is the phase after the tick;
     * [planMissed] is true when this tick looked for work and found none (the pulse is spent).
     */
    fun afterTick(workerIdle: Boolean, planMissed: Boolean) {
        when (stage) {
            Stage.ARMED -> when {
                !workerIdle -> stage = Stage.RUNNING
                planMissed -> finish()
            }
            Stage.RUNNING -> if (workerIdle) finish()
            Stage.WAITING -> Unit
        }
    }

    fun reset() {
        stage = Stage.WAITING
        queued = false
    }

    private fun finish() {
        stage = if (queued) Stage.ARMED else Stage.WAITING
        queued = false
    }
}
