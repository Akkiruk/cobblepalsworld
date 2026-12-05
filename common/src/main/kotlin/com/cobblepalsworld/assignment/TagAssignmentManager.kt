package com.cobblepalsworld.assignment

import com.cobblepalsworld.session.WorkerSessionManager
import com.cobblepalsworld.tag.TagInstance
import net.minecraft.util.math.BlockPos
import java.util.UUID

data class WorksiteBinding(val dimensionId: String, val pos: BlockPos)
data class ControllerBinding(val dimensionId: String, val pos: BlockPos)

data class AssignmentView(
    val tag: TagInstance,
    val worksiteBinding: WorksiteBinding?,
    val controllerBinding: ControllerBinding?,
    val assignmentProfile: WorkerAssignmentProfile = WorkerAssignmentProfile()
)

object TagAssignmentManager {
    fun assignFromController(pokemonId: UUID, tag: TagInstance, dimensionId: String, pos: BlockPos, identity: CardIdentity? = null) {
        WorkerSessionManager.assignFromController(pokemonId, tag, dimensionId, pos, identity)
    }

    fun getCardIdentity(pokemonId: UUID): CardIdentity? = WorkerSessionManager.getCardIdentity(pokemonId)

    /** True for a Pokemon holding a manual (non Command Post) assignment. */
    fun hasManualAssignment(pokemonId: UUID): Boolean = has(pokemonId) && getControllerBinding(pokemonId) == null

    fun associateWithWorksite(pokemonId: UUID, dimensionId: String, pos: BlockPos) {
        WorkerSessionManager.associateWithWorksite(pokemonId, dimensionId, pos)
    }

    fun get(pokemonId: UUID): TagInstance? = WorkerSessionManager.getAssignment(pokemonId)

    fun getView(pokemonId: UUID): AssignmentView? {
        return WorkerSessionManager.getAssignmentView(pokemonId)
    }

    fun getProfile(pokemonId: UUID): WorkerAssignmentProfile = WorkerSessionManager.getAssignmentProfile(pokemonId)

    fun updateProfile(
        pokemonId: UUID,
        mode: WorkerAssignmentMode? = null,
        allowFallback: Boolean? = null
    ): WorkerAssignmentProfile {
        return WorkerSessionManager.updateAssignmentProfile(pokemonId, mode, allowFallback)
    }

    fun getControllerBinding(pokemonId: UUID): ControllerBinding? = WorkerSessionManager.getControllerBinding(pokemonId)

    fun isControlledBy(pokemonId: UUID, dimensionId: String, pos: BlockPos): Boolean {
        return WorkerSessionManager.isControlledBy(pokemonId, dimensionId, pos)
    }

    fun findControlledBy(dimensionId: String, pos: BlockPos): Set<UUID> {
        return WorkerSessionManager.findControlledBy(dimensionId, pos)
    }

    fun removeIfControlledBy(pokemonId: UUID, dimensionId: String, pos: BlockPos): TagInstance? {
        return WorkerSessionManager.removeIfControlledBy(pokemonId, dimensionId, pos)
    }

    fun remove(pokemonId: UUID): TagInstance? = WorkerSessionManager.removeAssignment(pokemonId)

    fun has(pokemonId: UUID): Boolean = WorkerSessionManager.hasAssignment(pokemonId)

    fun count(): Int = WorkerSessionManager.countAssignments()

    fun forEach(action: (UUID, TagInstance) -> Unit) = WorkerSessionManager.forEachAssignment(action)

    fun forEachRecord(action: (UUID, TagInstance, WorksiteBinding?, ControllerBinding?) -> Unit) {
        WorkerSessionManager.forEachAssignmentRecord(action)
    }

    fun forEachRecord(action: (UUID, TagInstance, WorksiteBinding?, ControllerBinding?, WorkerAssignmentProfile) -> Unit) {
        WorkerSessionManager.forEachAssignmentRecord(action)
    }

    fun forEachCustomProfile(action: (UUID, WorkerAssignmentProfile) -> Unit) {
        WorkerSessionManager.forEachCustomProfile(action)
    }

    fun resetProfile(pokemonId: UUID) = WorkerSessionManager.resetAssignmentProfile(pokemonId)

    fun clear() = WorkerSessionManager.clearAssignments()
}