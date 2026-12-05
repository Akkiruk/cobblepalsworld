package com.cobblepalsworld.behavior.behaviors

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity
import com.cobblepalsworld.behavior.WorkContext
import com.cobblepalsworld.behavior.WorkResult
import com.cobblepalsworld.behavior.behaviors.world.TripPlanner
import com.cobblepalsworld.behavior.behaviors.world.TripStep
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleBehavior
import com.cobblepalsworld.behavior.behaviors.world.WorldRoleSupport
import com.cobblepalsworld.behavior.state.WorkerState
import com.cobblepalsworld.config.ConfigManager
import com.cobblepalsworld.logistics.core.TripPlan
import com.cobblepalsworld.logistics.mc.Endpoints
import com.cobblepalsworld.logistics.mc.toPos
import com.cobblepalsworld.platform.DropCapture
import com.cobblepalsworld.tag.TagInstance
import com.cobblepalsworld.tag.RoleHints
import com.cobblepalsworld.tag.TagType
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.mob.MobEntity
import net.minecraft.entity.mob.Monster
import net.minecraft.entity.passive.TameableEntity
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box

/**
 * Fights mobs around the Command Post and brings their drops home. With no spawn eggs on the card
 * it goes after hostile mobs; spawn eggs pick exactly what it hunts, and then it leaves babies alone
 * so animal pens keep breeding. Named and tamed mobs are always left alone.
 * Hits count as the owner's, so mobs drop what they would for a player and XP orbs fall where they die.
 */
object FighterBehavior : WorldRoleBehavior() {
    override val tagType = TagType.FIGHTER
    override val defaultRange get() = ConfigManager.config.getTagConfig(tagType).range
    override fun idleRetryTicks(tag: TagInstance, state: WorkerState): Long = 40L

    private const val REACH = 3.5

    override fun plan(ctx: WorkContext): TripPlan? {
        val carried = WorldRoleSupport.carried(ctx.cargo)
        val budget = effectiveMaxItems(ctx.tag, ctx.state)
        if (carried >= budget) return TripPlan.of(TripPlan.Leg.Unload(ctx.post.toPos()))

        val range = effectiveRange(ctx.tag, ctx.state).toDouble()
        val p = ctx.post
        val box = Box(p.x - range, p.y - range / 2.0, p.z - range, p.x + range + 1, p.y + range / 2.0 + 1, p.z + range + 1)
        val mob = ctx.world.getEntitiesByClass(LivingEntity::class.java, box) { huntable(it, ctx.tag) }
            .minByOrNull { it.squaredDistanceTo(ctx.entity) }
        val target = mob?.blockPos?.takeIf { Endpoints.isLoaded(ctx.world, it) }

        // drops are unknown until the kill, so only go out with a free slot. A barrier is never carried, so it only fits an empty one
        val freeSlot = WorldRoleSupport.hasRoomFor(ctx.cargo, ItemStack(Items.BARRIER))
        return when (TripPlanner.nextStep(target != null, carried, budget, freeSlot)) {
            TripStep.ACT -> TripPlan.of(TripPlan.Leg.Act(target!!.toImmutable().toPos()))
            TripStep.UNLOAD -> TripPlan.of(TripPlan.Leg.Unload(ctx.post.toPos()))
            TripStep.IDLE -> {
                ctx.state.idleDetail = "status.cobblepalsworld.detail.fighter_no_mobs"
                null
            }
        }
    }

    override fun act(ctx: WorkContext, leg: TripPlan.Leg): WorkResult {
        if (leg is TripPlan.Leg.Unload) return WorldRoleSupport.unloadToPost(ctx)
        if (leg !is TripPlan.Leg.Act) return WorkResult.Done(false)

        val mob = ctx.world.getEntitiesByClass(LivingEntity::class.java, ctx.entity.boundingBox.expand(REACH)) { huntable(it, ctx.tag) }
            .minByOrNull { it.squaredDistanceTo(ctx.entity) } ?: return WorkResult.Done(false)

        val actor = WorldRoleSupport.actorAt(ctx, mob.blockPos)
        // stronger pokemon hit harder: about 3 at level 1, 9 at 50, 15 at 100
        val damage = 3f + ctx.entity.pokemon.level / 8f
        val world = ctx.world
        val captured = DropCapture.around(world, mob.blockPos, 2.5) {
            mob.damage(world.damageSources.playerAttack(actor), damage)
        }
        if (mob.isAlive) {
            mob.takeKnockback(0.3, ctx.entity.x - mob.x, ctx.entity.z - mob.z)
            // the actor isn't really there, so nothing should chase or shoot at it
            if (mob is MobEntity && mob.target === actor) mob.target = null
            if (mob.attacker === actor) mob.attacker = null
        }
        if (captured.drops.isNotEmpty()) WorldRoleSupport.stash(ctx, WorldRoleSupport.views(captured.drops), mob.blockPos)
        WorldRoleSupport.grantXp(ctx, captured.xp)
        return WorkResult.Done(true)
    }

    override fun targetValid(world: ServerWorld, pos: BlockPos, tag: TagInstance): Boolean {
        if (!Endpoints.isLoaded(world, pos)) return false
        return world.getEntitiesByClass(LivingEntity::class.java, Box(pos).expand(4.0)) { huntable(it, tag) }.isNotEmpty()
    }

    private fun huntable(mob: LivingEntity, tag: TagInstance): Boolean {
        if (!mob.isAlive || mob.isRemoved || mob is PlayerEntity || mob is PokemonEntity) return false
        if (mob.hasCustomName() || (mob is TameableEntity && mob.isTamed)) return false
        val eggs = RoleHints.huntedTypes(tag.filter.items)
        if (eggs.isEmpty()) return mob is Monster
        return mob.type in eggs && !mob.isBaby
    }
}
