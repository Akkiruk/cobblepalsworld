package com.cobblepalsworld.networking.packets

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblepalsworld.CobblePalsWorld
import com.cobblepalsworld.gui.assignment.PokemonTagScreenHandler
import dev.architectury.networking.NetworkManager
import net.minecraft.network.RegistryByteBuf
import net.minecraft.network.codec.PacketCodec
import net.minecraft.network.packet.CustomPayload
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.util.Identifier
import java.util.UUID

// sent from the Cobblemon interact wheel, entityId is the PokemonEntity's uuid
class OpenPokemonTagsC2S(val entityId: UUID) : CustomPayload {
    override fun getId() = TYPE

    companion object {
        val TYPE = CustomPayload.Id<OpenPokemonTagsC2S>(Identifier.of(CobblePalsWorld.MODID, "open_pokemon_tags"))
        val CODEC = object : PacketCodec<RegistryByteBuf, OpenPokemonTagsC2S> {
            override fun encode(buf: RegistryByteBuf, value: OpenPokemonTagsC2S) {
                buf.writeUuid(value.entityId)
            }

            override fun decode(buf: RegistryByteBuf) = OpenPokemonTagsC2S(buf.readUuid())
        }

        fun handle(payload: OpenPokemonTagsC2S, context: NetworkManager.PacketContext) {
            context.queue {
                val player = context.player as? ServerPlayerEntity ?: return@queue
                val entity = player.serverWorld.getEntity(payload.entityId) as? PokemonEntity ?: return@queue
                if (entity.pokemon.getOwnerUUID() != player.uuid || entity.squaredDistanceTo(player) > 100.0) return@queue
                PokemonTagScreenHandler.open(player, entity.pokemon.uuid)
            }
        }
    }
}
