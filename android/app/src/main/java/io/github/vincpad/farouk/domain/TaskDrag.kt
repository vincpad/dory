package io.github.vincpad.farouk.domain

/** A line of a project list as shown: a top-level task, then its subtasks. */
data class FlatRow(
    val id: String,
    /** "" = top level. */
    val parentId: String,
    val position: String,
    /** Has subtasks (shown or collapsed): it cannot become a subtask itself. */
    val hasChildren: Boolean = false,
)

/** Where a dropped task goes: its parent and the positions it is placed between. */
data class Drop(
    val parentId: String,
    val before: String?,
    val after: String?,
)

/**
 * Drag and drop in a project (manual order): reorder, nest under the task
 * above (drag right) or move a subtask back to the top level (drag left).
 * Subtasks have one level only, as the server enforces.
 */
object TaskDrag {
    /**
     * [slot]: insertion index in [rows] once the dragged task (and its
     * subtasks) are taken out; [asSubtask]: the requested level.
     * Returns null when nothing would change.
     */
    fun drop(
        rows: List<FlatRow>,
        draggedId: String,
        slot: Int,
        asSubtask: Boolean,
    ): Drop? {
        val dragged = rows.firstOrNull { it.id == draggedId } ?: return null
        val rest = rows.filter { it.id != draggedId && it.parentId != draggedId }
        val index = slot.coerceIn(0, rest.size)
        val above = rest.getOrNull(index - 1)
        val result =
            if (asSubtask && above != null && !dragged.hasChildren) {
                val parentId = above.parentId.ifEmpty { above.id }
                val siblings = rest.filter { it.parentId == parentId }
                if (above.id == parentId) {
                    Drop(parentId, null, siblings.firstOrNull()?.position)
                } else {
                    val next = siblings.getOrNull(siblings.indexOf(above) + 1)
                    Drop(parentId, above.position, next?.position)
                }
            } else {
                // Top level: after the top-level task whose block holds the line above.
                val topAbove = above?.let { a -> if (a.parentId.isEmpty()) a else rest.firstOrNull { it.id == a.parentId } }
                val tops = rest.filter { it.parentId.isEmpty() }
                val next = if (topAbove == null) tops.firstOrNull() else tops.getOrNull(tops.indexOf(topAbove) + 1)
                Drop("", topAbove?.position, next?.position)
            }
        return result.takeUnless { unchanged(rows, dragged, it) }
    }

    /** Same parent and still between the same neighbours. */
    private fun unchanged(
        rows: List<FlatRow>,
        dragged: FlatRow,
        drop: Drop,
    ): Boolean {
        if (drop.parentId != dragged.parentId) return false
        val siblings = rows.filter { it.parentId == dragged.parentId }
        val i = siblings.indexOf(dragged)
        return siblings.getOrNull(i - 1)?.position == drop.before && siblings.getOrNull(i + 1)?.position == drop.after
    }

    /** Accessibility actions: one step up or down, among the same siblings. */
    fun step(
        rows: List<FlatRow>,
        draggedId: String,
        up: Boolean,
    ): Drop? {
        val dragged = rows.firstOrNull { it.id == draggedId } ?: return null
        val siblings = rows.filter { it.parentId == dragged.parentId && it.id != draggedId }
        val i = rows.filter { it.parentId == dragged.parentId }.indexOf(dragged)
        val target = if (up) i - 1 else i + 1
        if (target < 0 || target > siblings.size) return null
        return Drop(dragged.parentId, siblings.getOrNull(target - 1)?.position, siblings.getOrNull(target)?.position)
    }
}
