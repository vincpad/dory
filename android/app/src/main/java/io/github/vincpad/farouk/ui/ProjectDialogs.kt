package io.github.vincpad.farouk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.SpaceEntity

/** Same palette as the web (ProjectDialog.svelte). */
val PROJECT_COLORS =
    listOf("#db4035", "#ff9933", "#fad000", "#7ecc49", "#299438", "#14aaf5", "#4073ff", "#884dff", "#eb96eb", "#808080")

fun parseColor(hex: String): Color? = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()

/** Creation ([project] null) or edition: name, space, colour. */
@Composable
fun ProjectEditDialog(
    project: ProjectEntity?,
    currentSpaceId: String,
    spaces: List<SpaceEntity>,
    onDismiss: () -> Unit,
    onSave: (name: String, color: String, spaceId: String) -> Unit,
) {
    var name by remember { mutableStateOf(project?.name.orEmpty()) }
    var color by remember { mutableStateOf(project?.color?.ifEmpty { null } ?: PROJECT_COLORS[6]) }
    var spaceId by remember { mutableStateOf(currentSpaceId.ifEmpty { spaces.firstOrNull()?.id.orEmpty() }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (project == null) R.string.project_new else R.string.project_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(200) },
                    label = { Text(stringResource(R.string.project_name)) },
                    singleLine = true,
                    modifier = Modifier.testTag("project-name"),
                )
                if (project?.isInbox != true) {
                    Text(stringResource(R.string.project_space), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (space in spaces) {
                            FilterChip(selected = space.id == spaceId, onClick = { spaceId = space.id }, label = { Text(space.name) })
                        }
                    }
                }
                Text(stringResource(R.string.project_color), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (c in PROJECT_COLORS) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .background(parseColor(c) ?: Color.Gray, CircleShape)
                                .then(
                                    if (c == color) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier,
                                ).clickable { color = c }
                                .semantics { contentDescription = c },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(name, color, spaceId)
                    onDismiss()
                },
                enabled = name.isNotBlank() && spaceId.isNotEmpty(),
                modifier = Modifier.testTag("project-save"),
            ) { Text(stringResource(if (project == null) R.string.project_create else R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Actions of a project row: owner archives or deletes, a member leaves. */
@Composable
fun ProjectMenu(
    project: ProjectEntity,
    isOwner: Boolean,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onLeave: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("project-menu:${project.name}")) {
            Icon(Icons.Default.MoreVert, stringResource(R.string.project_actions, project.name))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.project_edit)) }, onClick = {
                open = false
                onEdit()
            })
            if (isOwner) {
                DropdownMenuItem(text = { Text(stringResource(R.string.project_archive)) }, onClick = {
                    open = false
                    onArchive()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.project_delete)) }, onClick = {
                    open = false
                    onDelete()
                })
            } else {
                DropdownMenuItem(text = { Text(stringResource(R.string.project_leave)) }, onClick = {
                    open = false
                    onLeave()
                })
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.project_share_on_web), style = MaterialTheme.typography.bodySmall) },
                onClick = {},
                enabled = false,
            )
        }
    }
}

/** Confirmation of a destructive action (delete, leave). */
@Composable
fun ConfirmDialog(
    message: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }, modifier = Modifier.testTag("confirm")) { Text(confirm, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
