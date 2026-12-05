package com.cobblepalsworld.gui.crew

import net.minecraft.network.PacketByteBuf
import net.minecraft.text.Text
import java.util.UUID

enum class CrewSourceType(val labelKey: String) {
    PARTY("gui.cobblepalsworld.source_type.party"),
    PC("gui.cobblepalsworld.source_type.pc");

    val label: String get() = Text.translatable(labelKey).string

    companion object {
        fun fromOrdinal(ordinal: Int): CrewSourceType = entries.getOrNull(ordinal) ?: PARTY
    }
}

data class CrewSourcePokemonSnapshot(
    val pokemonId: UUID,
    val sourceType: CrewSourceType,
    val boxIndex: Int,
    val slotIndex: Int,
    val displayName: String,
    val species: String,
    val speciesIdentifier: String,
    val aspects: Set<String>,
    val heldItemId: String,
    val level: Int,
    val isFainted: Boolean,
    val isCrewMember: Boolean,
    val tagTypeId: String?,
    /** Translation key (or blank) for this Pokemon's work status at this post. */
    val workStatus: String,
    /** Total carried item count; 0 when the worker carries nothing. */
    val cargoCount: Int,
    val isAvailable: Boolean,
    /** Translation key (or blank) explaining why this Pokemon cannot join the crew. */
    val unavailableReason: String
) {
    fun sourceLabel(): String = when (sourceType) {
        CrewSourceType.PARTY -> Text.translatable("gui.cobblepalsworld.source.party_slot", slotIndex + 1).string
        CrewSourceType.PC -> Text.translatable("gui.cobblepalsworld.source.pc_slot", boxIndex + 1, slotIndex + 1).string
    }

    fun statusLabel(): String = when {
        isFainted -> Text.translatable("status.cobblepalsworld.label.fainted").string
        isCrewMember && workStatus.isNotBlank() -> Text.translatable(workStatus).string
        !isAvailable -> Text.translatable(unavailableReason.ifBlank { "status.cobblepalsworld.label.unavailable" }).string
        else -> Text.translatable("status.cobblepalsworld.label.ready").string
    }

    /** Short cargo line such as "Cargo 12", or blank when nothing is carried. */
    fun cargoLabel(): String = if (cargoCount > 0) Text.translatable("gui.cobblepalsworld.cargo_count", cargoCount).string else ""

    fun writeToBuf(buf: PacketByteBuf) {
        buf.writeUuid(pokemonId)
        buf.writeVarInt(sourceType.ordinal)
        buf.writeVarInt(boxIndex)
        buf.writeVarInt(slotIndex)
        buf.writeString(displayName)
        buf.writeString(species)
        buf.writeString(speciesIdentifier)
        buf.writeVarInt(aspects.size)
        aspects.forEach(buf::writeString)
        buf.writeString(heldItemId)
        buf.writeVarInt(level)
        buf.writeBoolean(isFainted)
        buf.writeBoolean(isCrewMember)
        buf.writeBoolean(tagTypeId != null)
        tagTypeId?.let(buf::writeString)
        buf.writeString(workStatus)
        buf.writeVarInt(cargoCount)
        buf.writeBoolean(isAvailable)
        buf.writeString(unavailableReason)
    }

    companion object {
        fun readFromBuf(buf: PacketByteBuf): CrewSourcePokemonSnapshot = CrewSourcePokemonSnapshot(
            pokemonId = buf.readUuid(),
            sourceType = CrewSourceType.fromOrdinal(buf.readVarInt()),
            boxIndex = buf.readVarInt(),
            slotIndex = buf.readVarInt(),
            displayName = buf.readString(),
            species = buf.readString(),
            speciesIdentifier = buf.readString(),
            aspects = (0 until buf.readVarInt()).map { buf.readString() }.toSet(),
            heldItemId = buf.readString(),
            level = buf.readVarInt(),
            isFainted = buf.readBoolean(),
            isCrewMember = buf.readBoolean(),
            tagTypeId = if (buf.readBoolean()) buf.readString() else null,
            workStatus = buf.readString(),
            cargoCount = buf.readVarInt(),
            isAvailable = buf.readBoolean(),
            unavailableReason = buf.readString()
        )
    }
}

data class CrewSourceSlotSnapshot(
    val sourceType: CrewSourceType,
    val boxIndex: Int,
    val slotIndex: Int,
    val pokemon: CrewSourcePokemonSnapshot?
) {
    fun writeToBuf(buf: PacketByteBuf) {
        buf.writeVarInt(sourceType.ordinal)
        buf.writeVarInt(boxIndex)
        buf.writeVarInt(slotIndex)
        buf.writeBoolean(pokemon != null)
        pokemon?.writeToBuf(buf)
    }

    companion object {
        fun readFromBuf(buf: PacketByteBuf): CrewSourceSlotSnapshot {
            val sourceType = CrewSourceType.fromOrdinal(buf.readVarInt())
            val boxIndex = buf.readVarInt()
            val slotIndex = buf.readVarInt()
            val pokemon = if (buf.readBoolean()) CrewSourcePokemonSnapshot.readFromBuf(buf) else null
            return CrewSourceSlotSnapshot(sourceType, boxIndex, slotIndex, pokemon)
        }
    }
}

data class CrewSourceBoxSnapshot(
    val boxIndex: Int,
    val label: String,
    val slots: List<CrewSourceSlotSnapshot>
) {
    val occupiedCount: Int get() = slots.count { it.pokemon != null }

    fun writeToBuf(buf: PacketByteBuf) {
        buf.writeVarInt(boxIndex)
        buf.writeString(label)
        buf.writeVarInt(slots.size)
        slots.forEach { it.writeToBuf(buf) }
    }

    companion object {
        fun readFromBuf(buf: PacketByteBuf): CrewSourceBoxSnapshot {
            val boxIndex = buf.readVarInt()
            val label = buf.readString()
            return CrewSourceBoxSnapshot(
                boxIndex = boxIndex,
                label = label,
                slots = (0 until buf.readVarInt()).map { CrewSourceSlotSnapshot.readFromBuf(buf) }
            )
        }
    }
}

data class CrewSourceSnapshot(
    val sourceType: CrewSourceType,
    val boxCount: Int,
    val slotCount: Int,
    val boxes: List<CrewSourceBoxSnapshot>
) {
    val entries: List<CrewSourcePokemonSnapshot> get() = boxes.flatMap { box -> box.slots.mapNotNull { it.pokemon } }

    fun writeToBuf(buf: PacketByteBuf) {
        buf.writeVarInt(sourceType.ordinal)
        buf.writeVarInt(boxCount)
        buf.writeVarInt(slotCount)
        buf.writeVarInt(boxes.size)
        boxes.forEach { it.writeToBuf(buf) }
    }

    companion object {
        fun readFromBuf(buf: PacketByteBuf): CrewSourceSnapshot {
            val sourceType = CrewSourceType.fromOrdinal(buf.readVarInt())
            val boxCount = buf.readVarInt()
            val slotCount = buf.readVarInt()
            return CrewSourceSnapshot(
                sourceType = sourceType,
                boxCount = boxCount,
                slotCount = slotCount,
                boxes = (0 until buf.readVarInt()).map { CrewSourceBoxSnapshot.readFromBuf(buf) }
            )
        }
    }
}