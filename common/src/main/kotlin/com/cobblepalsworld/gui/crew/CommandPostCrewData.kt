package com.cobblepalsworld.gui.crew

import com.cobblepalsworld.behavior.state.WorkerPhase
import com.cobblepalsworld.behavior.state.WorkerStatusKind
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.assignment.WorkerAssignmentMode
import com.cobblepalsworld.mastery.MasteryTier
import net.minecraft.network.PacketByteBuf
import net.minecraft.text.Text
import net.minecraft.util.math.BlockPos
import java.util.UUID

/** Translated short name of a mastery tier, e.g. "Adept". */
fun masteryTierLabel(tier: MasteryTier): String = Text.translatable("gui.cobblepalsworld.mastery.${tier.name.lowercase()}").string

/** Translated crew assignment label shared by the Command Post and Assign Tag screens. */
fun assignmentModeLabel(mode: WorkerAssignmentMode, allowFallback: Boolean): String = Text.translatable(
    when {
        mode == WorkerAssignmentMode.RESERVED -> "gui.cobblepalsworld.assignment_mode.reserved"
        mode == WorkerAssignmentMode.PREFERRED && !allowFallback -> "gui.cobblepalsworld.assignment_mode.restricted"
        mode == WorkerAssignmentMode.PREFERRED -> "gui.cobblepalsworld.assignment_mode.preferred"
        !allowFallback -> "gui.cobblepalsworld.assignment_mode.strict"
        else -> "gui.cobblepalsworld.assignment_mode.general"
    }
).string

// status details under this prefix are a job explaining why it waits, see IdlePhaseHandler
private const val ROLE_REASON_PREFIX = "status.cobblepalsworld.why."

data class CommandPostCrewMemberSnapshot(
    val pokemonId: UUID,
    val displayName: String,
    val species: String,
    val speciesIdentifier: String,
    val aspects: Set<String>,
    val heldItemId: String,
    val level: Int,
    val sourceType: String,
    val boxIndex: Int,
    val slotIndex: Int,
    val tagTypeId: String?,
    val isFainted: Boolean,
    val isMissing: Boolean,
    val hasEntity: Boolean,
    val phaseOrdinal: Int,
    val statusReasonOrdinal: Int,
    val statusDetail: String,
    val carriedItemCount: Int,
    val carriedSlotCount: Int,
    val cargoSummary: String,
    val assignmentModeOrdinal: Int,
    val allowFallback: Boolean,
    val masteryTierOrdinal: Int,
    val masteryJobs: Long
) {
    fun phase(): WorkerPhase? = WorkerPhase.entries.getOrNull(phaseOrdinal)

    fun statusReason(): WorkerStatusReason? = WorkerStatusReason.entries.getOrNull(statusReasonOrdinal)

    fun masteryTier(): MasteryTier = MasteryTier.entries.getOrNull(masteryTierOrdinal) ?: MasteryTier.NOVICE

    fun masteryLabel(): String {
        val tier = masteryTier()
        val next = tier.nextTier
        val tierName = masteryTierLabel(tier)
        return if (next != null) {
            Text.translatable("gui.cobblepalsworld.mastery.progress", tierName, masteryJobs, next.requiredJobs).string
        } else {
            Text.translatable("gui.cobblepalsworld.mastery.maxed", tierName, masteryJobs).string
        }
    }

    /** Item summary of carried cargo, or the translated "Cargo empty" when nothing is carried. */
    fun cargoLabel(): String = cargoSummary.ifBlank { Text.translatable("gui.cobblepalsworld.cargo_empty").string }

    fun assignmentMode(): WorkerAssignmentMode = WorkerAssignmentMode.fromOrdinal(assignmentModeOrdinal)

    fun sourceLabel(): String = when (sourceType) {
        CrewSourceType.PARTY.name -> Text.translatable("gui.cobblepalsworld.source.party_slot", slotIndex + 1).string
        CrewSourceType.PC.name -> Text.translatable("gui.cobblepalsworld.source.crew_pc_slot", boxIndex + 1, slotIndex + 1).string
        else -> Text.translatable("gui.cobblepalsworld.source.unknown").string
    }

    fun assignmentLabel(): String = assignmentModeLabel(assignmentMode(), allowFallback)

    fun statusLabel(): String = when {
        isMissing -> Text.translatable("status.cobblepalsworld.label.storage_moved").string
        isFainted -> Text.translatable("status.cobblepalsworld.label.fainted").string
        tagTypeId == null -> Text.translatable("status.cobblepalsworld.label.no_role").string
        // a job that can say why it's waiting beats a bare "Resting"
        statusDetail.startsWith(ROLE_REASON_PREFIX) -> Text.translatable(statusDetail).string
        else -> statusReason()?.text()?.string
            ?: Text.translatable(if (hasEntity) "status.cobblepalsworld.label.ready" else "status.cobblepalsworld.label.awaiting_spawn").string
    }

    /**
     * Translation key describing this member's current status in detail.
     * [statusDetail] itself carries a translation key supplied by the server.
     */
    fun statusDetailKey(): String = when {
        isMissing -> "status.cobblepalsworld.fallback.missing"
        isFainted -> "status.cobblepalsworld.fallback.fainted"
        statusDetail.isNotBlank() -> statusDetail
        tagTypeId == null -> "status.cobblepalsworld.fallback.no_role"
        !hasEntity -> "status.cobblepalsworld.fallback.awaiting_spawn"
        else -> "status.cobblepalsworld.fallback.ready"
    }

    fun isActive(): Boolean = !isMissing && !isFainted && tagTypeId != null && statusReason()?.kind == WorkerStatusKind.ACTIVE

    fun isBlocked(): Boolean = !isMissing && !isFainted && tagTypeId != null && statusReason()?.kind == WorkerStatusKind.BLOCKED

    fun isReady(): Boolean = !isMissing && !isFainted && tagTypeId != null && statusReason()?.kind == WorkerStatusKind.READY

    fun sortRank(): Int = when {
        isMissing -> 7
        isFainted -> 6
        tagTypeId == null -> 5
        isActive() -> 0
        isReady() -> 1
        carriedItemCount > 0 -> 2
        isBlocked() -> 3
        else -> 4
    }

    fun writeToBuf(buf: PacketByteBuf) {
        buf.writeUuid(pokemonId)
        buf.writeString(displayName)
        buf.writeString(species)
        buf.writeString(speciesIdentifier)
        buf.writeVarInt(aspects.size)
        aspects.forEach(buf::writeString)
        buf.writeString(heldItemId)
        buf.writeVarInt(level)
        buf.writeString(sourceType)
        buf.writeVarInt(boxIndex)
        buf.writeVarInt(slotIndex)
        buf.writeBoolean(tagTypeId != null)
        tagTypeId?.let(buf::writeString)
        buf.writeBoolean(isFainted)
        buf.writeBoolean(isMissing)
        buf.writeBoolean(hasEntity)
        buf.writeVarInt(phaseOrdinal)
        buf.writeVarInt(statusReasonOrdinal)
        buf.writeString(statusDetail)
        buf.writeVarInt(carriedItemCount)
        buf.writeVarInt(carriedSlotCount)
        buf.writeString(cargoSummary)
        buf.writeVarInt(assignmentModeOrdinal)
        buf.writeBoolean(allowFallback)
        buf.writeVarInt(masteryTierOrdinal)
        buf.writeVarLong(masteryJobs)
    }

    companion object {
        fun readFromBuf(buf: PacketByteBuf): CommandPostCrewMemberSnapshot = CommandPostCrewMemberSnapshot(
            pokemonId = buf.readUuid(),
            displayName = buf.readString(),
            species = buf.readString(),
            speciesIdentifier = buf.readString(),
            aspects = (0 until buf.readVarInt()).map { buf.readString() }.toSet(),
            heldItemId = buf.readString(),
            level = buf.readVarInt(),
            sourceType = buf.readString(),
            boxIndex = buf.readVarInt(),
            slotIndex = buf.readVarInt(),
            tagTypeId = if (buf.readBoolean()) buf.readString() else null,
            isFainted = buf.readBoolean(),
            isMissing = buf.readBoolean(),
            hasEntity = buf.readBoolean(),
            phaseOrdinal = buf.readVarInt(),
            statusReasonOrdinal = buf.readVarInt(),
            statusDetail = buf.readString(),
            carriedItemCount = buf.readVarInt(),
            carriedSlotCount = buf.readVarInt(),
            cargoSummary = buf.readString(),
            assignmentModeOrdinal = buf.readVarInt(),
            allowFallback = buf.readBoolean(),
            masteryTierOrdinal = buf.readVarInt(),
            masteryJobs = buf.readVarLong()
        )
    }
}

data class CommandPostCrewSnapshot(
    val routerPos: BlockPos,
    val members: List<CommandPostCrewMemberSnapshot>,
    val maxWorkers: Int,
    val assignedCount: Int,
    val activeCount: Int
) {
    fun writeToBuf(buf: PacketByteBuf) {
        buf.writeBlockPos(routerPos)
        buf.writeVarInt(members.size)
        members.forEach { it.writeToBuf(buf) }
        buf.writeVarInt(maxWorkers)
        buf.writeVarInt(assignedCount)
        buf.writeVarInt(activeCount)
    }

    companion object {
        fun readFromBuf(buf: PacketByteBuf): CommandPostCrewSnapshot = CommandPostCrewSnapshot(
            routerPos = buf.readBlockPos(),
            members = (0 until buf.readVarInt()).map { CommandPostCrewMemberSnapshot.readFromBuf(buf) },
            maxWorkers = buf.readVarInt(),
            assignedCount = buf.readVarInt(),
            activeCount = buf.readVarInt()
        )
    }
}
