package io.github.vincpad.dory.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vincpad.dory.R
import io.github.vincpad.dory.data.local.TaskEntity
import io.github.vincpad.dory.photos.LocalPhoto
import io.github.vincpad.dory.photos.Photos
import io.github.vincpad.dory.photos.RemotePhoto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Server photo name, or a local file waiting to be sent. */
private sealed interface Shown {
    data class Server(
        val name: String,
    ) : Shown

    data class Pending(
        val seq: Long,
        val path: String,
    ) : Shown
}

/** Photos of a task: thumbnails, full view, camera and gallery. */
@Composable
fun TaskPhotosCard(
    task: TaskEntity,
    vm: TaskDetailViewModel,
) {
    val context = LocalContext.current
    val pending by vm.pendingPhotos.collectAsStateWithLifecycle()
    var capturePath by rememberSaveable { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<Shown?>(null) }
    val failed = { Toast.makeText(context, R.string.photo_failed, Toast.LENGTH_SHORT).show() }

    val takePicture =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
            val path = capturePath ?: return@rememberLauncherForActivityResult
            val file = java.io.File(path)
            // The prepared copy is what gets sent; the raw capture is deleted after.
            if (saved) vm.addPhoto(context, android.net.Uri.fromFile(file), failed, deleteSource = file) else file.delete()
            capturePath = null
        }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) vm.addPhoto(context, uri, failed)
        }

    val shown =
        task.photos.map { Shown.Server(it) } +
            pending.map { change ->
                Shown.Pending(
                    change.seq,
                    Json
                        .parseToJsonElement(change.payload)
                        .jsonObject["path"]
                        ?.jsonPrimitive
                        ?.content
                        .orEmpty(),
                )
            }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(12.dp)
            .testTag("photos-card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (shown.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown, key = { it.toString() }) { photo ->
                    val modifier =
                        Modifier
                            .size(88.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { opened = photo }
                    Box {
                        when (photo) {
                            is Shown.Server -> RemotePhoto(vm.photoLoader, task.id, photo.name, "240x240", modifier.testTag("photo"))
                            is Shown.Pending -> LocalPhoto(vm.photoLoader, photo.path, modifier.testTag("photo-pending"))
                        }
                        if (photo is Shown.Pending) {
                            Text(
                                "⏳",
                                modifier =
                                    Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(4.dp)
                                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(
                onClick = {
                    val (file, uri) = Photos.newCapture(context)
                    capturePath = file.absolutePath
                    takePicture.launch(uri)
                },
                label = { Text(stringResource(R.string.photo_take)) },
                leadingIcon = { Icon(Icons.Outlined.PhotoCamera, null) },
                modifier = Modifier.testTag("photo-take"),
            )
            AssistChip(
                onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                label = { Text(stringResource(R.string.photo_pick)) },
                leadingIcon = { Icon(Icons.Outlined.Image, null) },
            )
        }
    }

    opened?.let { photo ->
        // Full screen, no animation (a plain dialog window).
        Dialog(onDismissRequest = { opened = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            BackHandler { opened = null }
            // No window animation (none in the app).
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect { window?.setWindowAnimations(0) }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                when (photo) {
                    is Shown.Server -> RemotePhoto(vm.photoLoader, task.id, photo.name, "", Modifier.fillMaxSize(), ContentScale.Fit)
                    is Shown.Pending -> LocalPhoto(vm.photoLoader, photo.path, Modifier.fillMaxSize(), ContentScale.Fit)
                }
                Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) {
                    IconButton(onClick = {
                        when (photo) {
                            is Shown.Server -> vm.removePhoto(photo.name)
                            is Shown.Pending -> pending.firstOrNull { it.seq == photo.seq }?.let(vm::removePendingPhoto)
                        }
                        opened = null
                    }) { Icon(Icons.Default.Delete, stringResource(R.string.photo_remove), tint = Color.White) }
                    IconButton(onClick = { opened = null }) { Icon(Icons.Default.Close, null, tint = Color.White) }
                }
                if (photo is Shown.Pending) {
                    Text(
                        stringResource(R.string.photo_pending),
                        color = Color.White,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
                    )
                }
            }
        }
    }
}
