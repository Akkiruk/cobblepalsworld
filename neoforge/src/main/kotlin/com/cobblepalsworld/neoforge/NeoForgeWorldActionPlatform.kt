package com.cobblepalsworld.neoforge

import com.cobblepalsworld.platform.WorldActionPlatform
import com.mojang.authlib.GameProfile
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.neoforged.neoforge.common.CommonHooks
import net.neoforged.neoforge.common.util.FakePlayerFactory

/**
 * NeoForge world actions. breakBlock comes from the interface: tryBreakBlock fires
 * BlockEvent.BreakEvent through CommonHooks, and drops go through BlockDropsEvent before spawning.
 */
object NeoForgeWorldActionPlatform : WorldActionPlatform {
    override fun actorFor(world: ServerWorld, owner: GameProfile): ServerPlayerEntity = FakePlayerFactory.get(world, owner)

    override fun mayModify(actor: ServerPlayerEntity, pos: BlockPos): Boolean {
        if (!vanillaMayModify(actor, pos)) return false
        val world = actor.serverWorld
        val state = world.getBlockState(pos)
        return !CommonHooks.fireBlockBreak(world, actor.interactionManager.gameMode, actor, pos, state).isCanceled
    }
}
