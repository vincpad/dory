package io.github.vincpad.farouk.photos

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Picked or taken images are turned into a JPEG of 2048 px at most. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun image(
        width: Int,
        height: Int,
    ): Uri {
        val file = File.createTempFile("source", ".png")
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file)
    }

    @Test
    fun aSmallImageKeepsItsSize() {
        val out = Photos.prepare(context, image(320, 240))
        assertNotNull(out)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(out!!.path, size)
        assertEquals(320, size.outWidth)
        assertEquals("image/jpeg", size.outMimeType)
    }

    @Test
    fun aLargeImageIsShrunkTo2048() {
        val out = Photos.prepare(context, image(4096, 3072))!!
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(out.path, size)
        assertEquals(2048, size.outWidth)
        assertEquals(1536, size.outHeight)
    }

    @Test
    fun notAnImage() {
        val file = File.createTempFile("text", ".txt").apply { writeText("pas une image") }
        assertNull(Photos.prepare(context, Uri.fromFile(file)))
    }
}
