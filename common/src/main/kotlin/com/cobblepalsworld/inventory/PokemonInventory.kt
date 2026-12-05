package com.cobblepalsworld.inventory

import com.cobblepalsworld.logistics.core.CargoBag
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.Mode
import com.cobblepalsworld.logistics.mc.McItemKey
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.inventory.SimpleInventory
import net.minecraft.nbt.NbtList
import net.minecraft.recipe.RecipeMatcher
import net.minecraft.registry.RegistryWrapper
import net.minecraft.util.collection.DefaultedList
import java.util.UUID

/**
 * A worker's carried cargo. The truth is [bag], a [CargoBag]: every transfer goes through it as an
 * ItemEndpoint (Endpoints.cargo resolves to it).
 *
 * The SimpleInventory surface is a compatibility view for code that still walks slots (save data,
 * screens,). It is a projection of the bag: each key is shown as full stacks plus
 * one partial stack, in insertion order.
 *  - getStack returns a fresh copy; changing it changes nothing. Write back with setStack.
 *  - setStack is authoritative and never drops items, even past the slot limit.
 *  - size() grows past the slot count if forced writes need more slots, so slot walks see everything.
 *  - getHeldStacks returns a snapshot.
 */
class PokemonInventory(val pokemonId: UUID, slotCount: Int) : SimpleInventory(slotCount.coerceAtLeast(1)) {
    val bag: CargoBag = CargoBag(slotCount.coerceAtLeast(1))

    private val baseSize: Int = slotCount.coerceAtLeast(1)

    // cargo helpers
    fun isFull(): Boolean = bag.freeSlots() == 0

    fun hasSpace(): Boolean = !isFull()

    fun nonEmptySlotCount(): Int = bag.usedSlots()

    fun totalCount(): Int = bag.totalCount()

    /** A detached copy for dry runs. Changes to it never reach this inventory. */
    fun copyForPlanning(): PokemonInventory {
        val copy = PokemonInventory(pokemonId, baseSize)
        for (view in bag.contents()) copy.bag.forceAdd(view.key, view.amount)
        return copy
    }

    /** Inserts as much of [stack] as fits and returns the rest. [stack] is not modified. */
    fun insertStack(stack: ItemStack): ItemStack {
        val key = McItemKey.ofOrNull(stack) ?: return ItemStack.EMPTY
        val added = bag.insert(key, stack.count, Mode.COMMIT)
        bag.flush()
        if (added > 0) super.markDirty()
        return if (added >= stack.count) ItemStack.EMPTY else stack.copyWithCount(stack.count - added)
    }

    // simpleInventory view
    private fun projection(): List<ItemStack> {
        val out = ArrayList<ItemStack>()
        for (view in bag.contents()) {
            val key = view.key as? McItemKey ?: continue
            val max = key.maxStackSize.coerceAtLeast(1)
            var left = view.amount
            while (left > 0) {
                val n = minOf(left, max)
                out += key.toStack(n)
                left -= n
            }
        }
        return out
    }

    private fun rebuild(stacks: List<ItemStack>) {
        bag.drain()
        for (stack in stacks) {
            if (stack.isEmpty) continue
            bag.forceAdd(McItemKey.of(stack), stack.count)
        }
        bag.flush()
        super.markDirty()
    }

    override fun size(): Int = maxOf(baseSize, bag.usedSlots())

    override fun isEmpty(): Boolean = bag.isEmpty()

    override fun getStack(slot: Int): ItemStack = projection().getOrNull(slot) ?: ItemStack.EMPTY

    override fun setStack(slot: Int, stack: ItemStack) {
        if (slot < 0) return
        val stacks = projection().toMutableList()
        if (slot < stacks.size) {
            stacks[slot] = stack.copy()
        } else if (!stack.isEmpty) {
            stacks += stack.copy()
        } else {
            return
        }
        rebuild(stacks)
    }

    override fun removeStack(slot: Int, amount: Int): ItemStack {
        if (amount <= 0) return ItemStack.EMPTY
        val shown = projection().getOrNull(slot) ?: return ItemStack.EMPTY
        val key = McItemKey.of(shown)
        val taken = bag.extract(key, minOf(amount, shown.count), Mode.COMMIT)
        bag.flush()
        if (taken <= 0) return ItemStack.EMPTY
        super.markDirty()
        return key.toStack(taken)
    }

    override fun removeStack(slot: Int): ItemStack {
        val shown = projection().getOrNull(slot) ?: return ItemStack.EMPTY
        return removeStack(slot, shown.count)
    }

    override fun removeItem(item: Item, count: Int): ItemStack {
        var left = count
        var key: McItemKey? = null
        for (view in bag.contents()) {
            if (left <= 0) break
            val k = view.key as? McItemKey ?: continue
            if (k.item !== item) continue
            if (key != null && key != k) continue
            val taken = bag.extract(k, left, Mode.COMMIT)
            if (taken > 0) {
                key = k
                left -= taken
            }
        }
        bag.flush()
        val removed = count - left
        if (removed <= 0 || key == null) return ItemStack.EMPTY
        super.markDirty()
        return key.toStack(removed)
    }

    override fun addStack(stack: ItemStack): ItemStack = insertStack(stack)

    override fun canInsert(stack: ItemStack): Boolean {
        val key = McItemKey.ofOrNull(stack) ?: return false
        return bag.insert(key, stack.count, Mode.SIMULATE) > 0
    }

    override fun clear() {
        if (bag.isEmpty()) return
        bag.drain()
        bag.flush()
        super.markDirty()
    }

    override fun clearToList(): MutableList<ItemStack> {
        val out = projection().toMutableList()
        clear()
        return out
    }

    override fun getHeldStacks(): DefaultedList<ItemStack> {
        val stacks = projection()
        val list = DefaultedList.ofSize(size(), ItemStack.EMPTY)
        stacks.forEachIndexed { i, s -> list[i] = s }
        return list
    }

    override fun provideRecipeInputs(finder: RecipeMatcher) {
        projection().forEach(finder::addInput)
    }

    override fun readNbtList(list: NbtList, registries: RegistryWrapper.WrapperLookup) {
        val stacks = ArrayList<ItemStack>()
        for (i in 0 until list.size) {
            ItemStack.fromNbt(registries, list.getCompound(i)).ifPresent { if (!it.isEmpty) stacks += it }
        }
        rebuild(stacks)
    }

    override fun toNbtList(registries: RegistryWrapper.WrapperLookup): NbtList {
        val list = NbtList()
        projection().forEach { list.add(it.encode(registries)) }
        return list
    }

    override fun toString(): String = "PokemonInventory($pokemonId, ${bag.contents()})"

    /** Keys and counts currently carried. */
    fun contents(): Map<ItemKey, Int> = bag.contents().associate { it.key to it.amount }
}
