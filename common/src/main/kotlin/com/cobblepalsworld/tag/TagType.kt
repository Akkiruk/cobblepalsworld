package com.cobblepalsworld.tag

import net.minecraft.particle.ParticleEffect
import net.minecraft.sound.SoundEvent
import net.minecraft.util.Formatting

enum class BindingMode {
    NONE,
    CONTAINER,
    POSITION,
    AREA,
}

// only the saved id lives here, the rest is in TagTypeDefinition
enum class TagType(val id: String) {
    BREAKER("breaker"),

    HARVESTER("harvester"),
    VACUUM("vacuum"),

    SENDER("sender"),
    PULLER("puller"),
    DISTRIBUTOR("distributor"),
    DROPPER("dropper"),
    VOID("void"),

    ACTIVATOR("activator"),
    CRAFTER("crafter"),
    FIGHTER("fighter"),
    ;

    val definition: TagTypeDefinition get() = TagTypeDefinitions.get(this)

    val bindingMode: BindingMode get() = definition.bindingMode
    val usesFilter: Boolean get() = definition.usesFilter
    val supportsTargetList: Boolean get() = definition.supportsTargetList
    val simpleFilter: Boolean get() = definition.simpleFilter
    val usesKeep: Boolean get() = definition.usesKeep
    val description: String get() = definition.description
    val color: Formatting get() = definition.color
    val arrivalParticle: ParticleEffect get() = definition.arrivalParticle
    val workParticle: ParticleEffect get() = definition.workParticle
    val workSound: SoundEvent get() = definition.workSound
    val family: TagRoleFamily get() = definition.family

    val supportsBinding: Boolean get() = bindingMode != BindingMode.NONE

    companion object {
        private val byId: Map<String, TagType> = TagType.entries.associateBy { it.id }
        fun fromId(id: String): TagType? = byId[id]
    }
}
