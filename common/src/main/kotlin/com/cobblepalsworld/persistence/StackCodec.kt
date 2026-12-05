package com.cobblepalsworld.persistence

import net.minecraft.item.ItemStack
import net.minecraft.nbt.NbtElement
import net.minecraft.registry.RegistryWrapper
import org.apache.logging.log4j.LogManager

/** Item encoding for save data that never lets one bad stack abort a whole save. */
object StackCodec {
    private val LOGGER = LogManager.getLogger("cobblepalsworld/save")

    /** The codec refuses counts above this. */
    const val MAX_ENCODABLE_COUNT = 99

    /**
     * Encodes [stack]. An oversized stack is split into encodable pieces, so its items survive.
     * A stack whose item or components cannot be encoded at all is logged and skipped; it could
     * never have been written anyway, and skipping it keeps every other record in the save.
     */
    fun encodeGuarded(stack: ItemStack, registries: RegistryWrapper.WrapperLookup): List<NbtElement> {
        if (stack.isEmpty) return emptyList()
        runCatching { return listOf(stack.encode(registries)) }

        val pieceSize = minOf(stack.maxCount.coerceAtLeast(1), MAX_ENCODABLE_COUNT)
        val pieces = mutableListOf<NbtElement>()
        var left = stack.count
        while (left > 0) {
            val count = minOf(left, pieceSize)
            val encoded = runCatching { stack.copyWithCount(count).encode(registries) }.getOrElse { error ->
                LOGGER.error("Skipping an item that cannot be saved: {} x{}", stack.item, left, error)
                return pieces
            }
            pieces += encoded
            left -= count
        }
        return pieces
    }
}
