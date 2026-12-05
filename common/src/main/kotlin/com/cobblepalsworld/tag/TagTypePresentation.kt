package com.cobblepalsworld.tag

import net.minecraft.text.Text
import java.util.Locale

enum class TagRoleFamily(val labelKey: String) {
    Gathering("gui.cobblepalsworld.family.gathering"),
    Logistics("gui.cobblepalsworld.family.logistics"),
    Interaction("gui.cobblepalsworld.family.interaction");

    /** Translated short family name, e.g. "Gather". */
    val label: String get() = Text.translatable(labelKey).string
}

object TagTypePresentation {
    fun roleLabel(tagType: TagType): String {
        return tagType.name
            .lowercase(Locale.ROOT)
            .split('_')
            .joinToString(" ") { part -> part.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() } }
    }

    fun familyOf(tagType: TagType): TagRoleFamily = tagType.family

    fun bindingLabelKey(tagType: TagType): String {
        return when (tagType.bindingMode) {
            BindingMode.CONTAINER -> "tooltip.cobblepalsworld.bound_label.container"
            BindingMode.POSITION -> when (tagType) {
                TagType.BREAKER -> "tooltip.cobblepalsworld.bound_label.block"
                TagType.ACTIVATOR -> "tooltip.cobblepalsworld.bound_label.target"
                else -> "tooltip.cobblepalsworld.bound_label.position"
            }
            BindingMode.AREA -> "tooltip.cobblepalsworld.bound_label.box"
            BindingMode.NONE -> "tooltip.cobblepalsworld.bound_label.generic"
        }
    }

    fun bindingLabel(tagType: TagType): String = Text.translatable(bindingLabelKey(tagType)).string
}