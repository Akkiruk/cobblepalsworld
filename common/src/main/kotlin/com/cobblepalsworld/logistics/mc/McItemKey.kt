package com.cobblepalsworld.logistics.mc

import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.Pos
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.util.math.BlockPos

/**
 * Item plus component patch (1.21 data components). equals = ItemStack.areItemsAndComponentsEqual,
 * hashCode = ItemStack.hashCode (item and components, never count).
 *
 * The template is private and never handed out; [toStack] always returns a fresh copy.
 */
class McItemKey private constructor(private val template: ItemStack) : ItemKey {
    private val hash: Int = ItemStack.hashCode(template)

    override val maxStackSize: Int get() = template.maxCount

    val item: Item get() = template.item

    /** A fresh stack of this key. [count] may exceed maxStackSize; callers split as needed. */
    fun toStack(count: Int): ItemStack = if (count <= 0) ItemStack.EMPTY else template.copyWithCount(count)

    /** True if [stack] is non-empty and the same item with the same components. Allocation-free. */
    fun matches(stack: ItemStack): Boolean = !stack.isEmpty && ItemStack.areItemsAndComponentsEqual(template, stack)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is McItemKey) return false
        return hash == other.hash && ItemStack.areItemsAndComponentsEqual(template, other.template)
    }

    override fun hashCode(): Int = hash

    override fun toString(): String = "McItemKey(${template.item}, ${template.componentChanges})"

    companion object {
        /** Key of [stack]'s item and components. Throws on an empty stack: empty has no identity. */
        fun of(stack: ItemStack): McItemKey {
            require(!stack.isEmpty) { "Empty stacks have no item key" }
            return McItemKey(stack.copyWithCount(1))
        }

        fun ofOrNull(stack: ItemStack): McItemKey? = if (stack.isEmpty) null else McItemKey(stack.copyWithCount(1))
    }
}

fun BlockPos.toPos(): Pos = Pos(x, y, z)

fun Pos.toBlockPos(): BlockPos = BlockPos(x, y, z)
