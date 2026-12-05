package com.cobblepalsworld.fabric.logistics

import com.cobblepalsworld.logistics.core.ItemView
import com.cobblepalsworld.logistics.core.Mode
import com.cobblepalsworld.logistics.core.OverflowSink
import com.cobblepalsworld.logistics.core.Transfers
import com.cobblepalsworld.logistics.mc.InventoryEndpoint
import com.cobblepalsworld.logistics.mc.McItemKey
import net.minecraft.Bootstrap
import net.minecraft.SharedConstants
import net.minecraft.block.Blocks
import net.minecraft.block.entity.ShulkerBoxBlockEntity
import net.minecraft.component.DataComponentTypes
import net.minecraft.inventory.SidedInventory
import net.minecraft.inventory.SimpleInventory
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.text.Text
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/**
 * Bootstrap-backed tests for the Minecraft side of the transfer layer. They live in :fabric because
 * :common's test classpath cannot bootstrap the game (access wideners are not applied there);
 * fabric-loader-junit runs them under Knot.
 */
class McEndpointTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.createGameVersion()
            Bootstrap.initialize()
        }
    }

    private val noOverflow = OverflowSink { key, amount -> error("unexpected overflow $key x$amount") }

    private fun named(item: net.minecraft.item.Item, name: String?, count: Int = 1): ItemStack =
        ItemStack(item, count).also { if (name != null) it.set(DataComponentTypes.CUSTOM_NAME, Text.literal(name)) }

    @Test
    fun `item key identity is item plus components, never count`() {
        val plain = McItemKey.of(ItemStack(Items.STONE, 5))
        assertEquals(plain, McItemKey.of(ItemStack(Items.STONE, 64)))
        assertEquals(plain.hashCode(), McItemKey.of(ItemStack(Items.STONE, 1)).hashCode())
        assertNotEquals(plain, McItemKey.of(named(Items.STONE, "Fancy")))
        assertEquals(McItemKey.of(named(Items.STONE, "Fancy")), McItemKey.of(named(Items.STONE, "Fancy", 3)))
        assertNotEquals(McItemKey.of(named(Items.STONE, "Fancy")), McItemKey.of(named(Items.STONE, "Other")))
        assertNotEquals(plain, McItemKey.of(ItemStack(Items.DIRT)))
        assertEquals(64, plain.maxStackSize)
        assertEquals(1, McItemKey.of(ItemStack(Items.DIAMOND_SWORD)).maxStackSize)
    }

    @Test
    fun `item key never leaks its template`() {
        val key = McItemKey.of(ItemStack(Items.STONE, 5))
        val a = key.toStack(10)
        a.count = 1
        a.set(DataComponentTypes.CUSTOM_NAME, Text.literal("mutated"))
        val b = key.toStack(10)
        assertNotSame(a, b)
        assertEquals(10, b.count)
        assertTrue(key.matches(ItemStack(Items.STONE)))
        assertFalse(key.matches(a))
        assertFalse(key.matches(ItemStack.EMPTY))
    }

    @Test
    fun `furnace top takes input only, side takes fuel, bottom gives output`() {
        val furnace = FurnaceLike()
        val top = InventoryEndpoint(furnace, Direction.UP)
        val side = InventoryEndpoint(furnace, Direction.NORTH)
        val bottom = InventoryEndpoint(furnace, Direction.DOWN)
        val ore = McItemKey.of(ItemStack(Items.IRON_ORE))
        val coal = McItemKey.of(ItemStack(Items.COAL))
        val ingot = McItemKey.of(ItemStack(Items.IRON_INGOT))

        assertEquals(64, top.insert(ore, 100, Mode.COMMIT))
        assertEquals(0, side.insert(ore, 10, Mode.SIMULATE), "fuel slot refuses ore")
        assertEquals(64, side.insert(coal, 64, Mode.COMMIT))
        assertEquals(0, bottom.insert(ingot, 1, Mode.SIMULATE), "nothing goes in from below")

        furnace.setStack(2, ItemStack(Items.IRON_INGOT, 7))
        assertEquals(listOf(ItemView(ingot, 7)), bottom.contents(), "bottom sees output, not fuel")
        assertEquals(0, bottom.extract(coal, 64, Mode.SIMULATE))
        assertEquals(7, bottom.extract(ingot, 64, Mode.COMMIT))
        assertTrue(furnace.getStack(2).isEmpty)
        assertEquals(64, furnace.getStack(0).count)
        assertEquals(64, furnace.getStack(1).count)
    }

    @Test
    fun `shulker box refuses shulker boxes`() {
        val box = ShulkerBoxBlockEntity(BlockPos.ORIGIN, Blocks.SHULKER_BOX.defaultState)
        val endpoint = InventoryEndpoint(box, Direction.UP)
        assertEquals(0, endpoint.insert(McItemKey.of(ItemStack(Items.SHULKER_BOX)), 1, Mode.SIMULATE))
        assertEquals(64, endpoint.insert(McItemKey.of(ItemStack(Items.STONE)), 64, Mode.COMMIT))
    }

    @Test
    fun `max count per stack and isValid are honored`() {
        val single = object : SimpleInventory(3) {
            override fun getMaxCountPerStack(): Int = 1
        }
        assertEquals(3, InventoryEndpoint(single, null).insert(McItemKey.of(ItemStack(Items.STONE)), 64, Mode.COMMIT))

        val picky = object : SimpleInventory(3) {
            override fun isValid(slot: Int, stack: ItemStack): Boolean = stack.isOf(Items.DIRT)
        }
        val endpoint = InventoryEndpoint(picky, null)
        assertEquals(0, endpoint.insert(McItemKey.of(ItemStack(Items.STONE)), 64, Mode.COMMIT))
        assertEquals(10, endpoint.insert(McItemKey.of(ItemStack(Items.DIRT)), 10, Mode.COMMIT))
    }

    @Test
    fun `writes replace stacks instead of mutating them, and flush marks dirty`() {
        var dirty = 0
        val chest = object : SimpleInventory(2) {
            override fun markDirty() {
                dirty++
            }
        }
        val original = ItemStack(Items.STONE, 10)
        chest.setStack(0, original)
        val endpoint = InventoryEndpoint(chest, null)
        val result = Transfers.move(endpoint, InventoryEndpoint(SimpleInventory(1), null), 4, { true }, noOverflow, null)
        assertEquals(4, result.moved)
        assertEquals(10, original.count, "the old stack object was not mutated")
        assertEquals(6, chest.getStack(0).count)
        assertTrue(dirty >= 1, "flush reached markDirty")
    }

    @Test
    fun `components survive a transfer and do not merge with plain stacks`() {
        val from = SimpleInventory(2).apply {
            setStack(0, named(Items.STONE, "Fancy", 5))
            setStack(1, ItemStack(Items.STONE, 5))
        }
        val to = SimpleInventory(1).apply { setStack(0, ItemStack(Items.STONE, 1)) }
        val result = Transfers.move(InventoryEndpoint(from, null), InventoryEndpoint(to, null), 64, { true }, noOverflow, null)
        assertEquals(5, result.moved, "only plain stone fits the occupied slot")
        assertEquals(6, to.getStack(0).count)
        assertEquals(5, from.getStack(0).count)
        assertEquals(Text.literal("Fancy"), from.getStack(0).get(DataComponentTypes.CUSTOM_NAME))
    }

    @Test
    fun `an invalid endpoint refuses everything`() {
        val inv = SimpleInventory(2).apply { setStack(0, ItemStack(Items.STONE, 5)) }
        val endpoint = InventoryEndpoint(inv, null) { false }
        assertEquals(0, endpoint.extract(McItemKey.of(ItemStack(Items.STONE)), 5, Mode.COMMIT))
        assertTrue(endpoint.contents().isEmpty())
        assertEquals(5, inv.getStack(0).count)
    }
}

/**
 * Furnace rules without a world (the real block entity needs one for recipe lookups on setStack):
 * slot 0 input, 1 fuel (coal only here), 2 output. UP sees [0], sides see [1], DOWN sees [2, 1];
 * from DOWN the fuel slot only gives buckets, as in vanilla.
 */
private class FurnaceLike : SimpleInventory(3), SidedInventory {
    override fun getAvailableSlots(side: Direction): IntArray = when (side) {
        Direction.UP -> intArrayOf(0)
        Direction.DOWN -> intArrayOf(2, 1)
        else -> intArrayOf(1)
    }

    override fun isValid(slot: Int, stack: ItemStack): Boolean = when (slot) {
        2 -> false
        1 -> stack.isOf(Items.COAL) || stack.isOf(Items.BUCKET)
        else -> true
    }

    override fun canInsert(slot: Int, stack: ItemStack, dir: Direction?): Boolean = isValid(slot, stack)

    override fun canExtract(slot: Int, stack: ItemStack, dir: Direction): Boolean =
        !(dir == Direction.DOWN && slot == 1) || stack.isOf(Items.BUCKET)
}
