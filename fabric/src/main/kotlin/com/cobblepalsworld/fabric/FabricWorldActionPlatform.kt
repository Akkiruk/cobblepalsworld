package com.cobblepalsworld.fabric

import com.cobblepalsworld.platform.WorldActionPlatform
import com.mojang.authlib.GameProfile
import net.fabricmc.fabric.api.entity.FakePlayer
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos

/**
 * Fabric world actions. breakBlock comes from the interface: tryBreakBlock fires
 * PlayerBlockBreakEvents.BEFORE/AFTER through Fabric API's own hook.
 */
object FabricWorldActionPlatform : WorldActionPlatform {
    override fun actorFor(world: ServerWorld, owner: GameProfile): ServerPlayerEntity = FakePlayer.get(world, owner)

    override fun mayModify(actor: ServerPlayerEntity, pos: BlockPos): Boolean {
        if (!vanillaMayModify(actor, pos)) return false
        val world = actor.serverWorld
        val state = world.getBlockState(pos)
        return PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(world, actor, pos, state, world.getBlockEntity(pos))
    }
}
