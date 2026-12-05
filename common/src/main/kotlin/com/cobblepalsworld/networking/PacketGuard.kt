package com.cobblepalsworld.networking

import com.cobblepalsworld.gui.router.RouterScreenHandler
import com.cobblepalsworld.router.RouterBlockEntity
import net.minecraft.server.network.ServerPlayerEntity
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkSectionPos
import java.util.UUID

/** What a client-to-server packet wants to do with a Command Post. */
enum class PacketAccess { READ, MUTATE }

enum class PacketRejection {
    /** The sender does not have this post's screen open. */
    NO_SCREEN,
    TOO_FAR,
    /** The position is in a chunk that is not loaded; never loaded on a client's behalf. */
    NOT_LOADED,
    NOT_A_POST,
    /** A post with no owner: viewable, but nobody can change its crew. */
    OWNERLESS,
    NOT_OWNER
}

/**
 * Every C2S packet names a Command Post by position. Before the server touches that position the
 * packet must pass, in this order: the sender has that post's screen open, stands within reach,
 * the chunk is loaded, a post is there, and the sender owns it (or is an operator). The checks that
 * need the world run last and only when the cheap ones passed, so a forged packet can never make
 * the server load or generate a chunk.
 */
object PacketRules {
    // Pure decision rules, kept free of game classes so they can be tested on a bare JVM.
    /** Same reach as vanilla container screens (8 blocks). */
    const val MAX_REACH_SQ = 64.0

    class PostInfo(val owner: UUID?)

    class Facts(
        val player: UUID,
        val isOperator: Boolean,
        val screenOpenForPos: Boolean,
        val distanceSq: Double,
        val isLoaded: () -> Boolean,
        val post: () -> PostInfo?
    )

    fun evaluate(facts: Facts, access: PacketAccess): PacketRejection? {
        if (!facts.screenOpenForPos) return PacketRejection.NO_SCREEN
        if (facts.distanceSq > MAX_REACH_SQ) return PacketRejection.TOO_FAR
        if (!facts.isLoaded()) return PacketRejection.NOT_LOADED
        val post = facts.post() ?: return PacketRejection.NOT_A_POST
        return ownership(post.owner, facts.player, facts.isOperator, access)
    }

    fun ownership(owner: UUID?, player: UUID, isOperator: Boolean, access: PacketAccess): PacketRejection? {
        if (owner == null) {
            return if (access == PacketAccess.READ || isOperator) null else PacketRejection.OWNERLESS
        }
        if (owner == player || isOperator) return null
        return PacketRejection.NOT_OWNER
    }
}

/** Applies [PacketRules] to a live player and world. */
object PacketGuard {
    /** Returns the post when [player] may perform [access] on it, else null. */
    fun authorize(player: ServerPlayerEntity, pos: BlockPos, access: PacketAccess): RouterBlockEntity? {
        val world = player.serverWorld
        var router: RouterBlockEntity? = null
        val facts = PacketRules.Facts(
            player = player.uuid,
            isOperator = player.hasPermissionLevel(2),
            screenOpenForPos = (player.currentScreenHandler as? RouterScreenHandler)?.routerPos == pos,
            distanceSq = player.squaredDistanceTo(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5),
            isLoaded = { world.isChunkLoaded(ChunkSectionPos.getSectionCoord(pos.x), ChunkSectionPos.getSectionCoord(pos.z)) },
            post = {
                (world.getBlockEntity(pos) as? RouterBlockEntity)?.let { be ->
                    router = be
                    PacketRules.PostInfo(be.ownerUuid())
                }
            }
        )
        return if (PacketRules.evaluate(facts, access) == null) router else null
    }
}
