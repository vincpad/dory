package io.github.vincpad.farouk.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.domain.Drop
import io.github.vincpad.farouk.domain.FlatRow
import io.github.vincpad.farouk.domain.Progress
import io.github.vincpad.farouk.domain.TaskDrag
import io.github.vincpad.farouk.domain.TaskRow
import kotlinx.coroutines.delay
import java.time.LocalDate
import kotlin.math.roundToInt

private data class Line(
    val task: TaskEntity,
    val child: Boolean,
    val progress: Progress?,
    val hasChildren: Boolean,
)

/** Where the dragged task would land: drop result and the line's y / indent in the list. */
private data class Target(
    val drop: Drop?,
    val y: Float,
    val child: Boolean,
)

/**
 * Project list in manual order with drag and drop: long press, then drag
 * vertically to reorder, right to make it a subtask of the task above, left
 * to move a subtask back to the top level. No animation: a line shows the
 * drop place, the list changes on release.
 */
@Composable
fun ProjectTaskList(
    rows: List<TaskRow>,
    today: LocalDate,
    onOpenTask: (String) -> Unit,
    onToggle: (TaskEntity) -> Unit,
    onDrop: (String, Drop) -> Unit,
    selection: TaskSelection? = null,
) {
    if (rows.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    var collapsed by rememberSaveable { mutableStateOf(listOf<String>()) }
    // Every line, collapsed subtasks included: what the drop is computed on.
    val full =
        rows.flatMap { r ->
            listOf(FlatRow(r.task.id, "", r.task.position, r.children.isNotEmpty())) +
                r.children.map { FlatRow(it.id, r.task.id, it.position) }
        }
    val lines =
        rows.flatMap { r ->
            listOf(Line(r.task, false, r.progress, r.children.isNotEmpty())) +
                if (r.task.id in collapsed) emptyList() else r.children.map { Line(it, true, null, false) }
        }

    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val step = with(density) { 40.dp.toPx() }
    val edge = with(density) { 72.dp.toPx() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var pointerY by remember { mutableFloatStateOf(0f) }
    var dragDx by remember { mutableFloatStateOf(0f) }
    var grabOffset by remember { mutableFloatStateOf(0f) }
    val currentLines by rememberUpdatedState(lines)
    val currentFull by rememberUpdatedState(full)

    fun target(): Target? {
        val id = dragId ?: return null
        val dragged = currentFull.firstOrNull { it.id == id } ?: return null
        val shown = currentLines.filter { it.task.id != id && it.task.parentId != id }
        val infos = listState.layoutInfo.visibleItemsInfo.associateBy { it.key }
        // Line under the finger, upper half = before it, lower half = after it.
        var slot = shown.size
        var y = 0f
        for ((i, line) in shown.withIndex()) {
            val info = infos[line.task.id] ?: continue
            if (pointerY < info.offset + info.size / 2f) {
                slot = i
                y = info.offset.toFloat()
                break
            }
            slot = i + 1
            y = (info.offset + info.size).toFloat()
        }
        val wantChild = ((if (dragged.parentId.isEmpty()) 0 else 1) + (dragDx / step).roundToInt()) >= 1
        // Shown slot -> slot in every line (collapsed subtasks included).
        val aboveId = shown.getOrNull(slot - 1)?.task?.id
        val rest = currentFull.filter { it.id != id && it.parentId != id }
        val fullSlot =
            if (aboveId ==
                null
            ) {
                0
            } else {
                rest.indexOfFirst { it.id == aboveId } + 1 + if (aboveId in collapsed) rest.count { it.parentId == aboveId } else 0
            }
        val drop = TaskDrag.drop(currentFull, id, fullSlot, wantChild)
        return Target(drop, y, drop?.parentId?.isNotEmpty() ?: dragged.parentId.isNotEmpty())
    }

    // Scroll while the finger is near the top or bottom edge.
    LaunchedEffect(dragId) {
        while (dragId != null) {
            val height = listState.layoutInfo.viewportSize.height
            when {
                pointerY < edge -> listState.scrollBy(-12f)
                pointerY > height - edge -> listState.scrollBy(12f)
            }
            delay(16)
        }
    }

    val lineColor = MaterialTheme.colorScheme.primary
    val indentPx = with(density) { 40.dp.toPx() }
    val marginPx = with(density) { 12.dp.toPx() }
    val thickness = with(density) { 3.dp.toPx() }
    LazyColumn(
        state = listState,
        // While a card is held, the list's own scrolling (and its edge stretch)
        // must not take the finger's moves: only the auto-scroll moves it.
        userScrollEnabled = dragId == null,
        modifier =
            Modifier
                .fillMaxSize()
                .testTag("task-list")
                .pointerInput(selection?.active) {
                    // No drag and drop while selecting.
                    if (selection?.active == true) return@pointerInput
                    detectDragGesturesAfterLongPress(
                        onDragStart = { start ->
                            val info =
                                listState.layoutInfo.visibleItemsInfo.firstOrNull {
                                    start.y >= it.offset && start.y < it.offset + it.size
                                }
                            val id = info?.key as? String
                            if (info != null && id != null) {
                                dragId = id
                                pointerY = start.y
                                grabOffset = start.y - info.offset
                                dragDx = 0f
                            }
                        },
                        onDrag = { change, amount ->
                            if (dragId != null) {
                                change.consume()
                                pointerY += amount.y
                                dragDx += amount.x
                            }
                        },
                        onDragEnd = {
                            val id = dragId
                            target()?.drop?.let { if (id != null) onDrop(id, it) }
                            dragId = null
                        },
                        onDragCancel = { dragId = null },
                    )
                }.drawWithContent {
                    drawContent()
                    val t = if (dragId != null) target() else null
                    if (t != null) {
                        val x = marginPx + if (t.child) indentPx else 0f
                        drawLine(lineColor, Offset(x, t.y), Offset(size.width - marginPx, t.y), strokeWidth = thickness)
                    }
                },
    ) {
        items(lines, key = { it.task.id }) { line ->
            val dragging = line.task.id == dragId
            val hiddenWithParent = dragId != null && line.task.parentId == dragId
            val context = LocalContext.current
            TaskRowItem(
                task = line.task,
                today = today,
                projectTitle = null,
                parentTitle = null,
                progress = line.progress,
                onToggle = { onToggle(line.task) },
                onOpen = { onOpenTask(line.task.id) },
                indent = line.child,
                collapsed = if (line.hasChildren) line.task.id in collapsed else null,
                selected = selection?.has(line.task.id) == true,
                onToggleCollapse = {
                    collapsed = if (line.task.id in collapsed) collapsed - line.task.id else collapsed + line.task.id
                },
                modifier =
                    Modifier
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer {
                            if (dragging) {
                                val top =
                                    listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == line.task.id }
                                        ?.offset ?: 0
                                translationY = pointerY - grabOffset - top
                                translationX = dragDx.coerceIn(-step * 1.5f, step * 1.5f)
                                shadowElevation = 16f
                                alpha = 0.95f
                            }
                            if (hiddenWithParent) alpha = 0.25f
                        }.semantics {
                            customActions = moveActions(context, full, line.task.id, onDrop)
                        },
            )
        }
    }
}

/** The same moves without dragging (TalkBack, switch access). */
private fun moveActions(
    context: android.content.Context,
    full: List<FlatRow>,
    id: String,
    onDrop: (String, Drop) -> Unit,
): List<CustomAccessibilityAction> {
    val index = full.indexOfFirst { it.id == id }
    val slot = full.take(index).count { it.id != id && it.parentId != id }

    fun action(
        label: Int,
        drop: Drop?,
    ) = drop?.let {
        CustomAccessibilityAction(context.getString(label)) {
            onDrop(id, it)
            true
        }
    }
    return listOfNotNull(
        action(R.string.move_up, TaskDrag.step(full, id, up = true)),
        action(R.string.move_down, TaskDrag.step(full, id, up = false)),
        action(R.string.action_indent, TaskDrag.drop(full, id, slot, asSubtask = true)?.takeIf { it.parentId.isNotEmpty() }),
        action(R.string.action_outdent, TaskDrag.drop(full, id, slot, asSubtask = false)?.takeIf { it.parentId.isEmpty() }),
    )
}
