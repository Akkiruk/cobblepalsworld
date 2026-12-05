package com.cobblepalsworld.logistics.mc

import com.cobblepalsworld.CobblePalsWorld
import com.cobblepalsworld.inventory.InventoryManager
import com.cobblepalsworld.logistics.core.AtomicMover
import com.cobblepalsworld.logistics.core.ClosedEndpoint
import com.cobblepalsworld.logistics.core.ItemEndpoint
import com.cobblepalsworld.logistics.core.ItemKey
import com.cobblepalsworld.logistics.core.ItemView
import com.cobblepalsworld.logistics.core.Mode
import com.cobblepalsworld.logistics.core.OverflowSink
import com.cobblepalsworld.logistics.core.Transfers
import com.cobblepalsworld.logistics.core.VoidEndpoint
import com.cobblepalsworld.router.RouterBlockEntity
import net.minecraft.block.entity.AbstractFurnaceBlockEntity
import net.minecraft.block.entity.BlastFurnaceBlockEntity
import net.minecraft.block.entity.BlockEntity
import net.minecraft.block.entity.BrewingStandBlockEntity
import net.minecraft.block.entity.SmokerBlockEntity
import net.minecraft.entity.Entity
import net.minecraft.entity.ItemEntity
import net.minecraft.inventory.Inventory
import net.minecraft.item.Items
import net.minecraft.recipe.RecipeType
import net.minecraft.recipe.input.SingleStackRecipeInput
import net.minecraft.server.world.ServerWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import java.util.UUID
import kotlin.math.abs

/**
 * The only way gameplay code obtains an endpoint. Endpoints are never cached across ticks:
 * look one up, use it, drop it.
 */
object Endpoints {
    /** Set from each loader entrypoint. Defaults to vanilla-only so tests and early calls do not crash. */
    @Volatile
    var platform: StoragePlatform = StoragePlatform.None
        set(value) {
            field = value
            Transfers.defaultAtomicMover = AtomicMover { from, to, key, amount -> value.atomicMove(from, to, key, amount) }
        }

    /**
     * Resolves a worker's carried cargo: the CargoBag held by its PokemonInventory.
     * Returns null when the worker has no cargo record.
     */
    @Volatile
    var cargoProvider: (UUID) -> ItemEndpoint? = { id -> InventoryManager.cargo(id) }

    /**
     * Block-ticking loaded check. Never loads or generates a chunk. Every block read in this layer
     * sits behind it.
     */
    fun isLoaded(world: ServerWorld, pos: BlockPos): Boolean {
        if (world.isOutOfHeightLimit(pos)) return false
        if (!world.isChunkLoaded(ChunkPos.toLong(pos))) return false
        return world.shouldTickBlockPos(pos)
    }

    /**
     * The endpoint at [pos] for [intent], or null for unloaded positions and blocks with no storage.
     *
     * Order: loaded check; the Command Post's own buffer (storage slots only); loader lookup through
     * [platform]; vanilla Inventory fallback. Face policy: INSERT uses UP, and falls back to the
     * horizontal face toward [approachFrom] for a key the top refuses entirely. Fuel goes to the side
     * first, since a furnace top takes anything and coal there jams it. EXTRACT uses DOWN. The unsided (null) view is only used when no face exposes storage at all.
     */
    fun at(world: ServerWorld, pos: BlockPos, intent: AccessIntent, approachFrom: BlockPos? = null): ItemEndpoint? {
        if (!isLoaded(world, pos)) return null
        val be = world.getBlockEntity(pos)
        if (be is RouterBlockEntity) return commandPost(world, pos, be)

        return when (intent) {
            AccessIntent.EXTRACT -> resolve(world, pos, Direction.DOWN) ?: resolve(world, pos, null)
            AccessIntent.INSERT -> {
                val top = resolve(world, pos, Direction.UP)
                val face = approachFace(pos, approachFrom)
                val side = face?.let { resolve(world, pos, it) }
                when {
                    top != null && side != null -> FallbackInsertEndpoint(top, side, fuelCheck(world, be))
                    top != null -> top
                    side != null -> side
                    else -> resolve(world, pos, null)
                }
            }
        }
    }

    // keys that belong in the side (fuel) slot of this block, or null when the top is always right
    private fun fuelCheck(world: ServerWorld, be: BlockEntity?): ((ItemKey) -> Boolean)? = when (be) {
        is BrewingStandBlockEntity -> { key -> key is McItemKey && key.toStack(1).isOf(Items.BLAZE_POWDER) }
        is AbstractFurnaceBlockEntity -> {
            val type = when (be) {
                is BlastFurnaceBlockEntity -> RecipeType.BLASTING
                is SmokerBlockEntity -> RecipeType.SMOKING
                else -> RecipeType.SMELTING
            }
            { key ->
                val stack = (key as? McItemKey)?.toStack(1)
                // logs burn and smelt, those stay input
                stack != null && AbstractFurnaceBlockEntity.canUseAsFuel(stack) &&
                    world.recipeManager.getFirstMatch(type, SingleStackRecipeInput(stack), world).isEmpty
            }
        }
        else -> null
    }

    /** The endpoint at [pos] seen from exactly [side] (null = unsided). Same loaded and lookup rules as [at]. */
    fun atSide(world: ServerWorld, pos: BlockPos, side: Direction?): ItemEndpoint? {
        if (!isLoaded(world, pos)) return null
        val be = world.getBlockEntity(pos)
        if (be is RouterBlockEntity) return commandPost(world, pos, be)
        return resolve(world, pos, side)
    }

    /** True if anything at [pos] exposes item storage. Replaces ContainerFinder.isContainer. */
    fun hasStorage(world: ServerWorld, pos: BlockPos): Boolean =
        atSide(world, pos, Direction.UP) != null || atSide(world, pos, null) != null

    /** Storage exposed by an entity (storage minecarts, modded entities). */
    fun of(entity: Entity, side: Direction? = null): ItemEndpoint? {
        if (entity.isRemoved || !entity.isAlive) return null
        platform.find(entity, side)?.let { return it }
        if (entity is Inventory) {
            return InventoryEndpoint(entity, side) { !entity.isRemoved && entity.isAlive }
        }
        return null
    }

    /** A worker's carried cargo. Never null; a worker without a cargo record gets a closed endpoint. */
    fun cargo(pokemonId: UUID): ItemEndpoint = cargoProvider(pokemonId) ?: ClosedEndpoint

    /** Overflow that spawns item entities at [pos], split into legal stack sizes. Never refuses. */
    fun worldDrop(world: ServerWorld, pos: Vec3d): OverflowSink = OverflowSink { key, amount ->
        if (amount <= 0) return@OverflowSink
        if (key !is McItemKey) {
            CobblePalsWorld.LOGGER.error("Cannot drop {} x{}: not a Minecraft item key", key, amount)
            return@OverflowSink
        }
        val max = key.maxStackSize.coerceAtLeast(1)
        var left = amount
        while (left > 0) {
            val n = minOf(left, max)
            val entity = ItemEntity(world, pos.x, pos.y, pos.z, key.toStack(n))
            entity.setToDefaultPickupDelay()
            world.spawnEntity(entity)
            left -= n
        }
    }

    /** Insert accepts everything, extract gives nothing. */
    fun void(): ItemEndpoint = VoidEndpoint

    private fun resolve(world: ServerWorld, pos: BlockPos, side: Direction?): ItemEndpoint? =
        platform.find(world, pos, side) ?: VanillaInventoryEndpoint.at(world, pos, side)

    private fun commandPost(world: ServerWorld, pos: BlockPos, be: RouterBlockEntity): ItemEndpoint {
        val immutable = pos.toImmutable()
        return InventoryEndpoint(be.storageInventory(), null) {
            VanillaInventoryEndpoint.blockEntityStillThere(world, immutable, be)
        }
    }

    /** The face of [target] that looks toward [from], horizontal only. */
    internal fun approachFace(target: BlockPos, from: BlockPos?): Direction? {
        if (from == null) return null
        val dx = from.x - target.x
        val dz = from.z - target.z
        if (dx == 0 && dz == 0) return null
        return if (abs(dx) >= abs(dz)) {
            if (dx > 0) Direction.EAST else Direction.WEST
        } else {
            if (dz > 0) Direction.SOUTH else Direction.NORTH
        }
    }
}

/**
 * INSERT view over two faces of one block: uses [primary] unless it refuses the key entirely, then
 * [secondary]. Keys matching [secondaryFirst] try the other way round. Never splits one insert across both faces, so faces sharing slots (a chest) are never
 * double-counted in SIMULATE. Extraction and contents come from [primary].
 */
class FallbackInsertEndpoint(
    private val primary: ItemEndpoint,
    private val secondary: ItemEndpoint,
    private val secondaryFirst: ((ItemKey) -> Boolean)? = null
) : ItemEndpoint {
    override fun isValid(): Boolean = primary.isValid()

    override fun insert(key: ItemKey, amount: Int, mode: Mode): Int {
        if (amount <= 0) return 0
        val (first, second) = if (secondaryFirst?.invoke(key) == true) secondary to primary else primary to secondary
        val target = if (first.insert(key, amount, Mode.SIMULATE) > 0) first else second
        return target.insert(key, amount, mode)
    }

    override fun extract(key: ItemKey, amount: Int, mode: Mode): Int = primary.extract(key, amount, mode)

    override fun contents(): List<ItemView> = primary.contents()

    override fun flush() {
        primary.flush()
        secondary.flush()
    }
}
