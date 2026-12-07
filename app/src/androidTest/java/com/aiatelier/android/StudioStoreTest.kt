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

    @Test fun skinEdgeEditSurvivesReopeningAndMatchesFullResolutionPreview() {
        fixture(Bitmap.CompressFormat.PNG) { file ->
            Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).inspect { source ->
                for (y in 0 until source.height) {
                    for (x in 0 until source.width) {
                        source.setPixel(x, y, if (x < 20) Color.rgb(120, 95, 75) else Color.rgb(152, 127, 107))
                    }
                }
                file.outputStream().use { source.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            val draft = store.importPhoto(uri(file))
            val folder = File(context.filesDir, "drafts/${draft.id}")
            try {
                val stroke = MaskStroke(7f, false, listOf(MaskPoint(20f, 9f), MaskPoint(20f, 12f)))
                val edit = SkinEdgeEdit(1f, listOf(stroke))
                store.save(draft.copy(history = draft.history.push(Edits(skinEdges = listOf(edit)))))
                val saved = store.drafts().single { it.id == draft.id }
                assertEquals(listOf(edit), saved.history.current.skinEdges)
                assertTrue(saved.history.undo().current.skinEdges.isEmpty())
                val png = store.share(saved, ExportFormat.PNG)
                decode(png).inspect { output ->
                    assertEquals(Color.rgb(120, 95, 75), output.getPixel(19, 2))
                    assertEquals(Color.rgb(112, 87, 67), output.getPixel(19, 10))
                    assertEquals(Color.rgb(160, 135, 115), output.getPixel(20, 10))
                    val preview = store.regionImage(saved, saved.history.current)
                    preview.read(PixelAxis(19, 0, 2), PixelAxis(10, 0, 1)).bitmap.inspect { region ->
                        assertEquals(output.getPixel(19, 10), region.getPixel(0, 0))
                        assertEquals(output.getPixel(20, 10), region.getPixel(1, 0))
                    }
                }
            } finally {
                folder.deleteRecursively()
            }
        }
    }

    @Test fun localColorSurvivesReopeningAndRespectsErasedPixels() {
        fixture(Bitmap.CompressFormat.PNG) { file ->
            val gray = Color.rgb(80, 80, 80)
            Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).inspect { source ->
                source.eraseColor(gray)
                file.outputStream().use { source.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            val draft = store.importPhoto(uri(file))
            val folder = File(context.filesDir, "drafts/${draft.id}")
            try {
                val paint = MaskStroke(10f, false, listOf(MaskPoint(10f, 10f), MaskPoint(30f, 10f)))
                val erase = MaskStroke(4f, true, listOf(MaskPoint(20f, 10f)))
                val effect = LocalColorEdit(0.25f, 0f, 0f, listOf(paint, erase))
                store.save(draft.copy(history = draft.history.push(Edits(localColors = listOf(effect)))))
                val saved = store.drafts().single { it.id == draft.id }
                assertEquals(listOf(effect), saved.history.current.localColors)
                assertTrue(saved.history.undo().current.localColors.isEmpty())
                decode(store.share(saved, ExportFormat.PNG)).inspect { exported ->
                    assertTrue(Color.red(exported.getPixel(10, 10)) > Color.red(gray))
                    assertEquals(gray, exported.getPixel(20, 10))
                    assertEquals(gray, exported.getPixel(10, 0))
                    store.regionImage(saved, saved.history.current)
                        .read(PixelAxis(10, 0, 11), PixelAxis(10, 0, 1)).bitmap.inspect { region ->
                            assertEquals(exported.getPixel(10, 10), region.getPixel(0, 0))
                            assertEquals(exported.getPixel(20, 10), region.getPixel(10, 0))
                        }
                }
            } finally {
                folder.deleteRecursively()
            }
        }
    }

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
                val mask = listOf(MaskStroke(4f, false, listOf(MaskPoint(8f, 12f))),
                    MaskStroke(2f, true, listOf(MaskPoint(9f, 12f))))
                store.save(draft.copy(history = draft.history.push(Edits(brightness = 0.15f, mask = mask))))
                val reopened = StudioStore(context).drafts().single { it.id == draft.id }
                assertEquals(0.15f, reopened.history.current.brightness, 0f)
                assertEquals(mask, reopened.history.current.mask)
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

    @Test fun pixelRegionMatchesEditedPngAfterCropRotationAndFlip() {
        fixture(Bitmap.CompressFormat.PNG) { file ->
            val edits = Edits(rotation = 90, flip = true, left = 0.2f, bottom = 0.1f)
            val region = RegionImage(file, edits)
            val original = BitmapFactory.decodeFile(file.path)
            val expected = renderEdits(original, edits)
            try {
                assertEquals(expected.width, region.width)
                assertEquals(expected.height, region.height)
                val x = pixelAxis(region.width, 7, 0.65f)
                val y = pixelAxis(region.height, 9, 0.35f)
                region.read(x, y).bitmap.inspect { actual ->
                    val expectedPixels = IntArray(x.length * y.length)
                    val actualPixels = IntArray(expectedPixels.size)
                    expected.getPixels(expectedPixels, 0, x.length, x.source, y.source, x.length, y.length)
                    actual.getPixels(actualPixels, 0, x.length, 0, 0, x.length, y.length)
                    assertArrayEquals(expectedPixels, actualPixels)
                }
            } finally {
                expected.recycle()
                original.recycle()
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

    @Test fun resultReviewUsesTheOriginalEditSnapshotAndExportsTheExactPng() {
        fixture(Bitmap.CompressFormat.PNG) { file ->
            val original = store.importPhoto(uri(file))
            val origin = ResultOrigin(original.id, Edits(rotation = 90), quick = false)
            val result = store.importAi(file, origin)
            try {
                store.save(original.copy(history = original.history.push(Edits(left = 0.5f))))
                val reopened = StudioStore(context)
                val drafts = reopened.drafts().associateBy { it.id }
                val savedResult = drafts.getValue(result.id)
                assertEquals(origin, savedResult.origin)
                val review = reopened.savedReview(savedResult, drafts.getValue(original.id))
                try {
                    assertEquals(20, review.inputWidth)
                    assertEquals(40, review.inputHeight)
                    assertEquals(ExportSize(40, 20, false),
                        reopened.exportSize(savedResult, ExportFormat.PNG, review.file))
                    val exported = reopened.share(savedResult, ExportFormat.PNG, result = review.file)
                    context.contentResolver.openInputStream(exported)!!.use {
                        assertArrayEquals(file.readBytes(), it.readBytes())
                    }
                } finally {
                    review.original?.recycle()
                    review.enhanced.recycle()
                }
            } finally {
                listOf(original, result).forEach { File(context.filesDir, "drafts/${it.id}").deleteRecursively() }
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

