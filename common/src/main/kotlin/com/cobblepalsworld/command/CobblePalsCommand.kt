package com.cobblepalsworld.command

import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.behavior.state.WorkerStatusKind
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.session.WorkerSessionManager
import com.cobblepalsworld.crew.CommandPostCrewLifecycle
import com.cobblepalsworld.inventory.InventoryManager
import com.cobblepalsworld.navigation.ClaimManager
import com.cobblepalsworld.assignment.TagAssignmentManager
import com.cobblepalsworld.persistence.CobblePalsSaveData
import com.cobblepalsworld.persistence.PendingReturns
import com.cobblepalsworld.runtime.ServerScaleRuntime
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.context.CommandContext
import net.minecraft.entity.ItemEntity
import net.minecraft.server.command.CommandManager.literal
import net.minecraft.server.command.ServerCommandSource
import net.minecraft.server.world.ServerWorld
import net.minecraft.text.Text
import net.minecraft.util.Formatting

object CobblePalsCommand {
    private const val MAX_STATUS_LINES = 24

    private data class WorkerStatusRow(
        val pokemonId: java.util.UUID,
        val tagType: String,
        val reason: WorkerStatusReason,
        val detail: String,
        val carriedItemCount: Int,
        val controllerPos: String,
        val worksitePos: String
    )

    private fun requiresOp() = { source: ServerCommandSource -> source.hasPermissionLevel(2) }

    fun register(dispatcher: CommandDispatcher<ServerCommandSource>) {
        dispatcher.register(
            literal("cobblepals")
                .executes(::runStatus)
                .then(
                    literal("status")
                        .executes(::runStatus)
                        .then(literal("workers").executes(::runStatusWorkers))
                        .then(literal("blocked").executes(::runStatusBlocked))
                )
                .then(literal("reset").requires(requiresOp())
                    .then(literal("runtime").executes(::runResetRuntime))
                    .then(literal("inventories").executes(::runResetInventories))
                    .then(literal("all").executes(::runResetAll))
                )
        )
    }

    private fun runStatus(ctx: CommandContext<ServerCommandSource>): Int {
        val source = ctx.source
        val workers = collectWorkerRows()
        source.sendFeedback({ header("command.cobblepalsworld.status.header") }, false)
        source.sendFeedback({ detail("command.cobblepalsworld.status.assignments", TagAssignmentManager.count()) }, false)
        source.sendFeedback({ detail("command.cobblepalsworld.status.inventories", InventoryManager.count()) }, false)
        source.sendFeedback({ detail("command.cobblepalsworld.status.runtime_states", WorkerSessionManager.countStates()) }, false)
        source.sendFeedback({ detail("command.cobblepalsworld.status.claims", ClaimManager.count()) }, false)
        source.sendFeedback({ detail("command.cobblepalsworld.status.pending_returns", PendingReturns.count()) }, false)
        source.sendFeedback({ detail("command.cobblepalsworld.status.active_workers", workers.count { it.reason.kind == WorkerStatusKind.ACTIVE }) }, false)
        source.sendFeedback({ detail("command.cobblepalsworld.status.blocked_workers", workers.count { it.reason.kind == WorkerStatusKind.BLOCKED }) }, false)
        source.sendFeedback({ detail("command.cobblepalsworld.status.standby_workers", workers.count { it.reason.kind == WorkerStatusKind.STANDBY }) }, false)
        source.sendFeedback({ detail("command.cobblepalsworld.status.waiting_workers", workers.count { it.reason.kind == WorkerStatusKind.WAITING }) }, false)
        return 1
    }

    private fun runStatusWorkers(ctx: CommandContext<ServerCommandSource>): Int {
        val source = ctx.source
        val workers = collectWorkerRows()
        source.sendFeedback({ header("command.cobblepalsworld.workers.header") }, false)
        if (workers.isEmpty()) {
            source.sendFeedback({ Text.translatable("command.cobblepalsworld.workers.none").formatted(Formatting.GRAY) }, false)
            return 1
        }

        workers.take(MAX_STATUS_LINES).forEach { row ->
            source.sendFeedback({ workerLine(row) }, false)
        }
        if (workers.size > MAX_STATUS_LINES) {
            source.sendFeedback({ Text.translatable("command.cobblepalsworld.workers.showing", MAX_STATUS_LINES, workers.size).formatted(Formatting.DARK_GRAY) }, false)
        }
        return 1
    }

    private fun runStatusBlocked(ctx: CommandContext<ServerCommandSource>): Int {
        val source = ctx.source
        val workers = collectWorkerRows().filter { it.reason.kind == WorkerStatusKind.BLOCKED }
        source.sendFeedback({ header("command.cobblepalsworld.blocked.header") }, false)
        if (workers.isEmpty()) {
            source.sendFeedback({ Text.translatable("command.cobblepalsworld.blocked.none").formatted(Formatting.GRAY) }, false)
            return 1
        }

        workers.take(MAX_STATUS_LINES).forEach { row ->
            source.sendFeedback({ workerLine(row) }, false)
        }
        if (workers.size > MAX_STATUS_LINES) {
            source.sendFeedback({ Text.translatable("command.cobblepalsworld.blocked.showing", MAX_STATUS_LINES, workers.size).formatted(Formatting.DARK_GRAY) }, false)
        }
        return 1
    }

    private fun runResetRuntime(ctx: CommandContext<ServerCommandSource>): Int {
        TagExecutionEngine.resetRuntimeState()
        CommandPostCrewLifecycle.clearRuntimeState(ctx.source.server)
        ServerScaleRuntime.clearTransient()
        markAllWorldsDirty(ctx.source)
        ctx.source.sendFeedback({ success(Text.translatable("command.cobblepalsworld.reset.runtime")) }, true)
        return 1
    }

    private fun runResetInventories(ctx: CommandContext<ServerCommandSource>): Int {
        val droppedStacks = spillInventoriesAtSource(ctx.source)
        markAllWorldsDirty(ctx.source)
        ctx.source.sendFeedback({
            success(Text.translatable(if (droppedStacks == 1) "command.cobblepalsworld.reset.inventories.one" else "command.cobblepalsworld.reset.inventories.many", droppedStacks))
        }, true)
        return 1
    }

    private fun runResetAll(ctx: CommandContext<ServerCommandSource>): Int {
        val droppedStacks = spillInventoriesAtSource(ctx.source)
        TagAssignmentManager.clear()
        TagExecutionEngine.resetRuntimeState()
        CommandPostCrewLifecycle.clearRuntimeState(ctx.source.server)
        ServerScaleRuntime.clearTransient()
        markAllWorldsDirty(ctx.source)
        ctx.source.sendFeedback({
            success(Text.translatable(if (droppedStacks == 1) "command.cobblepalsworld.reset.all.one" else "command.cobblepalsworld.reset.all.many", droppedStacks))
        }, true)
        return 1
    }

    private fun spillInventoriesAtSource(source: ServerCommandSource): Int {
        val world = source.world
        val dropPos = source.position
        var droppedStacks = 0

        InventoryManager.forEach { _, inventory ->
            for (slot in 0 until inventory.size()) {
                val stack = inventory.getStack(slot)
                if (stack.isEmpty) continue

                val entity = ItemEntity(
                    world,
                    dropPos.x,
                    dropPos.y + 0.5,
                    dropPos.z,
                    stack.copy()
                )
                entity.setToDefaultPickupDelay()
                world.spawnEntity(entity)
                droppedStacks += 1
            }
        }

        InventoryManager.clear()
        return droppedStacks
    }

    private fun markAllWorldsDirty(source: ServerCommandSource) {
        source.server.worlds.forEach(CobblePalsSaveData::markDirty)
    }

    private fun collectWorkerRows(): List<WorkerStatusRow> {
        val rows = mutableListOf<WorkerStatusRow>()
        TagAssignmentManager.forEachRecord { uuid, tag, worksiteBinding, controllerBinding, _ ->
            val state = WorkerSessionManager.getState(uuid)
            val carriedItemCount = InventoryManager.get(uuid)?.let { inventory ->
                (0 until inventory.size()).sumOf { slot -> inventory.getStack(slot).count }
            } ?: 0
            rows += WorkerStatusRow(
                pokemonId = uuid,
                tagType = tag.type.id,
                reason = state?.statusReason ?: WorkerStatusReason.READY,
                detail = state?.statusDetail.orEmpty(),
                carriedItemCount = carriedItemCount,
                controllerPos = formatPos(controllerBinding?.dimensionId, controllerBinding?.pos),
                worksitePos = formatPos(worksiteBinding?.dimensionId, worksiteBinding?.pos)
            )
        }
        return rows.sortedWith(compareBy<WorkerStatusRow>({ it.reason.kind.ordinal }, { it.tagType }, { it.pokemonId.toString() }))
    }

    private fun workerLine(row: WorkerStatusRow): Text {
        // statusDetail is a translation key emitted by the engine; fall back to the short reason label.
        val detail = if (row.detail.isBlank()) row.reason.text() else Text.translatable(row.detail)
        val summary = Text.literal("${shortId(row.pokemonId)} ${row.tagType} ").append(row.reason.text())
        if (row.carriedItemCount > 0) summary.append(" ").append(Text.translatable("command.cobblepalsworld.workers.cargo", row.carriedItemCount))
        summary.append(" | ").append(detail)
            .append(" | ").append(Text.translatable("command.cobblepalsworld.workers.controller", row.controllerPos))
            .append(" | ").append(Text.translatable("command.cobblepalsworld.workers.worksite", row.worksitePos))
        val color = when (row.reason.kind) {
            WorkerStatusKind.ACTIVE -> Formatting.AQUA
            WorkerStatusKind.READY -> Formatting.GREEN
            WorkerStatusKind.WAITING -> Formatting.YELLOW
            WorkerStatusKind.BLOCKED -> Formatting.RED
            WorkerStatusKind.STANDBY -> Formatting.GOLD
        }
        return summary.formatted(color)
    }

    private fun shortId(uuid: java.util.UUID): String = uuid.toString().substring(0, 8)

    private fun formatPos(dimensionId: String?, pos: net.minecraft.util.math.BlockPos?): String {
        if (dimensionId == null || pos == null) return "-"
        val dimension = dimensionId.substringAfterLast(':')
        return "$dimension@${pos.x},${pos.y},${pos.z}"
    }

    private fun header(key: String): Text = Text.translatable(key).formatted(Formatting.AQUA, Formatting.BOLD)

    private fun detail(labelKey: String, value: Int): Text {
        return Text.translatable("command.cobblepalsworld.status.detail", Text.translatable(labelKey)).formatted(Formatting.GRAY)
            .append(Text.literal(value.toString()).formatted(Formatting.GOLD))
    }

    private fun success(text: Text): Text = text.copy().formatted(Formatting.GREEN)
}