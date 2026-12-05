package com.cobblepalsworld.platform

import com.mojang.authlib.GameProfile
import net.minecraft.entity.Entity
import net.minecraft.entity.ExperienceOrbEntity
import net.minecraft.entity.ItemEntity
import net.minecraft.item.ItemStack
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.Hand
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import java.util.UUID

sealed interface BreakResult {
    data class Broken(val drops: List<ItemStack>, val xp: Int) : BreakResult
    /** A protection hook (claim, spawn protection, loader event) refused. Nothing changed. */
    data object Denied : BreakResult
    /** Nothing to break, or the break path did not remove the block. */
    data object Failed : BreakResult
}

/**
 * World-touching actions that differ per loader. Everything a worker does to the world goes through
 * an actor carrying the owner's UUID and name, so claim mods attribute it correctly.
 */
interface WorldActionPlatform {
    /** A fake player carrying the owner's UUID and name. Its position is wherever the caller puts it. */
    fun actorFor(world: ServerWorld, owner: GameProfile): ServerPlayerEntity

    /**
     * True if the loader's protection hooks would allow this actor to modify the block. Fires the
     * loader's break event as a probe; use it for placements (replant), not before [breakBlock].
     */
    fun mayModify(actor: ServerPlayerEntity, pos: BlockPos): Boolean

    /**
     * Runs the real break path (loader break events, loot, block-entity cleanup) as [actor] holding
     * [tool], and returns the drops and XP instead of spawning them. The actor's main hand is restored.
     *
     * Only the vanilla checks run up front; the loader's break event fires once, inside
     * tryBreakBlock, so claim mods see exactly one event. A refused break reports Denied.
     */
    fun breakBlock(actor: ServerPlayerEntity, pos: BlockPos, tool: ItemStack): BreakResult {
        val world = actor.serverWorld
        if (world.getBlockState(pos).isAir) return BreakResult.Failed
        if (!vanillaMayModify(actor, pos)) return BreakResult.Denied

        val previous = actor.getStackInHand(Hand.MAIN_HAND)
        actor.setStackInHand(Hand.MAIN_HAND, tool.copy())
        try {
            var broken = false
            val captured = DropCapture.around(world, pos) {
                broken = actor.interactionManager.tryBreakBlock(pos)
            }
            if (!broken) {
                // Anything that still spawned belongs to the world, not to us: put it back.
                captured.respawn(world, pos)
                return if (world.getBlockState(pos).isAir) BreakResult.Failed else BreakResult.Denied
            }
            return BreakResult.Broken(captured.drops, captured.xp)
        } finally {
            actor.setStackInHand(Hand.MAIN_HAND, previous)
        }
    }

    /** Spawn protection, world border, and game-mode restrictions. Loader events are not fired. */
    fun vanillaMayModify(actor: ServerPlayerEntity, pos: BlockPos): Boolean {
        val world = actor.serverWorld
        if (!actor.canModifyBlocks()) return false
        if (!world.canPlayerModifyAt(actor, pos)) return false
        return !actor.isBlockBreakingRestricted(world, pos, actor.interactionManager.gameMode)
    }

    fun useItemOnBlock(player: ServerPlayerEntity, world: ServerWorld, stack: ItemStack, hitResult: BlockHitResult): Boolean =
        player.interactionManager.interactBlock(player, world, stack, Hand.MAIN_HAND, hitResult).isAccepted

    fun useItem(player: ServerPlayerEntity, world: ServerWorld, stack: ItemStack): Boolean =
        player.interactionManager.interactItem(player, world, stack, Hand.MAIN_HAND).isAccepted

    fun interactEntity(player: ServerPlayerEntity, target: Entity): Boolean =
        player.interact(target, Hand.MAIN_HAND).isAccepted
}

/** Holder set from each loader entrypoint, beside Endpoints.platform. */
object WorldActions {
    /** The profile world actions run as when a post has no owner. */
    val DEFAULT_PROFILE = GameProfile(UUID.fromString("6a3b2c1d-0e4f-4a5b-9c8d-7e6f5a4b3c2d"), "[CobblePals]")

    lateinit var platform: WorldActionPlatform

    fun isReady(): Boolean = ::platform.isInitialized
}

/**
 * Captures the item and XP entities a synchronous world action spawns around [pos] by diffing the
 * entities present before and after. Captured entities are discarded; their stacks and XP are returned.
 * XP that merges into an orb that already existed is not captured (it stays in the world).
 */
object DropCapture {
    class Captured(val drops: List<ItemStack>, val xp: Int) {
        fun respawn(world: ServerWorld, pos: BlockPos) {
            for (stack in drops) {
                val entity = ItemEntity(world, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, stack)
                entity.setToDefaultPickupDelay()
                world.spawnEntity(entity)
            }
            if (xp > 0) ExperienceOrbEntity.spawn(world, net.minecraft.util.math.Vec3d.ofCenter(pos), xp)
        }
    }

    fun around(world: ServerWorld, pos: BlockPos, radius: Double = 1.5, action: () -> Unit): Captured {
        val box = Box(pos).expand(radius)
        val itemsBefore = world.getEntitiesByClass(ItemEntity::class.java, box) { true }.mapTo(HashSet()) { it.id }
        val orbsBefore = world.getEntitiesByClass(ExperienceOrbEntity::class.java, box) { true }.mapTo(HashSet()) { it.id }

        action()

        val drops = ArrayList<ItemStack>()
        for (entity in world.getEntitiesByClass(ItemEntity::class.java, box) { it.id !in itemsBefore && !it.isRemoved }) {
            val stack = entity.stack
            if (!stack.isEmpty) drops += stack.copy()
            entity.discard()
        }
        var xp = 0
        for (orb in world.getEntitiesByClass(ExperienceOrbEntity::class.java, box) { it.id !in orbsBefore && !it.isRemoved }) {
            xp += orb.experienceAmount
            orb.discard()
        }
        return Captured(drops, xp)
    }
}
