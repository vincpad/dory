package io.github.vincpad.farouk.widget

import android.content.Context
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.domain.ViewContext
import io.github.vincpad.farouk.domain.WidgetTasks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class TaskWidgetTest {
    private val today = LocalDate.parse("2026-12-19")
    private var seq = 0
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun task(
        title: String,
        f: TaskEntity.() -> TaskEntity = { this },
    ) = TaskEntity(id = "t%03d".format(++seq), projectId = "home", title = title, position = "a0").f()

    private fun ctx(tasks: List<TaskEntity>) =
        ViewContext(
            today = today,
            tasks = tasks,
            projects =
                mapOf(
                    "home" to ProjectEntity(id = "home", name = "Maison"),
                    "work" to ProjectEntity(id = "work", name = "Client"),
                ),
            projectSpace = mapOf("home" to "perso", "work" to "pro"),
            spaceNames = mapOf("pro" to "Pro", "perso" to "Perso"),
            spaceOrder = listOf("pro", "perso"),
        )

    private val sample =
        listOf(
            task("Demain") { copy(dueDate = "2026-12-20") },
            task("Sans date"),
            task("En retard") { copy(dueDate = "2026-12-17") },
            task("Ce matin") { copy(dueDate = "2026-12-19", dueTime = "09:00") },
            task("Fait") { copy(dueDate = "2026-12-19", status = "done") },
            task("Boulot") { copy(projectId = "work", dueDate = "2026-12-19") },
        )

    @Test
    fun selectionOrderAndOverdue() {
        val model = WidgetTasks.build(ctx(sample))
        assertEquals(listOf("En retard", "Ce matin", "Boulot", "Demain"), model.items.map { it.title })
        assertEquals(3, model.todayCount)
        assertTrue(model.items.first().overdue)
        assertEquals("Aujourd'hui 09:00", model.items[1].due)
        assertEquals("Toutes", model.title)
    }

    @Test
    fun spaceFilterAndLimit() {
        val perso = WidgetData.state(WidgetSource.Data(ctx(sample)), "perso", today) as WidgetState.Ready
        assertEquals(listOf("En retard", "Ce matin", "Demain"), perso.model.items.map { it.title })
        assertEquals("Perso", perso.model.title)
        // A space that no longer exists falls back to every space.
        val gone = WidgetData.state(WidgetSource.Data(ctx(sample)), "deleted", today) as WidgetState.Ready
        assertEquals("Toutes", gone.model.title)
        val many = (1..15).map { n -> task("T$n") { copy(dueDate = "2026-12-21") } }
        assertEquals(WidgetTasks.LIMIT, WidgetTasks.build(ctx(many)).items.size)
    }

    @Test
    fun largeWidgetListsTasksAndQuickAddButtons() =
        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(TaskWidget.LARGE)
            provideComposable {
                TaskWidgetContent(WidgetData.state(WidgetSource.Data(ctx(sample)), "", today))
            }
            onNode(hasText("Toutes")).assertExists()
            onNode(hasText("3 aujourd'hui")).assertExists()
            onNode(hasText("En retard")).assertExists()
            onNode(hasText("Fait")).assertDoesNotExist()
            onNode(hasText("Sans date")).assertDoesNotExist()
            onNode(hasText("🎤 Dicter")).assertExists()
            onNode(hasText("✎ Écrire")).assertExists()
        }

    @Test
    fun smallWidgetShowsTheCountAndButtonsOnly() =
        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(DpSize(110.dp, 110.dp))
            provideComposable {
                TaskWidgetContent(WidgetData.state(WidgetSource.Data(ctx(sample)), "", today))
            }
            onNode(hasText("3")).assertExists()
            onNode(hasText("En retard")).assertDoesNotExist()
            onNode(hasText("🎤 Dicter")).assertExists()
        }

    @Test
    fun loggedOutAsksToLogIn() =
        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(TaskWidget.LARGE)
            provideComposable { TaskWidgetContent(WidgetState.LoggedOut) }
            onNode(hasText("Connectez-vous dans Farouk.")).assertExists()
        }
}
