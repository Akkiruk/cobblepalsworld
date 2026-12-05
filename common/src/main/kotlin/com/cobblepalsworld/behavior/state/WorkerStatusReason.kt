package com.cobblepalsworld.behavior.state

import net.minecraft.text.Text

enum class WorkerStatusKind {
    ACTIVE,
    READY,
    WAITING,
    BLOCKED,
    STANDBY
}

enum class WorkerStatusReason(val kind: WorkerStatusKind) {
    READY(WorkerStatusKind.READY),
    NAVIGATING(WorkerStatusKind.ACTIVE),
    ARRIVING(WorkerStatusKind.ACTIVE),
    WORKING(WorkerStatusKind.ACTIVE),
    DEPOSITING(WorkerStatusKind.ACTIVE),
    COOLDOWN(WorkerStatusKind.WAITING),
    SEARCH_DELAY(WorkerStatusKind.WAITING),
    ECO_IDLE(WorkerStatusKind.WAITING),
    NO_TARGET(WorkerStatusKind.WAITING),
    TARGET_BUSY(WorkerStatusKind.WAITING),
    PATH_BUDGET(WorkerStatusKind.WAITING),
    MOVEMENT_RECOVERY(WorkerStatusKind.ACTIVE),
    REDSTONE_OFF(WorkerStatusKind.BLOCKED),
    TAG_DISABLED(WorkerStatusKind.BLOCKED),
    PATHING_STALLED(WorkerStatusKind.BLOCKED),
    NO_DEPOSIT(WorkerStatusKind.BLOCKED),
    WORKER_CAP(WorkerStatusKind.STANDBY),
    ROLE_LOCKED(WorkerStatusKind.STANDBY),
    RESERVED_DUTY(WorkerStatusKind.STANDBY);

    /** Translation key for the short status label shown to players. */
    val labelKey: String get() = "status.cobblepalsworld.reason.${name.lowercase()}"

    fun text(): Text = Text.translatable(labelKey)

    companion object {
        fun fromLabelKey(key: String): WorkerStatusReason? = entries.firstOrNull { it.labelKey == key }
    }
}
