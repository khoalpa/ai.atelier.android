package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StudioStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = StudioStore(context)

    @Test fun studioLaunches() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals("AI Atelier", activity.getString(R.string.app_name))
            }
        }
    }

    @Test fun draftReopensAndJpegExportNormalizesExif() {
        fixture(Bitmap.CompressFormat.JPEG) { file ->
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val bytes = file.readBytes()
            val draft = store.importPhoto(uri(file))
            val folder = File(context.filesDir, "drafts/${draft.id}")
            try {
                store.save(draft.copy(history = draft.history.push(Edits(brightness = 0.15f))))
                val reopened = StudioStore(context).drafts().single { it.id == draft.id }
                assertEquals(0.15f, reopened.history.current.brightness, 0f)
                val exported = store.share(reopened, ExportFormat.JPEG)
                decode(exported).inspect { bitmap ->
                    assertEquals(20, bitmap.width)
                    assertEquals(40, bitmap.height)
                }
                assertArrayEquals(bytes, File(folder, "source").readBytes())
                assertEquals(ExifInterface.ORIENTATION_UNDEFINED, context.contentResolver.openInputStream(exported)!!.use {
                    ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
                })
            } finally {
                folder.deleteRecursively()
            }
        }
    }

    @Test fun pngExportPreservesAlphaWhileJpegFlattens() {
        fixture(Bitmap.CompressFormat.PNG) { file ->
            val draft = store.importPhoto(uri(file))
            try {
                val edited = draft.copy(history = draft.history.push(Edits(rotation = 90, saturation = -0.5f)))
                decode(store.share(edited, ExportFormat.PNG)).inspect { bitmap ->
                    assertEquals(20, bitmap.width)
                    assertEquals(40, bitmap.height)
                    assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
                }
                decode(store.share(edited, ExportFormat.JPEG)).inspect { bitmap ->
                    val pixel = bitmap.getPixel(0, 0)
                    assertEquals(255, Color.alpha(pixel))
                    assertTrue(Color.red(pixel) >= 250)
                }
            } finally {
                File(context.filesDir, "drafts/${draft.id}").deleteRecursively()
            }
        }
    }

    private fun fixture(format: Bitmap.CompressFormat, block: (File) -> Unit) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File.createTempFile("fixture-", null, dir)
        try {
            Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).inspect { bitmap ->
                file.outputStream().use { out -> assertTrue(bitmap.compress(format, 95, out)) }
            }
            block(file)
        } finally {
            file.delete()
        }
    }

    private fun uri(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    private fun decode(uri: Uri): Bitmap = context.contentResolver.openInputStream(uri)!!.use {
        checkNotNull(BitmapFactory.decodeStream(it))
    }

    private inline fun Bitmap.inspect(block: (Bitmap) -> Unit) {
        try {
            block(this)
        } finally {
            recycle()
        }
    }
}
