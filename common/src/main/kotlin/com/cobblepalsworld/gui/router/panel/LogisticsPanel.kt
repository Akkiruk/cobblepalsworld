package com.cobblepalsworld.gui.router.panel

import com.cobblepalsworld.gui.router.CommandPostStorageWidget
import com.cobblepalsworld.gui.router.RouterScreenHandler
import com.cobblepalsworld.router.RouterBlockEntity
import net.minecraft.client.gui.DrawContext

internal class LogisticsPanel(private val ctx: CommandPostPanelContext) : CommandPostPanel {
    override fun render(context: DrawContext, mouseX: Int, mouseY: Int, delta: Float) {
        drawLogisticsPanel(context)
    }

    private fun drawLogisticsPanel(context: DrawContext) = with(ctx) {
                drawOperationalFrame(context, tr("gui.cobblepalsworld.logistics.title"))
                val storageSlots = handler.slots.drop(RouterScreenHandler.STORAGE_SCREEN_SLOT_START).take(RouterBlockEntity.STORAGE_SLOT_COUNT)
                val usedSlots = storageSlots.count { it.hasStack() }
                val itemCount = storageSlots.sumOf { it.stack.count }
                val backingThreshold = RouterBlockEntity.STORAGE_SLOT_COUNT * 2 / 3
                val bufferFull = usedSlots.compareTo(RouterBlockEntity.STORAGE_SLOT_COUNT) >= 0
                val pressure = tr(when {
                    bufferFull -> "gui.cobblepalsworld.logistics.pressure.full"
                    usedSlots.compareTo(backingThreshold) >= 0 -> "gui.cobblepalsworld.logistics.pressure.high"
                    usedSlots.compareTo(0) > 0 -> "gui.cobblepalsworld.logistics.pressure.flowing"
                    else -> "gui.cobblepalsworld.logistics.pressure.empty"
                })
                drawSmallText(context, tr("gui.cobblepalsworld.logistics.buffer"), CommandPostPanelContext.CENTER_INV_LEFT, CommandPostPanelContext.LOGISTICS_BUFFER_TOP - 9, 0xFFEAF4F5.toInt(), true)
                drawSmallText(context, tr("gui.cobblepalsworld.logistics.buffer_summary", usedSlots, RouterBlockEntity.STORAGE_SLOT_COUNT, itemCount, pressure), CommandPostPanelContext.CENTER_INV_LEFT + 46, CommandPostPanelContext.LOGISTICS_BUFFER_TOP - 9, if (bufferFull) 0xFFFF7777.toInt() else 0xFFBFE7C4.toInt(), false)
                drawSlotFrames(context, RouterScreenHandler.STORAGE_SCREEN_SLOT_START until RouterScreenHandler.COMMAND_SLOT_COUNT, CommandPostPanelContext.SlotFrameStyle.COMPACT)
                drawSmallText(context, tr("gui.cobblepalsworld.bag"), CommandPostPanelContext.CENTER_INV_LEFT, CommandPostPanelContext.LOGISTICS_PLAYER_TOP - 9, 0xFFEAF4F5.toInt(), true)
                drawSlotFrames(context, RouterScreenHandler.COMMAND_SLOT_COUNT until handler.slots.size, CommandPostPanelContext.SlotFrameStyle.COMPACT)
                panelHits = emptyList()
                slotHits = emptyList()
            
    }
}
