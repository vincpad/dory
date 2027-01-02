package io.github.vincpad.farouk.domain

import io.github.vincpad.farouk.data.local.TaskEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as web/src/lib/bulk.spec.ts. */
class BulkPlanTest {
    private fun task(
        id: String,
        parent: String = "",
        project: String = "inbox",
        position: String = "a0",
    ) = TaskEntity(id = id, projectId = project, parentId = parent, title = id, position = position)

    private val parent = task("P", project = "home", position = "a1")
    private val existingChild = task("C", parent = "P", project = "home", position = "a0")
    private val a = task("A", position = "a2")
    private val b = task("B", position = "a3")
    private val withKids = task("K", position = "a4")
    private val kid = task("k1", parent = "K")
    private val all = listOf(parent, existingChild, a, b, withKids, kid)

    @Test
    fun groupsUnderASelectedTaskAfterItsSubtasks() {
        val plan = BulkPlan.group(listOf(a, parent, b), parent, all)
        assertEquals(emptyList<TaskEntity>(), plan.blocked)
        assertEquals(listOf("A", "B"), plan.moves.map { it.id })
        assertTrue(plan.moves.all { it.parentId == "P" && it.projectId == "home" })
        assertTrue(plan.moves[0].position > "a0" && plan.moves[1].position > plan.moves[0].position)
    }

    @Test
    fun oneLevelOnly() {
        val plan = BulkPlan.group(listOf(a, withKids), parent, all)
        assertEquals(listOf("K"), plan.blocked.map { it.id })
        assertEquals(listOf("A"), plan.moves.map { it.id })
        assertEquals(emptyList<GroupMove>(), BulkPlan.group(listOf(existingChild), parent, all).moves)
    }

    @Test
    fun candidatesAndMovable() {
        assertEquals(listOf("A", "P"), BulkPlan.parentCandidates(listOf(a, kid, parent)).map { it.id })
        assertEquals(listOf("A", "K"), BulkPlan.movable(listOf(a, kid, withKids)).map { it.id })
    }
}
