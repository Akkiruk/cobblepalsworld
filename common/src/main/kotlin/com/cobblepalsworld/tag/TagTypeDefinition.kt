package com.cobblepalsworld.tag

import net.minecraft.particle.ParticleEffect
import net.minecraft.particle.ParticleTypes
import net.minecraft.sound.SoundEvent
import net.minecraft.sound.SoundEvents
import net.minecraft.util.Formatting

data class TagTypeDefinition(
    val id: String,
    val family: TagRoleFamily,
    val bindingMode: BindingMode = BindingMode.NONE,
    val usesFilter: Boolean = true,
    val supportsTargetList: Boolean = false,
    /** Ghost slots only, no allow/block, NBT or match rules (those would do nothing for the role). */
    val simpleFilter: Boolean = false,
    /** Shows the Keep amount on the card. */
    val usesKeep: Boolean = supportsTargetList,
    val description: String,
    val color: Formatting = Formatting.WHITE,
    val arrivalParticle: ParticleEffect = ParticleTypes.HAPPY_VILLAGER,
    val workParticle: ParticleEffect = ParticleTypes.HAPPY_VILLAGER,
    val workSound: SoundEvent = SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP
)

// every TagType gets its definition here at class load, so get() never misses
object TagTypeDefinitions {
    private val definitions = java.util.concurrent.ConcurrentHashMap<TagType, TagTypeDefinition>()

    init {
        register(
            TagType.BREAKER, TagTypeDefinition(
                id = "breaker",
                family = TagRoleFamily.Gathering,
                bindingMode = BindingMode.POSITION,
                description = "Breaks one exact bound block, then returns the drops to the Command Post",
                color = Formatting.RED,
                arrivalParticle = ParticleTypes.CRIT,
                workParticle = ParticleTypes.EXPLOSION,
                workSound = SoundEvents.BLOCK_STONE_BREAK
            )
        )
        register(
            TagType.HARVESTER, TagTypeDefinition(
                id = "harvester",
                family = TagRoleFamily.Gathering,
                bindingMode = BindingMode.AREA,
                description = "Harvests ripe crops, berries and apricorns inside the work box and brings them to the Command Post",
                usesFilter = false,
                color = Formatting.DARK_GREEN,
                arrivalParticle = ParticleTypes.HAPPY_VILLAGER,
                workParticle = ParticleTypes.COMPOSTER,
                workSound = SoundEvents.BLOCK_CROP_BREAK
            )
        )
        register(
            TagType.VACUUM, TagTypeDefinition(
                id = "vacuum",
                family = TagRoleFamily.Gathering,
                description = "Collects dropped items near the Command Post into its buffer",
                color = Formatting.AQUA,
                arrivalParticle = ParticleTypes.PORTAL,
                workParticle = ParticleTypes.PORTAL,
                workSound = SoundEvents.ENTITY_ITEM_PICKUP
            )
        )
        register(
            TagType.SENDER, TagTypeDefinition(
                id = "sender",
                family = TagRoleFamily.Logistics,
                bindingMode = BindingMode.CONTAINER,
                description = "Sends filtered items from the Command Post buffer to one bound container",
                color = Formatting.LIGHT_PURPLE,
                arrivalParticle = ParticleTypes.ENCHANT,
                workParticle = ParticleTypes.ENCHANT,
                workSound = SoundEvents.BLOCK_CHEST_CLOSE
            )
        )
        register(
            TagType.PULLER, TagTypeDefinition(
                id = "puller",
                family = TagRoleFamily.Logistics,
                bindingMode = BindingMode.CONTAINER,
                description = "Pulls filtered items from one bound container into the Command Post buffer",
                color = Formatting.BLUE,
                arrivalParticle = ParticleTypes.ENCHANT,
                workParticle = ParticleTypes.ENCHANT,
                workSound = SoundEvents.BLOCK_CHEST_OPEN
            )
        )
        register(
            TagType.DISTRIBUTOR, TagTypeDefinition(
                id = "distributor",
                family = TagRoleFamily.Logistics,
                bindingMode = BindingMode.CONTAINER,
                supportsTargetList = true,
                description = "Distributes filtered items from the Command Post buffer across multiple containers",
                color = Formatting.DARK_PURPLE,
                arrivalParticle = ParticleTypes.ENCHANT,
                workParticle = ParticleTypes.ENCHANT,
                workSound = SoundEvents.BLOCK_BARREL_OPEN
            )
        )
        register(
            TagType.DROPPER, TagTypeDefinition(
                id = "dropper",
                family = TagRoleFamily.Logistics,
                bindingMode = BindingMode.POSITION,
                description = "Drops matching items from the Command Post buffer at a bound location",
                color = Formatting.DARK_GRAY,
                arrivalParticle = ParticleTypes.SMOKE,
                workParticle = ParticleTypes.SMOKE,
                workSound = SoundEvents.ENTITY_ITEM_FRAME_REMOVE_ITEM
            )
        )
        register(
            TagType.VOID, TagTypeDefinition(
                id = "void",
                family = TagRoleFamily.Logistics,
                description = "Deletes matching items directly from the Command Post buffer",
                color = Formatting.DARK_RED,
                arrivalParticle = ParticleTypes.LARGE_SMOKE,
                workParticle = ParticleTypes.LARGE_SMOKE,
                workSound = SoundEvents.BLOCK_LAVA_EXTINGUISH
            )
        )
        register(
            TagType.ACTIVATOR, TagTypeDefinition(
                id = "activator",
                family = TagRoleFamily.Interaction,
                bindingMode = BindingMode.POSITION,
                description = "Right-clicks one exact bound target with filtered items from the Command Post buffer",
                color = Formatting.YELLOW,
                arrivalParticle = ParticleTypes.WAX_ON,
                workParticle = ParticleTypes.WAX_ON,
                workSound = SoundEvents.BLOCK_DISPENSER_DISPENSE
            )
        )
        register(
            TagType.CRAFTER, TagTypeDefinition(
                id = "crafter",
                family = TagRoleFamily.Interaction,
                simpleFilter = true,
                usesKeep = true,
                description = "Crafts things out of what the Command Post holds",
                color = Formatting.GOLD,
                arrivalParticle = ParticleTypes.WAX_ON,
                workParticle = ParticleTypes.WAX_OFF,
                workSound = SoundEvents.BLOCK_WOOD_PLACE
            )
        )
        register(
            TagType.FIGHTER, TagTypeDefinition(
                id = "fighter",
                family = TagRoleFamily.Gathering,
                simpleFilter = true,
                description = "Fights mobs near the Command Post and brings the drops back",
                color = Formatting.DARK_RED,
                arrivalParticle = ParticleTypes.CRIT,
                workParticle = ParticleTypes.SWEEP_ATTACK,
                workSound = SoundEvents.ENTITY_PLAYER_ATTACK_STRONG
            )
        )
    }

    private fun register(type: TagType, definition: TagTypeDefinition) {
        require(definition.id == type.id) { "Definition id '${definition.id}' does not match role id '${type.id}'" }
        definitions[type] = definition
    }

    fun get(type: TagType): TagTypeDefinition =
        definitions[type] ?: error("No definition registered for tag type '${type.id}'")
}
