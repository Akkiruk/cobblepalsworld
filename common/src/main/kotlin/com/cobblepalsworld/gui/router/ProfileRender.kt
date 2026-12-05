package com.cobblepalsworld.gui.router

import com.cobblemon.mod.common.client.render.models.blockbench.PosableState
import com.cobblemon.mod.common.entity.PoseType
import com.cobblemon.mod.common.pokemon.RenderablePokemon
import net.minecraft.client.util.math.MatrixStack
import org.joml.Quaternionf
import java.lang.reflect.Method

/**
 * Cobblemon's drawProfilePokemon gained parameters in 1.8 (a transform type and block light), so a
 * direct call built against 1.7 crashes on 1.8 and the other way round. This finds whichever
 * version is loaded and fills the arguments by type: the first two floats are partial ticks and
 * scale, then the r, g, b, a tint and the head angles.
 */
internal object ProfileRender {
    private val method: Method? by lazy {
        runCatching {
            Class.forName("com.cobblemon.mod.common.client.gui.PokemonGuiUtilsKt").methods.firstOrNull {
                it.name == "drawProfilePokemon" && it.parameterTypes.firstOrNull() == RenderablePokemon::class.java
            }
        }.getOrNull()
    }

    fun draw(renderable: RenderablePokemon, matrices: MatrixStack, rotation: Quaternionf, state: PosableState, partialTicks: Float, scale: Float) {
        val m = method ?: return
        val floats = floatArrayOf(partialTicks, scale, 1F, 1F, 1F, 1F, 0F, 0F)
        var nextFloat = 0
        val args = m.parameterTypes.map { type ->
            when {
                type == RenderablePokemon::class.java -> renderable
                type == MatrixStack::class.java -> matrices
                type == Quaternionf::class.java -> rotation
                type == PoseType::class.java -> PoseType.PROFILE
                PosableState::class.java.isAssignableFrom(type) -> state
                type == Float::class.javaPrimitiveType -> floats.getOrElse(nextFloat++) { 0F }
                type == Boolean::class.javaPrimitiveType -> false
                type == Int::class.javaPrimitiveType -> 13 // block light, Cobblemon's own default
                type.isEnum -> type.enumConstants.firstOrNull { (it as Enum<*>).name == "PROFILE" } ?: type.enumConstants.first()
                else -> null
            }
        }
        m.invoke(null, *args.toTypedArray())
    }
}
