package io.github.vincpad.farouk.domain

import io.github.vincpad.farouk.data.local.TaskEntity

/** One move of a grouping: new parent, project and position. */
data class GroupMove(
    val id: String,
    val parentId: String,
    val projectId: String,
    val position: String,
)

data class GroupPlan(
    val moves: List<GroupMove>,
    /** Tasks that cannot become subtasks: they already have some. */
    val blocked: List<TaskEntity>,
)

/** Actions on a selection, same rules as the web (web/src/lib/bulk.ts). */
object BulkPlan {
    /**
     * Puts [selected] under [parent] (selected or new), after its current
     * subtasks, in the given order; one level of subtasks only.
     */
    fun group(
        selected: List<TaskEntity>,
        parent: TaskEntity,
        all: List<TaskEntity>,
    ): GroupPlan {
        fun hasChildren(t: TaskEntity) = all.any { it.parentId == t.id && it.deletedAt.isEmpty() }
        val others = selected.filter { it.id != parent.id && it.parentId != parent.id }
        val blocked = others.filter(::hasChildren)
        val moving = others.filterNot(::hasChildren)
        val last = all.filter { it.parentId == parent.id && it.deletedAt.isEmpty() }.maxOfOrNull { it.position }
        val keys = if (moving.isEmpty()) emptyList() else FractionalIndex.keysBetween(last, null, moving.size)
        return GroupPlan(moving.mapIndexed { i, t -> GroupMove(t.id, parent.id, parent.projectId, keys[i]) }, blocked)
    }

    /** Parents a selection can be grouped under: its top-level tasks. */
    fun parentCandidates(selected: List<TaskEntity>) = selected.filter { it.parentId.isEmpty() }

    /** Moving to another project: top-level tasks (their subtasks follow). */
    fun movable(selected: List<TaskEntity>) = selected.filter { it.parentId.isEmpty() }
}
