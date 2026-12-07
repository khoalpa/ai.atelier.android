package com.aiatelier.android

import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

class BetaAcceptanceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = StudioStore(context)

    @Test fun largePhotosExportAtFullSizeAndRetainTheSource() {
        auditExport(4095, 6144)
        auditExport(8000, 6000)
    }

    @Test fun englishAndVietnameseLabelsResolveInBothUiModes() {
        for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            assertEquals("Import photo", label("en", mode, R.string.import_photo))
            assertEquals("Nhập ảnh", label("vi", mode, R.string.import_photo))
            assertEquals("Upscale 3×", label("en", mode, R.string.ai_enhance))
            assertEquals("Tăng độ phân giải 3×", label("vi", mode, R.string.ai_enhance))
        }
    }

    private fun label(language: String, night: Int, resource: Int): String {
        val configuration = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        }
        return context.createConfigurationContext(configuration).getString(resource)
    }

    private fun auditExport(width: Int, height: Int) {
        val exports = File(context.cacheDir, "exports").apply { mkdirs() }
        val input = File.createTempFile("acceptance-", ".png", exports)
        try {
            makeRgbPng(input, width, height)
            val original = input.readBytes()
            val start = SystemClock.elapsedRealtime()
            val draft = store.importPhoto(FileProvider.getUriForFile(context, "${context.packageName}.files", input))
            val directory = File(context.filesDir, "drafts/${draft.id}")
            try {
                assertEquals(width to height, dimensions(File(directory, "source")))
                assertTrue(original.contentEquals(File(directory, "source").readBytes()))
                for (format in ExportFormat.entries) {
                    assertEquals(ExportSize(width, height, false), store.exportSize(draft, format))
                    val shared = store.share(draft, format)
                    assertEquals(width to height, dimensions(shared))
                    // Decode the scan data too, including the last band.
                    val options = BitmapFactory.Options().apply { inSampleSize = 8 }
                    val decoded = context.contentResolver.openInputStream(shared)!!.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }!!
                    try {
                        assertTrue(decoded.getPixel(decoded.width / 2, decoded.height - 1) and 0xffffff != 0)
                    } finally {
                        decoded.recycle()
                    }
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        val saved = store.saveToGallery(draft, format)
                        try {
                            assertEquals(width to height, dimensions(saved))
                        } finally {
                            context.contentResolver.delete(saved, null, null)
                        }
                    }
                }
                if (width == 4095) {
                    val edits = Edits(rotation = 90, left = 0.25f, bottom = 0.25f)
                    val rotated = draft.copy(history = draft.history.push(edits))
                    val crop = edits.crop(height, width)
                    for (format in ExportFormat.entries) {
                        assertEquals(ExportSize(crop.width, crop.height, false), store.exportSize(rotated, format))
                        assertEquals(crop.width to crop.height, dimensions(store.share(rotated, format)))
                    }
                }
                val smaller = store.exportSize(draft, ExportFormat.PNG, reduce = true)
                assertTrue(smaller.reduced && smaller.width < width && smaller.height < height)
                assertEquals(smaller.width to smaller.height, dimensions(store.share(draft, ExportFormat.PNG, reduce = true)))
                assertTrue(original.contentEquals(File(directory, "source").readBytes()))
                Log.i("AtelierBeta", "${width}x${height} exported in ${SystemClock.elapsedRealtime() - start} ms")
            } finally {
                directory.deleteRecursively()
            }
        } finally {
            input.delete()
        }
    }

    private fun dimensions(file: File): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        return options.outWidth to options.outHeight
    }

    private fun dimensions(uri: Uri): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options) }
        return options.outWidth to options.outHeight
    }

    // Generate a full-resolution fixture while holding only one scanline in memory.
    private fun makeRgbPng(file: File, width: Int, height: Int) {
        val header = ByteArrayOutputStream().apply {
            DataOutputStream(this).apply {
                writeInt(width)
                writeInt(height)
                write(byteArrayOf(8, 2, 0, 0, 0))
            }
        }.toByteArray()
        val compressed = ByteArrayOutputStream()
        val scanline = ByteArray(1 + width * 3)
        for (index in 1 until scanline.size) scanline[index] = (index % 97).toByte()
        DeflaterOutputStream(compressed).use { out -> repeat(height) { out.write(scanline) } }
        DataOutputStream(file.outputStream()).use { out ->
            out.writeLong(0x89504e470d0a1a0aUL.toLong())
            out.chunk("IHDR", header)
            out.chunk("IDAT", compressed.toByteArray())
            out.chunk("IEND", byteArrayOf())
        }
    }

    private fun DataOutputStream.chunk(type: String, bytes: ByteArray) {
        val name = type.encodeToByteArray()
        val crc = CRC32().apply { update(name); update(bytes) }
        writeInt(bytes.size)
        write(name)
        write(bytes)
        writeInt(crc.value.toInt())
    }
}
