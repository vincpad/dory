package io.github.vincpad.farouk.photos

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import io.github.vincpad.farouk.data.remote.ApiException
import io.github.vincpad.farouk.data.remote.PocketBase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Task photos from the server: protected files read with a short-lived file
 * token (renewed before it expires), decoded once and kept in memory.
 */
@Singleton
class PhotoLoader
    @Inject
    constructor(
        private val api: PocketBase,
        private val clock: Clock,
    ) {
        private val cache = LruCache<String, ImageBitmap>(48)
        private val mutex = Mutex()
        private var token = ""
        private var tokenAt = Instant.EPOCH

        private suspend fun token(): String =
            mutex.withLock {
                // PocketBase file tokens last a few minutes: renew well before.
                if (token.isEmpty() || Instant.now(clock).isAfter(tokenAt.plusSeconds(90))) {
                    token = api.fileToken()
                    tokenAt = Instant.now(clock)
                }
                token
            }

        suspend fun load(
            taskId: String,
            name: String,
            thumb: String,
        ): ImageBitmap? {
            val key = "$taskId/$name/$thumb"
            cache.get(key)?.let { return it }
            return try {
                val bytes = api.photoBytes(taskId, name, token(), thumb)
                withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                    ?.also { cache.put(key, it) }
            } catch (_: ApiException) {
                null
            }
        }

        /** A photo waiting to be sent, read from the app's files. */
        suspend fun loadFile(path: String): ImageBitmap? =
            cache.get(path) ?: withContext(Dispatchers.IO) {
                val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeFile(path, options)?.asImageBitmap()
            }?.also { cache.put(path, it) }
    }

/** A server photo (thumbnail or full size); a placeholder while loading or offline. */
@Composable
fun RemotePhoto(
    loader: PhotoLoader,
    taskId: String,
    name: String,
    thumb: String,
    modifier: Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val image by produceState<ImageBitmap?>(null, taskId, name, thumb) { value = loader.load(taskId, name, thumb) }
    PhotoBox(image, modifier, contentScale)
}

@Composable
fun LocalPhoto(
    loader: PhotoLoader,
    path: String,
    modifier: Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val image by produceState<ImageBitmap?>(null, path) { value = if (File(path).exists()) loader.loadFile(path) else null }
    PhotoBox(image, modifier, contentScale)
}

@Composable
private fun PhotoBox(
    image: ImageBitmap?,
    modifier: Modifier,
    contentScale: ContentScale,
) {
    if (image != null) {
        Image(image, contentDescription = null, modifier = modifier, contentScale = contentScale)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Text("📷", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
