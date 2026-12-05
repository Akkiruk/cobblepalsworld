package com.cobblepalsworld.tag

import com.cobblepalsworld.augment.AugmentSet
import com.cobblepalsworld.tag.filter.TagFilter
import net.minecraft.util.math.BlockPos

/**
 * Runtime representation of a tag assigned to a Pokémon.
 * Holds the tag type, filter config, bound position, and augments.
 */
data class TagInstance(
    val type: TagType,
    val filter: TagFilter = TagFilter.EMPTY,
    val boundPos: BlockPos? = null,
    val boundArea: BoundArea? = null,
    val controllerPos: BlockPos? = null,
    val augments: AugmentSet = AugmentSet.EMPTY,
    val settings: TagSettings = TagSettings.EMPTY,
    /** Dimension of [boundPos]/[boundArea]; null on cards bound before 3.1. */
    val boundDimension: String? = null
) {
    /** Drops the binding when it was made in another dimension than [dimensionId]. */
    fun forDimension(dimensionId: String): TagInstance =
        if (boundDimension != null && boundDimension != dimensionId && (boundPos != null || boundArea != null)) {
            copy(boundPos = null, boundArea = null)
        } else this
}
