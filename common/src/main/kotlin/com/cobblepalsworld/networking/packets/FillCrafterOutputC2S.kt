package com.cobblepalsworld.networking.packets

import com.cobblepalsworld.CobblePalsWorld
import com.cobblepalsworld.gui.filter.TagFilterScreenHandler
import com.cobblepalsworld.tag.TagType
import dev.architectury.networking.NetworkManager
import net.minecraft.item.ItemStack
import net.minecraft.network.RegistryByteBuf
import net.minecraft.network.codec.PacketCodec
import net.minecraft.network.packet.CustomPayload
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.util.Identifier

/** The recipe viewer's + button on a Crafter card: puts that recipe's output on the card. */
class FillCrafterOutputC2S(val syncId: Int, val output: ItemStack) : CustomPayload {
    override fun getId() = TYPE

    companion object {
        val TYPE = CustomPayload.Id<FillCrafterOutputC2S>(Identifier.of(CobblePalsWorld.MODID, "fill_crafter_output"))
        val CODEC = object : PacketCodec<RegistryByteBuf, FillCrafterOutputC2S> {
            override fun encode(buf: RegistryByteBuf, value: FillCrafterOutputC2S) {
                buf.writeVarInt(value.syncId)
                ItemStack.PACKET_CODEC.encode(buf, value.output)
            }

            override fun decode(buf: RegistryByteBuf) = FillCrafterOutputC2S(buf.readVarInt(), ItemStack.PACKET_CODEC.decode(buf))
        }

        fun handle(payload: FillCrafterOutputC2S, context: NetworkManager.PacketContext) {
            context.queue {
                val player = context.player as? ServerPlayerEntity ?: return@queue
                val menu = player.currentScreenHandler as? TagFilterScreenHandler ?: return@queue
                if (menu.syncId != payload.syncId || menu.tagType != TagType.CRAFTER) return@queue
                menu.copyToFirstFreeGhost(payload.output)
            }
        }
    }
}
