package com.cobblepalsworld.behavior.behaviors.world

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblepalsworld.behavior.TagExecutionEngine
import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.behaviors.logistics.DepositLogic
import com.cobblepalsworld.behavior.behaviors.logistics.DepositOutcome
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.state.WorkerStatusReason
import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.ItemView
import com.cobblepalsworld.logistics.core.Mode
import com.cobblepalsworld.logistics.core.Transfers
import com.cobblepalsworld.logistics.mc.AccessIntent
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.McItemKey
import com.cobblepalsworld.platform.WorldActions
import com.mojang.authlib.GameProfile
import net.minecraft.command.argument.EntityAnchorArgumentType
import net.minecraft.entity.Entity
import net.minecraft.entity.ExperienceOrbEntity
import net.minecraft.entity.vehicle.VehicleInventory
import net.minecraft.item.ItemStack
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d

/** Minecraft-side helpers shared by the four world roles. */
object WorldRoleSupport {
    const val DETAIL_PROTECTED = "status.cobblepalsworld.detail.target_protected"
    const val DETAIL_POST_FULL = "status.cobblepalsworld.detail.post_full_holding"
    const val DETAIL_NO_EFFECT = "status.cobblepalsworld.detail.activator_no_effect"

    fun carried(cargo: ItemEndpoint): Int = cargo.contents().sumOf { it.amount.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /** True if cargo would take at least one of [stack]'s kind. Empty stacks fall back to "anything carried below budget". */
    fun hasRoomFor(cargo: ItemEndpoint, stack: ItemStack): Boolean {
        val key = McItemKey.ofOrNull(stack) ?: return true
        return Transfers.capacityFor(cargo, key, 1) > 0
    }

    fun views(stacks: List<ItemStack>): List<ItemView> =
        stacks.filterNot { it.isEmpty }.map { ItemView(McItemKey.of(it), it.count) }

    /** Stores world-action results in cargo; whatever does not fit drops at [at]. */
    fun stash(ctx: WorkContext, drops: List<ItemView>, at: BlockPos): Int =
        Stash.intoCargo(ctx.cargo, drops, Endpoints.worldDrop(ctx.world, Vec3d.ofCenter(at)))

    /** The owner's actor, standing where the worker stands and looking at [target]. */
    fun actorAt(ctx: WorkContext, target: BlockPos): ServerPlayerEntity {
        val actor = WorldActions.platform.actorFor(ctx.world, ctx.owner)
        place(actor, ctx.entity, target)
        return actor
    }

    fun place(actor: ServerPlayerEntity, entity: PokemonEntity, target: BlockPos) {
        actor.refreshPositionAndAngles(entity.x, entity.y, entity.z, entity.yaw, entity.pitch)
        actor.lookAt(EntityAnchorArgumentType.EntityAnchor.EYES, Vec3d.ofCenter(target))
    }

    fun onlineOwner(world: ServerWorld, owner: GameProfile): ServerPlayerEntity? =
        world.server.playerManager.getPlayer(owner.id)

    /** XP goes to the owner if online, otherwise it is left as orbs at the Command Post. Never deleted. */
    fun grantXp(ctx: WorkContext, xp: Int) {
        if (xp <= 0) return
        val player = onlineOwner(ctx.world, ctx.owner)
        if (player != null) player.addExperience(xp)
        else ExperienceOrbEntity.spawn(ctx.world, Vec3d.ofCenter(ctx.post).add(0.0, 0.6, 0.0), xp)
    }

    /**
     * The shared Unload leg: cargo into the Command Post (topped up to the card's amount with the
     * Regulator), then a nearby storage minecart with Pushing. Whatever is left is held and
     * reported (Blocked); nothing is ever dropped because the post is full. Delivering does not
     * count as a job of its own: the breaks, harvests and pickups already did.
     */
    fun unloadToPost(ctx: WorkContext): WorkResult {
        if (carried(ctx.cargo) <= 0) return WorkResult.Done(false)
        val post = Endpoints.at(ctx.world, ctx.post, AccessIntent.INSERT, ctx.entity.blockPos)
        val tag = ctx.tag
        val regulate = if (tag.augments.isRegulator()) tag.settings.regulatorAmount.coerceAtLeast(1) else null
        val outcome = DepositLogic.deposit(
            cargo = ctx.cargo,
            post = post,
            regulateTo = regulate,
            pushTarget = { if (tag.augments.canPushToEntities()) nearestCart(ctx) else null },
            overflow = Endpoints.worldDrop(ctx.world, ctx.entity.pos)
        )
        return when (outcome) {
            DepositOutcome.DELIVERED -> WorkResult.Done(false)
            DepositOutcome.PARTIAL, DepositOutcome.FULL -> {
                ctx.state.setStatus(WorkerStatusReason.NO_DEPOSIT,
                    if (post == null) "status.cobblepalsworld.detail.no_deposit_lost" else DETAIL_POST_FULL)
                WorkResult.Blocked
            }
        }
    }

    private fun nearestCart(ctx: WorkContext): ItemEndpoint? {
        val origin = ctx.post
        val box = Box(origin).expand(TagExecutionEngine.effectiveRange(ctx.tag, ctx.state).toDouble())
        return ctx.world.getEntitiesByClass(Entity::class.java, box) { it.isAlive && it is VehicleInventory }
            .sortedBy { it.squaredDistanceTo(origin.x + 0.5, origin.y + 0.5, origin.z + 0.5) }
            .firstNotNullOfOrNull { Endpoints.of(it) }
    }

    /** Moves everything the actor holds (any slot) into cargo; leftovers drop at the worker. Closes any open screen first. */
    fun sweepActor(ctx: WorkContext, actor: ServerPlayerEntity) {
        if (actor.currentScreenHandler !== actor.playerScreenHandler) actor.closeHandledScreen()
        val inv = actor.inventory
        val back = ArrayList<ItemView>()
        for (slot in 0 until inv.size()) {
            val stack = inv.getStack(slot)
            if (stack.isEmpty) continue
            back += ItemView(McItemKey.of(stack), stack.count)
            inv.setStack(slot, ItemStack.EMPTY)
        }
        if (back.isNotEmpty()) Stash.intoCargo(ctx.cargo, back, Endpoints.worldDrop(ctx.world, ctx.entity.pos))
    }

    /** Takes up to one stack of [key] out of cargo as a real ItemStack. */
    fun takeStack(cargo: ItemEndpoint, key: McItemKey): ItemStack {
        val n = cargo.extract(key, key.maxStackSize.coerceAtLeast(1), Mode.COMMIT)
        cargo.flush()
        return key.toStack(n)
    }
}
