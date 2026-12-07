package com.aiatelier.android

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class LocalModel(
    val title: Int, val filename: String, val version: String, val size: Long,
    val sha256: String, val url: String,
    val exactSize: Boolean = true, val license: String = "Apache 2.0",
) {
    ESPCN(R.string.model_espcn_name, "espcn-x3.onnx", "opset 10", 240078L,
        "85f36ff88cc504a24af5e0602148bc56a8aa09a58eca8c0da2756f3e8186035e",
        "https://huggingface.co/onnxmodelzoo/super-resolution-10/resolve/395472c/super-resolution-10.onnx"),
    LAMA(R.string.model_lama_name, "lama_fp32.onnx", "opset 17", 208044816L,
        "1faef5301d78db7dda502fe59966957ec4b79dd64e16f03ed96913c7a4eb68d6",
        "https://huggingface.co/gumka/lama-onnx/resolve/d979e5c755d09d8b146fc977c78ec3ea9cdc72ed/lama_fp32.onnx"),
    ESRGAN(R.string.model_esrgan_name, "realesr-general-x4v3.onnx", "opset 17", 5_000_000L,
        "1940a93ee08283a0a7286183186357b1688fe9fa8ede74604b424586aaddf112",
        "https://huggingface.co/CoderViking/realesr-general-x4v3-onnx/resolve/c6a9717/realesr-general-x4v3.onnx",
        exactSize = false, license = "BSD 3-Clause"),

    ESRGAN_X2(R.string.model_esrgan_x2, "real_esrgan_x2.onnx", "opset 17", 67_073_434L,
        "7115ba92e8a1bfa63d68558ef006ef3d91273a068d321b1439f8bb1c9179002c",
        "https://huggingface.co/SceneWorks/real-esrgan-onnx/resolve/09f741bac80a246b407da3ee902bf5f3291b602f/real_esrgan_x2.onnx",
        license = "BSD 3-Clause"),
    ESRGAN_X4(R.string.model_esrgan_x4, "real_esrgan_x4.onnx", "opset 17", 67_051_616L,
        "5c586662929cbc686c1a5c38d9c060dbdb4ea5863a1f7672b8c0761e6b89c033",
        "https://huggingface.co/SceneWorks/real-esrgan-onnx/resolve/09f741bac80a246b407da3ee902bf5f3291b602f/real_esrgan_x4.onnx",
        license = "BSD 3-Clause"),
    CROP_SUBJECT(R.string.model_crop_subject, "u2netp.onnx", "ONNX", 4_574_861L,
        "309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8",
        "https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx"),
    ;

    fun acceptsSize(bytes: Long) = if (exactSize) bytes == size else bytes in 1..size
}

internal class InvalidModel : IOException()
internal class MissingModel : IOException()

internal enum class ModelStage { DOWNLOADING, IMPORTING, CHECKING, EXPORTING, REMOVING }
internal data class ModelOperation(val stage: ModelStage, val bytes: Long = 0)

internal class ModelStore(private val context: Context, private val model: LocalModel = LocalModel.ESPCN) {
    private val folder = File(context.filesDir, "models")
    private val installed = File(folder, model.filename)
    private val partial = File(folder, "${model.filename}.download")

    fun installedFile(): File? = installed.takeIf { it.isFile && model.acceptsSize(it.length()) }
    fun hasPartialDownload() = partial.isFile && partial.length() in 1..model.size

    suspend fun download(progress: (ModelOperation) -> Unit) {
        folder.mkdirs()
        if (partial.length() > model.size) partial.delete()
        try {
            if (!model.exactSize || partial.length() < model.size) fetch(progress)
            validateAndInstall(partial, progress)
        } catch (error: InvalidModel) {
            partial.delete()
            throw error
        }
    }

    private suspend fun fetch(progress: (ModelOperation) -> Unit) {
        val offset = partial.length()
        progress(ModelOperation(ModelStage.DOWNLOADING, offset))
        val connection = URL(model.url).openConnection() as HttpsURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
        try {
            val code = connection.responseCode
            val range = connection.getHeaderField("Content-Range")
            val remoteSize = range?.substringAfterLast('/')?.toLongOrNull()
            val append = when {
                code == 200 -> false
                code == 206 && offset > 0 && remoteSize != null && model.acceptsSize(remoteSize) &&
                    range == "bytes $offset-${remoteSize - 1}/$remoteSize" -> true
                code == 416 && !model.exactSize && remoteSize == offset -> return
                else -> throw IOException("Unexpected download response")
            }
            connection.inputStream.use {
                copy(it, partial, if (append) offset else 0L, ModelStage.DOWNLOADING, progress)
            }
            val expected = if (append) remoteSize else connection.getHeaderField("Content-Length")?.toLongOrNull()
            if (expected != null && partial.length() != expected) throw IOException("Incomplete download")
        } finally {
            connection.disconnect()
        }
    }

    suspend fun import(uri: Uri, progress: (ModelOperation) -> Unit) {
        folder.mkdirs()
        val temporary = File.createTempFile("import-", ".tmp", folder)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("File unavailable")
            input.use { copy(it, temporary, 0, ModelStage.IMPORTING, progress) }
            if (!model.acceptsSize(temporary.length())) throw InvalidModel()
            validateAndInstall(temporary, progress)
        } finally {
            temporary.delete()
        }
    }

    fun export(uri: Uri) {
        val source = installedFile() ?: throw MissingModel()
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("File unavailable")
        output.use { out -> source.inputStream().use { it.copyTo(out) } }
    }

    fun remove() {
        if (installed.exists() && !installed.delete()) throw IOException("Could not remove model")
        if (partial.exists() && !partial.delete()) throw IOException("Could not remove download")
    }

    private suspend fun copy(
        input: InputStream, target: File, offset: Long, stage: ModelStage, progress: (ModelOperation) -> Unit,
    ) {
        val coroutine = currentCoroutineContext()
        java.io.FileOutputStream(target, offset > 0).use { output ->
            val buffer = ByteArray(32 * 1024)
            var bytes = offset
            var reported = offset
            while (true) {
                coroutine.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                if (bytes > model.size) throw InvalidModel()
                output.write(buffer, 0, count)
                if (bytes - reported >= 256 * 1024 || bytes == model.size) {
                    progress(ModelOperation(stage, bytes))
                    reported = bytes
                }
            }
            output.fd.sync()
        }
        if (stage == ModelStage.DOWNLOADING && model.exactSize && target.length() < model.size) {
            throw IOException("Incomplete download")
        }
    }

    private suspend fun validateAndInstall(temporary: File, progress: (ModelOperation) -> Unit) {
        progress(ModelOperation(ModelStage.CHECKING))
        val coroutine = currentCoroutineContext()
        coroutine.ensureActive()
        if (!model.acceptsSize(temporary.length())) throw InvalidModel()
        val digest = MessageDigest.getInstance("SHA-256")
        temporary.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                coroutine.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != model.sha256) throw InvalidModel()
        try {
            when (model) {
                LocalModel.CROP_SUBJECT -> CropSubject.validate(temporary)
                LocalModel.ESPCN -> OfflineUpscaler.validate(temporary)
                LocalModel.LAMA -> LamaInpainting.validate(temporary)
                LocalModel.ESRGAN -> EsrganTexture.validate(temporary)
                LocalModel.ESRGAN_X2 -> MultiUpscaler.validate(temporary, 2)
                LocalModel.ESRGAN_X4 -> MultiUpscaler.validate(temporary, 4)
            }
        } catch (_: Exception) {
            throw InvalidModel()
        }
        currentCoroutineContext().ensureActive()
        Files.move(temporary.toPath(), installed.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }
}

