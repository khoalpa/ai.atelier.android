package com.aiatelier.android

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.AtomicFile
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import kotlin.math.roundToInt

internal data class Draft(val id: String, val history: History = History())
internal data class Preview(val bitmap: Bitmap, val reduced: Boolean)
internal class ImageLimit : IOException()

internal enum class ExportFormat(val extension: String, val mime: String, val codec: Bitmap.CompressFormat) {
    JPEG("jpg", "image/jpeg", Bitmap.CompressFormat.JPEG),
    PNG("png", "image/png", Bitmap.CompressFormat.PNG);

    fun filename(id: String) = "Atelier-${id.take(8)}-${System.currentTimeMillis()}.$extension"
}

internal class StudioStore(private val context: Context) {
    private val root = File(context.filesDir, "drafts")
    private val previewCache = File(context.cacheDir, "thumbnails")

    fun drafts(): List<Draft> = root.listFiles().orEmpty()
        .sortedByDescending { File(it, "draft.json").lastModified() }
        .mapNotNull { folder ->
            if (!File(folder, "source").isFile) return@mapNotNull null
            runCatching {
                val json = JSONObject(AtomicFile(File(folder, "draft.json")).readFully().decodeToString())
                val entries = json.getJSONArray("entries")
                val index = json.getInt("index")
                require(index in 0 until entries.length())
                Draft(folder.name, History(List(entries.length()) { readEdits(entries.getJSONArray(it)) }, index))
            }.getOrNull()
        }

    fun save(draft: Draft) {
        val entries = JSONArray()
        draft.history.entries.forEach { edits ->
            val row = JSONArray()
            listOf(edits.rotation, edits.flip, edits.left, edits.top, edits.right, edits.bottom,
                edits.brightness, edits.contrast, edits.saturation).forEach { row.put(it) }
            entries.put(row)
        }
        val json = JSONObject().put("entries", entries).put("index", draft.history.index)
        val file = AtomicFile(File(File(root, draft.id), "draft.json"))
        val stream = file.startWrite()
        try {
            stream.write(json.toString().encodeToByteArray())
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    fun importPhoto(uri: Uri): Draft = importImage {
        context.contentResolver.openInputStream(uri) ?: throw IOException("Missing image")
    }

    fun importAi(file: File): Draft = importImage { file.inputStream() }

    fun offlineFile(): File {
        val directory = File(context.cacheDir, "offline-ai").apply { mkdirs() }
        return File.createTempFile("result-", ".png", directory)
    }

    fun enhanceOffline(draft: Draft, file: File, progress: (Int, Int) -> Unit): OfflineResult {
        val original = decode(draft, 2048, minOf(1_000_000L, Runtime.getRuntime().maxMemory() / 100)).bitmap
        try {
            val edited = renderEdits(original, draft.history.current)
            try {
                val enhanced = OfflineUpscaler(context).upscale(edited, progress)
                try {
                    file.outputStream().use { out ->
                        if (!enhanced.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("Unable to encode input")
                    }
                    return OfflineResult(checkNotNull(edited.copy(Bitmap.Config.ARGB_8888, false)),
                        smallPreview(enhanced), file, enhanced.width, enhanced.height)
                } finally {
                    enhanced.recycle()
                }
            } finally {
                if (edited !== original) edited.recycle()
            }
        } finally {
            original.recycle()
        }
    }

    private fun smallPreview(bitmap: Bitmap): Bitmap {
        val factor = minOf(1f, 1200f / maxOf(bitmap.width, bitmap.height))
        val preview = Bitmap.createScaledBitmap(
            bitmap, (bitmap.width * factor).roundToInt().coerceAtLeast(1),
            (bitmap.height * factor).roundToInt().coerceAtLeast(1), true,
        )
        return if (preview !== bitmap) preview else checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false))
    }

    private fun importImage(open: () -> java.io.InputStream): Draft {
        val draft = Draft(UUID.randomUUID().toString())
        val input = source(draft)
        if (!input.parentFile!!.mkdirs()) throw IOException("Unable to create draft directory")
        try {
            open().use {
                input.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var bytes = 0L
                    while (true) {
                        val count = it.read(buffer)
                        if (count < 0) break
                        bytes += count
                        if (bytes > 128L * 1024 * 1024) throw ImageLimit()
                        out.write(buffer, 0, count)
                    }
                }
            }
            decode(draft, 384, 384L * 384).bitmap.recycle()
            save(draft)
        } finally {
            if (!File(input.parentFile, "draft.json").isFile) input.parentFile?.deleteRecursively()
        }
        return draft
    }

    fun thumbnail(draft: Draft): Bitmap {
        previewCache.mkdirs()
        val key = File(previewCache, "${draft.id}.png")
        BitmapFactory.decodeFile(key.path)?.let { return it }
        return decode(draft, 256, 256L * 256).bitmap.also { bitmap ->
            runCatching { key.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    fun preview(draft: Draft): Preview = decode(draft, 1600, 2_560_000)

    fun saveToGallery(draft: Draft, format: ExportFormat): Uri {
        check(Build.VERSION.SDK_INT >= 29)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, format.filename(draft.id))
            put(MediaStore.Images.Media.MIME_TYPE, format.mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/AI Atelier")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Unable to create gallery image")
        try {
            write(draft, format, uri)
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            if (resolver.update(uri, values, null, null) != 1) throw IOException("Unable to publish image")
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        return uri
    }

    fun saveToDocument(draft: Draft, format: ExportFormat, uri: Uri) = write(draft, format, uri)

    fun share(draft: Draft, format: ExportFormat): Uri {
        val directory = File(context.cacheDir, "exports")
        directory.mkdirs()
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000
        directory.listFiles().orEmpty().filter { it.lastModified() < cutoff }.forEach { it.delete() }
        val file = File(directory, format.filename(draft.id))
        try {
            FileOutputStream(file).use { out -> render(draft, format, out) }
        } catch (error: Exception) {
            file.delete()
            throw error
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    fun requiresReducedExport(draft: Draft): Boolean = sampleFor(bounds(source(draft)), 8192, exportPixelLimit()) > 1

    private fun write(draft: Draft, format: ExportFormat, uri: Uri) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Missing output")
        out.use { render(draft, format, it) }
    }

    private fun render(draft: Draft, format: ExportFormat, out: OutputStream) {
        val original = decode(draft, 8192, exportPixelLimit()).bitmap
        try {
            val edited = renderEdits(original, draft.history.current, format == ExportFormat.JPEG)
            try {
                if (!edited.compress(format.codec, 95, out)) throw IOException("Unable to encode image")
            } finally {
                if (edited !== original) edited.recycle()
            }
        } finally {
            original.recycle()
        }
    }

    private fun exportPixelLimit() = minOf(16_777_216L, Runtime.getRuntime().maxMemory() / 16)

    private fun source(draft: Draft) = File(File(root, draft.id), "source")

    private fun bounds(file: File): BitmapFactory.Options {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) throw IOException("Unsupported image")
        return options
    }

    private fun sampleFor(bounds: BitmapFactory.Options, edge: Int, pixels: Long): Int {
        var sample = 1
        while (true) {
            val width = (bounds.outWidth.toLong() + sample - 1) / sample
            val height = (bounds.outHeight.toLong() + sample - 1) / sample
            if (maxOf(width, height) <= edge && width * height <= pixels) return sample
            sample *= 2
        }
    }

    private fun decode(draft: Draft, edge: Int, pixels: Long): Preview = decodeFile(source(draft), edge, pixels)

    private fun decodeFile(file: File, edge: Int, pixels: Long): Preview {
        val sample = sampleFor(bounds(file), edge, pixels)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        }
        val raw = BitmapFactory.decodeFile(file.path, options) ?: throw IOException("Unable to decode image")
        val exif = runCatching { ExifInterface(file) }.getOrNull()
        val matrix = Matrix()
        if (exif?.isFlipped == true) matrix.postScale(-1f, 1f)
        matrix.postRotate(exif?.rotationDegrees?.toFloat() ?: 0f)
        val bitmap = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (bitmap !== raw) raw.recycle()
        return Preview(bitmap, sample > 1)
    }

    private fun readEdits(row: JSONArray) = Edits(
        row.getInt(0), row.getBoolean(1), row.getDouble(2).toFloat(), row.getDouble(3).toFloat(),
        row.getDouble(4).toFloat(), row.getDouble(5).toFloat(), row.getDouble(6).toFloat(),
        row.getDouble(7).toFloat(), row.getDouble(8).toFloat(),
    )
}

internal fun renderEdits(source: Bitmap, edits: Edits, flatten: Boolean = false): Bitmap {
    if (edits == Edits() && !flatten) return source
    val transform = Matrix().apply {
        postRotate(edits.rotation.toFloat())
        if (edits.flip) postScale(-1f, 1f)
    }
    val bounds = android.graphics.RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
    transform.mapRect(bounds)
    val crop = edits.crop(bounds.width().roundToInt(), bounds.height().roundToInt())
    transform.postTranslate(-bounds.left - crop.x, -bounds.top - crop.y)

    val output = Bitmap.createBitmap(crop.width, crop.height, Bitmap.Config.ARGB_8888)
    val scale = 1f + edits.contrast
    val bias = (1f - scale) * 127.5f + edits.brightness * 255f
    val color = ColorMatrix().apply {
        setSaturation(1f + edits.saturation)
        postConcat(ColorMatrix(floatArrayOf(
            scale, 0f, 0f, 0f, bias,
            0f, scale, 0f, 0f, bias,
            0f, 0f, scale, 0f, bias,
            0f, 0f, 0f, 1f, 0f,
        )))
    }
    val canvas = Canvas(output)
    if (flatten) canvas.drawColor(android.graphics.Color.WHITE)
    canvas.drawBitmap(source, transform, Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(color)
    })
    return output
}