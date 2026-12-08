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
import android.util.LruCache
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import kotlin.math.roundToInt

internal data class Draft(
    val id: String, val history: History = History(), val name: String? = null,
    val enhanced: Boolean = false, val updatedAt: Long = System.currentTimeMillis(),
    val origin: ResultOrigin? = null,
)
internal data class ResultOrigin(
    val draftId: String, val edits: Edits, val quick: Boolean, val removalMethod: RemovalMethod? = null,
    val elapsedMs: Long? = null,
    val textureMs: Long? = null,
    val inlineEdit: Boolean = false,
)
internal data class ExportSize(val width: Int, val height: Int, val reduced: Boolean)
internal data class Preview(val bitmap: Bitmap, val reduced: Boolean)
internal class ImageLimit : IOException()
internal class OfflineStorageLimit : IOException()

internal enum class ExportFormat(val extension: String, val mime: String, val codec: Bitmap.CompressFormat) {
    JPEG("jpg", "image/jpeg", Bitmap.CompressFormat.JPEG),
    PNG("png", "image/png", Bitmap.CompressFormat.PNG);

    fun filename(id: String) = "Atelier-${id.take(8)}-${System.currentTimeMillis()}.$extension"
}

internal class StudioStore(private val context: Context) {
    private val root = File(context.filesDir, "drafts")
    private val previewCache = File(context.cacheDir, "thumbnails")
    private val studioPreviews = object : LruCache<String, Preview>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Preview): Int = value.bitmap.allocationByteCount
    }

    fun drafts(): List<Draft> = root.listFiles().orEmpty()
        .sortedByDescending { File(it, "draft.json").lastModified() }
        .mapNotNull { folder ->
            if (!File(folder, "source").isFile) return@mapNotNull null
            runCatching {
                val json = JSONObject(AtomicFile(File(folder, "draft.json")).readFully().decodeToString())
                val entries = json.getJSONArray("entries")
                val index = json.getInt("index")
                require(index in 0 until entries.length())
                val origin = json.optJSONObject("origin")?.let {
                    runCatching { ResultOrigin(it.getString("id"), readEdits(it.getJSONArray("edits")),
                        it.getBoolean("quick"), RemovalMethod.fromStored(it.optString("removalMethod")),
                        it.optLong("elapsedMs", -1).takeIf { elapsed -> elapsed >= 0 },
                        it.optLong("textureMs", -1).takeIf { elapsed -> elapsed >= 0 },
                        it.optBoolean("inlineEdit")) }.getOrNull()
                }
                Draft(folder.name, History(List(entries.length()) { readEdits(entries.getJSONArray(it)) }, index),
                    json.optString("name").takeIf { it.isNotBlank() }, json.optBoolean("enhanced"),
                    File(folder, "draft.json").lastModified(), origin)
            }.getOrNull()
        }

    fun save(draft: Draft) {
        val entries = JSONArray()
        draft.history.entries.forEach { entries.put(writeEdits(it)) }
        val json = JSONObject().put("entries", entries).put("index", draft.history.index)
            .put("name", draft.name).put("enhanced", draft.enhanced)
        draft.origin?.let {
            json.put("origin", JSONObject().put("id", it.draftId).put("edits", writeEdits(it.edits))
                .put("quick", it.quick).put("removalMethod", it.removalMethod?.name).put("elapsedMs", it.elapsedMs)
                .put("textureMs", it.textureMs).put("inlineEdit", it.inlineEdit))
        }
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

    fun importPhoto(uri: Uri): Draft = importImage(name = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()) {
        context.contentResolver.openInputStream(uri) ?: throw IOException("Missing image")
    }

    fun importAi(file: File, origin: ResultOrigin? = null): Draft =
        importImage(640L * 1024 * 1024, enhanced = true, origin = origin) { file.inputStream() }

    fun savedReview(draft: Draft, originalDraft: Draft?): OfflineResult {
        return reviewFile(source(draft), draft.origin, originalDraft, draft)
    }

    fun reviewFile(output: File, origin: ResultOrigin?, originalDraft: Draft?, savedDraft: Draft? = null): OfflineResult {
        val size = bounds(output)
        val original = originalDraft?.let { sourceDraft ->
            origin?.let { sourceDraft.copy(history = History().push(it.edits)) }
        }
        val region = if (original != null && origin?.quick == false) {
            regionImage(original, original.history.current)
        } else null
        val before = when {
            original == null -> null
            origin?.quick == true -> quickInput(original)
            else -> editedPreview(original)
        }
        return OfflineResult(before, decodeFile(output, 1200, 1_440_000).bitmap, output,
            size.outWidth, size.outHeight, region?.width ?: before?.width ?: 0,
            region?.height ?: before?.height ?: 0, region, origin, savedDraft)
    }

    private fun editedPreview(draft: Draft): Bitmap {
        val source = decode(draft, 1200, 1_440_000).bitmap
        var edited: Bitmap? = null
        try {
            return renderDraftEdits(draft, source, draft.history.current).also { edited = it }
        } finally {
            if (source !== edited) source.recycle()
        }
    }

    private fun offlineDirectory() = File(context.cacheDir, "offline-ai").apply { mkdirs() }

    fun offlineFile(taskId: Long? = null): File {
        val directory = offlineDirectory()
        return if (taskId == null) File.createTempFile("result-", ".png", directory)
        else File(directory, "task-$taskId.png")
    }

    fun upscalePlan(input: UpscaleSize, output: UpscaleSize) =
        UpscalePlan(input, output, upscaleLimit(input, output,
            Runtime.getRuntime().maxMemory(), offlineDirectory().usableSpace))

    fun checkUpscale(input: UpscaleSize, output: UpscaleSize): UpscaleCheck {
        val heap = Runtime.getRuntime().maxMemory()
        val free = offlineDirectory().usableSpace
        val error = upscaleLimit(input, output, heap, free)
        val suggestion = if (error == null) null else upscalePresets.asReversed().firstOrNull {
            val candidate = input.scaled(it.toDouble())
            candidate != output && candidate.width <= output.width && candidate.height <= output.height &&
                upscaleLimit(input, candidate, heap, free) == null
        }
        return UpscaleCheck(UpscalePlan(input, output, error), suggestion)
    }

    fun upscalePreviewThumbnail(draft: Draft) = editedPreview(draft)

    fun upscalePreview(draft: Draft, plan: UpscalePlan, model: File, center: androidx.compose.ui.geometry.Offset,
        check: () -> Unit,
    ): UpscalePreview {
        val full = regionImage(draft, draft.history.current)
        if (UpscaleSize(full.width, full.height) != plan.input) throw ImageLimit()
        val sample = UpscaleSize(minOf(full.width, UPSCALE_SAMPLE_EDGE), minOf(full.height, UPSCALE_SAMPLE_EDGE))
        val left = sampleOffset(center.x, full.width, sample.width)
        val top = sampleOffset(center.y, full.height, sample.height)
        val target = UpscaleSize(
            (sample.width * plan.output.width.toDouble() / full.width).roundToInt(),
            (sample.height * plan.output.height.toDouble() / full.height).roundToInt(),
        )
        val factor = if (plan.output.modelFor(plan.input) == LocalModel.ESRGAN_X2) 2 else 4
        val file = offlineFile()
        try {
            return full.withReader { read ->
                file.outputStream().buffered().use { out ->
                    MultiUpscaler.write(model, sample, target, out, { x, y, w, h ->
                        read(PixelAxis(left + x, 0, w), PixelAxis(top + y, 0, h)).bitmap
                    }, { _, _ -> check() }, factor)
                }
                check()
                val enhanced = decodeFile(file, 1024, 1_048_576).bitmap
                try {
                    UpscalePreview(read(PixelAxis(left, 0, sample.width), PixelAxis(top, 0, sample.height)).bitmap,
                        enhanced, androidx.compose.ui.geometry.Offset(
                            (left + sample.width / 2f) / full.width, (top + sample.height / 2f) / full.height))
                } catch (error: Throwable) {
                    enhanced.recycle()
                    throw error
                }
            }
        } finally {
            file.delete()
        }
    }

    private fun quickInput(draft: Draft): Bitmap {
        val source = decode(draft, 2048, minOf(1_000_000L, Runtime.getRuntime().maxMemory() / 100)).bitmap
        var edited: Bitmap? = null
        try {
            return renderDraftEdits(draft, source, draft.history.current).also { edited = it }
        } finally {
            if (source !== edited) source.recycle()
        }
    }

    fun expandOffline(
        draft: Draft, file: File, model: File, expansion: Expansion, mirrored: Boolean, check: () -> Unit,
    ): OfflineResult {
        val edits = draft.history.current
        val source = regionImage(draft, edits)
        val input = UpscaleSize(source.width, source.height)
        if (!expansion.hasExtension || !expansion.fits(input)) throw ImageLimit()
        val output = expansion.output(input)
        if (file.parentFile!!.usableSpace < 4L * output.width * output.height + 16L * 1024 * 1024) {
            throw OfflineStorageLimit()
        }
        val preview = editedPreview(draft)
        try {
            writeOutpainting(file, model, source, preview, expansion, mirrored, check)
            check()
            return OfflineResult(preview, decodeFile(file, 1200, 1_440_000).bitmap, file,
                output.width, output.height, source.width, source.height, source,
                ResultOrigin(draft.id, edits, quick = false))
        } catch (error: Throwable) {
            preview.recycle()
            throw error
        }
    }

    fun enhanceOffline(
        draft: Draft, file: File, model: File, plan: UpscalePlan, progress: (Int, Int) -> Unit,
    ): OfflineResult {
        val full = regionImage(draft, draft.history.current)
        val input = UpscaleSize(full.width, full.height)
        val output = plan.output
        if (input != plan.input) throw ImageLimit()
        when (upscalePlan(input, output).error) {
            R.string.offline_storage_limit -> throw OfflineStorageLimit()
            R.string.offline_size_limit -> throw ImageLimit()
        }
        file.outputStream().buffered().use { out ->
            full.withReader { read ->
                MultiUpscaler.write(model, input, output, out, { x, y, w, h ->
                    read(PixelAxis(x, 0, w), PixelAxis(y, 0, h)).bitmap
                }, progress)
            }
        }
        val result = decodeFile(file, 1200, 1_440_000).bitmap
        try {
            return OfflineResult(editedPreview(draft), result, file, output.width, output.height, input.width, input.height,
                full, ResultOrigin(draft.id, draft.history.current, quick = false))
        } catch (error: Throwable) {
            result.recycle()
            throw error
        }
    }

    fun checkPatternSample(draft: Draft, donor: DonorArea, context: LamaContext, check: () -> Unit) {
        val edits = draft.history.current
        val source = regionImage(draft, Edits())
        val geometry = MaskGeometry(source.width, source.height, edits)
        regionImage(draft, edits).withReader { read ->
            prepareRemoval(geometry, edits.mask, read, donor, context, check).pattern(check)
        }
    }

    fun removeOffline(
        draft: Draft, file: File, donor: DonorArea?, model: File, context: LamaContext,
        texture: Boolean, textureModel: File?, connectPattern: Boolean, progress: (Int, Int) -> Unit,
        detailStrength: Float? = null,
    ): OfflineResult {
        val started = android.os.SystemClock.elapsedRealtime()
        val edits = draft.history.current
        val source = regionImage(draft, Edits())
        val geometry = MaskGeometry(source.width, source.height, edits)
        val image = regionImage(draft, edits)
        val width = image.width
        val height = image.height
        val pixels = width.toLong() * height
        if (maxOf(width, height) > 16384 || pixels > 64_000_000) throw ImageLimit()
        if (file.parentFile!!.usableSpace < pixels * 5 + 8 * 1024 * 1024) throw OfflineStorageLimit()
        val bandHeight = (1_048_576 / width).coerceIn(1, 256)
        val total = (height + bandHeight - 1) / bandHeight
        val (method, textureMs) = image.withReader { read ->
            val patch = removalPatch(geometry, edits.mask, read, donor, model, context, texture, textureModel, connectPattern, detailStrength) {
                progress(0, 0)
            }
            val band = IntArray(width * bandHeight)
            file.outputStream().buffered().use { out ->
                writeUpscalePng(out, width, height) { writeRow ->
                    for (top in 0 until height step bandHeight) {
                        progress(top / bandHeight, total)
                        val rows = minOf(bandHeight, height - top)
                        val tile = read(PixelAxis(0, 0, width), PixelAxis(top, 0, rows)).bitmap
                        try {
                            tile.getPixels(band, 0, width, 0, 0, width, rows)
                        } finally {
                            tile.recycle()
                        }
                        for (row in 0 until rows) {
                            val y = top + row
                            if (y >= patch.bounds.top && y < patch.bounds.bottom) {
                                val start = (y - patch.bounds.top) * patch.bounds.width()
                                for (x in 0 until patch.bounds.width()) {
                                    if (patch.mask[start + x]) {
                                        band[row * width + patch.bounds.left + x] = patch.pixels[start + x]
                                    }
                                }
                            }
                            writeRow(band, row * width, width)
                        }
                    }
                }
            }
            patch.method to patch.textureMs
        }
        progress(total, total)
        val elapsed = android.os.SystemClock.elapsedRealtime() - started
        return reviewFile(file, ResultOrigin(draft.id, edits, quick = false, removalMethod = method,
            elapsedMs = elapsed, textureMs = textureMs), draft)
    }

    private fun importImage(
        limit: Long = 128L * 1024 * 1024, name: String? = null, enhanced: Boolean = false,
        origin: ResultOrigin? = null, open: () -> java.io.InputStream,
    ): Draft {
        val draft = Draft(UUID.randomUUID().toString(), name = name, enhanced = enhanced, origin = origin)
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
                        if (bytes > limit) throw ImageLimit()
                        out.write(buffer, 0, count)
                    }
                }
            }
            if (enhanced) {
                decode(draft, 384, 384L * 384).bitmap.recycle()
                save(draft)
            } else {
                val preview = decodeStudioPreview(draft)
                save(draft)
                studioPreviews.put(draft.id, preview)
            }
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

    private val skinEdgeModel = ModelStore(context, LocalModel.ESRGAN)

    fun regionImage(draft: Draft, edits: Edits) =
        RegionImage(source(draft), edits, skinEdgeModel = requiredSkinEdgeModel(edits))

    private fun requiredSkinEdgeModel(edits: Edits): File? =
        if (edits.skinEdges.isEmpty()) null else skinEdgeModel.installedFile() ?: throw MissingModel()

    fun preview(draft: Draft): Preview = studioPreviews.get(draft.id)
        ?: decodeStudioPreview(draft).also { studioPreviews.put(draft.id, it) }

    private fun decodeStudioPreview(draft: Draft): Preview = decode(draft, 1600, 2_560_000)

    fun saveToGallery(draft: Draft, format: ExportFormat, quality: Int = 95, result: File? = null, reduce: Boolean = false): Uri {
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
            write(draft, format, uri, quality, result, reduce)
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            if (resolver.update(uri, values, null, null) != 1) throw IOException("Unable to publish image")
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        return uri
    }

    fun saveToDocument(draft: Draft, format: ExportFormat, uri: Uri, quality: Int = 95, result: File? = null, reduce: Boolean = false) = write(draft, format, uri, quality, result, reduce)

    fun share(draft: Draft, format: ExportFormat, quality: Int = 95, result: File? = null, reduce: Boolean = false): Uri {
        val directory = File(context.cacheDir, "exports")
        directory.mkdirs()
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000
        directory.listFiles().orEmpty().filter { it.lastModified() < cutoff }.forEach { it.delete() }
        val file = File.createTempFile("atelier-", ".${format.extension}", directory)
        try {
            encode(draft, format, quality, result, reduce, file)
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file, format.filename(draft.id))
    }

    fun exportSize(draft: Draft, format: ExportFormat? = null, result: File? = null, reduce: Boolean = false): ExportSize {
        if (result != null && format == ExportFormat.PNG && !reduce) {
            val size = bounds(result)
            return ExportSize(size.outWidth, size.outHeight, false)
        }
        if (!reduce) {
            val image = exportImage(draft, result)
            return ExportSize(image.width, image.height, false)
        }
        val preview = decodeFile(result ?: source(draft), 8192, exportPixelLimit())
        return try {
            val bitmap = preview.bitmap
            val edits = if (result == null) draft.history.current else Edits()
            val layout = ImageTransform(bitmap.width, bitmap.height, edits)
            ExportSize(layout.width, layout.height, preview.reduced)
        } finally {
            preview.bitmap.recycle()
        }
    }

    fun requiresReducedExport(draft: Draft, result: File? = null): Boolean =
        sampleFor(bounds(result ?: source(draft)), 8192, exportPixelLimit()) > 1

    private fun exportImage(draft: Draft, result: File?): RegionImage =
        if (result == null) regionImage(draft, draft.history.current) else RegionImage(result, Edits())

    private fun write(draft: Draft, format: ExportFormat, uri: Uri, quality: Int, result: File?, reduce: Boolean) {
        val encoded = File.createTempFile("export-", ".tmp", context.cacheDir)
        try {
            encode(draft, format, quality, result, reduce, encoded)
            val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Missing output")
            out.use { encoded.inputStream().use { input -> input.copyTo(it) } }
        } finally {
            encoded.delete()
        }
    }

    private fun encode(
        draft: Draft, format: ExportFormat, quality: Int, result: File?, reduce: Boolean, file: File,
    ) {
        val size = exportSize(draft, format, result, reduce)
        file.outputStream().buffered().use { render(draft, format, it, quality, result, size.reduced) }
        val actual = bounds(file)
        if (actual.outWidth != size.width || actual.outHeight != size.height || actual.outMimeType != format.mime) {
            throw IOException("Unexpected export dimensions or format")
        }
    }

    private fun render(draft: Draft, format: ExportFormat, out: OutputStream, quality: Int, result: File?, reduce: Boolean) {
        if (!reduce && result != null && format == ExportFormat.PNG) {
            result.inputStream().use { it.copyTo(out) }
            return
        }
        if (!reduce && (requiresReducedExport(draft, result) ||
                (result == null && draft.history.current.skinEdges.isNotEmpty()))) {
            val image = exportImage(draft, result)
            when (format) {
                ExportFormat.PNG -> writeFullResolutionPng(image, out)
                ExportFormat.JPEG -> writeBandedJpeg(image, out, quality)
            }
            return
        }
        val original = decodeFile(result ?: source(draft), 8192, exportPixelLimit()).bitmap
        try {
            val edited = renderDraftEdits(draft, original, if (result == null) draft.history.current else Edits(),
                format == ExportFormat.JPEG)
            try {
                if (!edited.compress(format.codec, quality, out)) throw IOException("Unable to encode image")
            } finally {
                if (edited !== original) edited.recycle()
            }
        } finally {
            original.recycle()
        }
    }

    private fun writeFullResolutionPng(image: RegionImage, output: OutputStream) {
        val width = image.width
        val bandHeight = (1_048_576 / width).coerceIn(1, 256)
        val band = IntArray(width * bandHeight)
        image.withReader { read ->
            writeUpscalePng(output, width, image.height) { writeRow ->
                for (top in 0 until image.height step bandHeight) {
                    val rows = minOf(bandHeight, image.height - top)
                    val tile = read(PixelAxis(0, 0, width), PixelAxis(top, 0, rows)).bitmap
                    try {
                        tile.getPixels(band, 0, width, 0, 0, width, rows)
                    } finally {
                        tile.recycle()
                    }
                    for (row in 0 until rows) writeRow(band, row * width, width)
                }
            }
        }
    }

    fun renderDraftEdits(
        draft: Draft, bitmap: Bitmap, edits: Edits, flatten: Boolean = false, check: () -> Unit = {},
    ): Bitmap {
        val source = if (edits.skinEdges.isEmpty() && edits.localColors.isEmpty()) null else regionImage(draft, Edits())
        return renderEdits(bitmap, edits, flatten, source?.width ?: bitmap.width,
            source?.height ?: bitmap.height, requiredSkinEdgeModel(edits), check)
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

    internal fun writeEdits(edits: Edits) = JSONArray(listOf(
        edits.rotation, edits.flip, edits.left, edits.top, edits.right, edits.bottom,
        edits.brightness, edits.contrast, edits.saturation,
        writeMask(edits.mask),
        JSONArray(edits.skinEdges.map { JSONArray(listOf(it.strength, writeMask(it.strokes))) }),
        edits.straighten, edits.keepCorners,
        JSONArray(edits.localColors.map {
            JSONArray(listOf(it.brightness, it.contrast, it.saturation, writeMask(it.strokes)))
        }),
    ))

    private fun writeMask(strokes: List<MaskStroke>) = JSONArray(strokes.map { stroke ->
        JSONArray(listOf(stroke.diameter, stroke.erase, JSONArray(stroke.points.map { point ->
            JSONArray(listOf(point.x, point.y))
        }), stroke.fill))
    })

    internal fun readEdits(row: JSONArray) = Edits(
        row.getInt(0), row.getBoolean(1), row.getDouble(2).toFloat(), row.getDouble(3).toFloat(),
        row.getDouble(4).toFloat(), row.getDouble(5).toFloat(), row.getDouble(6).toFloat(),
        row.getDouble(7).toFloat(), row.getDouble(8).toFloat(),
        readMask(row.optJSONArray(9)),
        row.optJSONArray(10)?.let { effects ->
            List(effects.length()) { index ->
                val effect = effects.getJSONArray(index)
                SkinEdgeEdit(effect.getDouble(0).toFloat(), readMask(effect.optJSONArray(1)))
            }
        }.orEmpty(),
        row.optDouble(11, 0.0).toFloat().takeIf { it in -45f..45f } ?: 0f,
        row.optBoolean(12),
        row.optJSONArray(13)?.let { effects ->
            List(effects.length()) { index ->
                val effect = effects.getJSONArray(index)
                LocalColorEdit(effect.getDouble(0).toFloat(), effect.getDouble(1).toFloat(),
                    effect.getDouble(2).toFloat(), readMask(effect.optJSONArray(3)))
            }
        }.orEmpty(),
    )

    private fun readMask(row: JSONArray?) =
        row?.let { strokes ->
            List(strokes.length()) { index ->
                val stroke = strokes.getJSONArray(index)
                val points = stroke.getJSONArray(2)
                MaskStroke(stroke.getDouble(0).toFloat(), stroke.getBoolean(1), List(points.length()) {
                    val point = points.getJSONArray(it)
                    MaskPoint(point.getDouble(0).toFloat(), point.getDouble(1).toFloat())
                }, fill = stroke.optBoolean(3, false))
            }
        }.orEmpty()
}

internal fun renderEdits(
    source: Bitmap, edits: Edits, flatten: Boolean = false,
    sourceWidth: Int = source.width, sourceHeight: Int = source.height,
    skinEdgeModel: File? = null, check: () -> Unit = {},
): Bitmap {
    if (edits == Edits() && !flatten) return source
    val layout = ImageTransform(source.width, source.height, edits)
    val output = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    if (flatten) canvas.drawColor(android.graphics.Color.WHITE)
    canvas.save()
    layout.contentPath?.let { canvas.clipPath(it) }
    canvas.drawBitmap(source, layout.matrix, editPaint(edits))
    canvas.restore()
    if (edits.localColors.isNotEmpty()) {
        applyLocalColors(output, 0, 0, MaskGeometry(source.width, source.height, edits),
            edits.localColors, source.width.toFloat() / sourceWidth, source.height.toFloat() / sourceHeight, check)
    }
    if (edits.skinEdges.isNotEmpty()) {
        val scaleX = source.width.toFloat() / sourceWidth
        val scaleY = source.height.toFloat() / sourceHeight
        val geometry = MaskGeometry(source.width, source.height, edits)
        for (effect in edits.skinEdges) {
            val scaled = effect.strokes.map { stroke ->
                stroke.copy(diameter = stroke.diameter * minOf(scaleX, scaleY),
                    points = stroke.points.map { MaskPoint(it.x * scaleX, it.y * scaleY) })
            }
            applySkinEdgeInBands(output, geometry, effect.copy(strokes = scaled),
                skinEdgeModel ?: throw MissingModel(), check)
        }
    }
    return output
}

internal fun editPaint(edits: Edits): Paint {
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
    return Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(color)
    }
}
