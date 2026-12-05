package com.cobblepalsworld.gui.router

import com.cobblepalsworld.router.RouterBlockEntity
import net.minecraft.screen.PropertyDelegate

// Order matters, it's the wire order: linked, roster count, assigned, active, then the
// assigned and active flags for module slots 0..8. The post pos goes in the open-screen
// payload instead since properties only carry 16 bits.
object RouterSyncedProperties {
    sealed class Entry protected constructor(
        val index: Int,
        val id: String
    )

    class Scalar internal constructor(index: Int, id: String) : Entry(index, id) {
        fun get(data: PropertyDelegate): Int = data.get(index)
        fun getBoolean(data: PropertyDelegate): Boolean = get(data) != 0
    }

    class ArrayElement internal constructor(
        index: Int,
        id: String,
        internal val blockId: String,
        val offset: Int
    ) : Entry(index, id)


    class ArrayBlock internal constructor(
        private val id: String,
        private val elements: List<ArrayElement>
    ) {
        val size: Int = elements.size

        fun matches(element: ArrayElement): Boolean = element.blockId == id
        fun element(offset: Int): ArrayElement? = elements.getOrNull(offset)
        fun get(data: PropertyDelegate, offset: Int): Int = element(offset)?.let { data.get(it.index) } ?: 0
        fun getBoolean(data: PropertyDelegate, offset: Int): Boolean = get(data, offset) != 0
    }

    class LayoutBuilder internal constructor() {
        private val mutableEntries = mutableListOf<Entry>()
        val entries: List<Entry> get() = mutableEntries

        fun scalar(id: String): Scalar {
            return Scalar(mutableEntries.size, id).also(mutableEntries::add)
        }

        fun array(id: String, size: Int): ArrayBlock {
            val elements = List(size) { offset ->
                ArrayElement(mutableEntries.size + offset, "$id[$offset]", id, offset)
            }
            mutableEntries += elements
            return ArrayBlock(id, elements)
        }
    }

    private val layout = LayoutBuilder()

    val LINKED: Scalar = layout.scalar("linked")
    val ROSTER_COUNT: Scalar = layout.scalar("roster_count")
    val ASSIGNED_COUNT: Scalar = layout.scalar("assigned_count")
    val ACTIVE_COUNT: Scalar = layout.scalar("active_count")
    val MODULE_ASSIGNED: ArrayBlock = layout.array("module_assigned", RouterBlockEntity.MODULE_SLOT_COUNT)
    val MODULE_ACTIVE: ArrayBlock = layout.array("module_active", RouterBlockEntity.MODULE_SLOT_COUNT)

    private val entries: List<Entry> = layout.entries.toList()
    val totalCount: Int = entries.size

    fun byIndex(index: Int): Entry? = entries.getOrNull(index)
}
