package io.github.vincpad.farouk.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.UUID

/**
 * Photos taken or picked on the phone: shrunk (2048 px at most) and turned
 * upright before upload, kept in the app's private files until sent.
 */
object Photos {
    private const val MAX_SIDE = 2048
    private const val QUALITY = 85

    private fun dir(context: Context) = File(context.filesDir, "photos").apply { mkdirs() }

    /** Where the camera writes (TakePicture), and its content:// URI. */
    fun newCapture(context: Context): Pair<File, Uri> {
        val file = File(dir(context), "capture-${UUID.randomUUID()}.jpg")
        return file to FileProvider.getUriForFile(context, "${context.packageName}.photos", file)
    }

    /** JPEG ready to upload, or null if [source] is not a readable image. */
    fun prepare(
        context: Context,
        source: Uri,
    ): File? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Reads the size only (decodeStream returns null in this mode).
        val stream = resolver.openInputStream(source) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded =
            resolver.openInputStream(source)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null
        val rotation =
            resolver.openInputStream(source)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height))
        val matrix =
            Matrix().apply {
                postScale(scale, scale)
                postRotate(rotation)
            }
        val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        val out = File(dir(context), "photo-${UUID.randomUUID()}.jpg")
        out.outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        if (upright !== decoded) upright.recycle()
        decoded.recycle()
        return out
    }
}
