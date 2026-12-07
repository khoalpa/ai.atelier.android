package com.aiatelier.android

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class AtelierUpdate(
    val versionCode: Long,
    val versionName: String,
    val size: Long,
    val sha256: String,
    val notes: String,
    val apkUrl: String,
)

internal class InvalidAtelierUpdate : IOException()

internal class AppUpdateStore(private val context: Context) {
    private val preferences = context.getSharedPreferences("atelier-updates", Context.MODE_PRIVATE)
    private val directory = File(context.cacheDir, "updates")
    val lastChecked get() = preferences.getLong("last-checked", 0)

    suspend fun check(): AtelierUpdate? = withContext(Dispatchers.IO) {
        val installed = context.packageManager.getPackageInfo(context.packageName, 0)
        val installedCode = PackageInfoCompat.getLongVersionCode(installed)
        val beta = installed.versionName.orEmpty().contains("-beta", ignoreCase = true)
        var newest: AtelierUpdate? = null
        var page = 1
        do {
            val releases = JSONArray(readText("https://api.github.com/repos/$REPOSITORY/releases?per_page=30&page=$page", 4_000_000))
            for (index in 0 until releases.length()) {
                val release = releases.getJSONObject(index)
                if (release.getBoolean("draft") || (release.getBoolean("prerelease") && !beta)) continue
                val update = readUpdate(release) ?: continue
                if (update.versionCode > (newest?.versionCode ?: installedCode)) newest = update
            }
            page++
        } while (releases.length() == 30)
        preferences.edit().putLong("last-checked", System.currentTimeMillis()).apply()
        newest
    }

    private suspend fun readUpdate(release: JSONObject): AtelierUpdate? {
        val tag = release.getString("tag_name")
        if (!TAG.matches(tag)) return null
        val assets = release.getJSONArray("assets")
        if (asset(assets, "update.json") == null) return null
        val base = "https://github.com/$REPOSITORY/releases/download/$tag"
        val metadata = JSONObject(readText("$base/update.json", 16_384))
        val name = metadata.getString("versionName")
        val code = metadata.getLong("versionCode")
        val apk = metadata.getString("apk")
        val size = metadata.getLong("size")
        val sha256 = metadata.getString("sha256")
        val apkAsset = asset(assets, apk) ?: throw InvalidAtelierUpdate()
        if (name != tag.removePrefix("v") || code <= 0 || apk != "ai-atelier-$tag.apk" ||
            size !in 1..MAX_APK_BYTES || apkAsset.getLong("size") != size || !SHA256.matches(sha256)
        ) throw InvalidAtelierUpdate()
        return AtelierUpdate(code, name, size, sha256, release.optString("body").take(12_000), "$base/$apk")
    }

    suspend fun download(update: AtelierUpdate, onProgress: (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            directory.mkdirs()
            val staging = File(context.cacheDir, "update-staging")
            staging.mkdirs()
            val pending = File.createTempFile("atelier-", ".apk", staging)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val count = withResponse(update.apkUrl) { input ->
                    pending.outputStream().buffered().use { output ->
                        copy(input, update.size) { bytes, length, received ->
                            output.write(bytes, 0, length)
                            digest.update(bytes, 0, length)
                            onProgress((received * 100 / update.size).toInt())
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                if (count != update.size || !hash.equals(update.sha256, ignoreCase = true)) {
                    throw InvalidAtelierUpdate()
                }
                verifyPackage(pending, update)
                currentCoroutineContext().ensureActive()
                val apk = File(directory, "atelier-${update.versionCode}.apk")
                java.nio.file.Files.move(pending.toPath(), apk.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                directory.listFiles()?.filter { it != apk && it.extension == "apk" }?.forEach { it.delete() }
                apk
            } finally {
                pending.delete()
            }
        }

    @Suppress("DEPRECATION")
    private fun verifyPackage(file: File, update: AtelierUpdate) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val manager = context.packageManager
        val candidate = manager.getPackageArchiveInfo(file.absolutePath, flags) ?: throw InvalidAtelierUpdate()
        val installed = manager.getPackageInfo(context.packageName, flags)
        val expectedSigners = signers(installed)
        if (candidate.packageName != installed.packageName || candidate.versionName != update.versionName ||
            PackageInfoCompat.getLongVersionCode(candidate) != update.versionCode ||
            update.versionCode <= PackageInfoCompat.getLongVersionCode(installed) ||
            expectedSigners.isEmpty() || signers(candidate) != expectedSigners
        ) throw InvalidAtelierUpdate()
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo) =
        (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures)
            .orEmpty().toSet()

    private suspend fun readText(url: String, limit: Long): String = withResponse(url) { input ->
        val output = java.io.ByteArrayOutputStream()
        copy(input, limit) { bytes, length, _ -> output.write(bytes, 0, length) }
        output.toString(Charsets.UTF_8.name())
    }

    private suspend fun copy(
        input: InputStream,
        limit: Long,
        write: (ByteArray, Int, Long) -> Unit,
    ): Long {
        val buffer = ByteArray(64 * 1024)
        var received = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val length = input.read(buffer)
            if (length < 0) return received
            received += length
            if (received > limit) throw InvalidAtelierUpdate()
            write(buffer, length, received)
        }
    }

    private suspend fun <T> withResponse(address: String, read: suspend (InputStream) -> T): T {
        var url = URL(address)
        repeat(6) {
            currentCoroutineContext().ensureActive()
            if (url.protocol != "https" || url.host !in DOWNLOAD_HOSTS) throw InvalidAtelierUpdate()
            val connection = url.openConnection() as HttpsURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "AI-Atelier-Android")
            try {
                when (connection.responseCode) {
                    200 -> return connection.inputStream.use { read(it) }
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: throw IOException()
                        url = URL(url, location)
                    }
                    else -> throw IOException("Update server returned ${connection.responseCode}")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many update redirects")
    }

    private fun asset(assets: JSONArray, name: String): JSONObject? =
        (0 until assets.length()).asSequence().map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name") == name && it.getString("state") == "uploaded" }

    private companion object {
        const val REPOSITORY = "khoalpa/ai.atelier.android"
        const val MAX_APK_BYTES = 512L * 1024 * 1024
        val DOWNLOAD_HOSTS = setOf("api.github.com", "github.com", "release-assets.githubusercontent.com",
            "objects.githubusercontent.com")
        val TAG = Regex("v[0-9][A-Za-z0-9.-]{0,63}")
        val SHA256 = Regex("[0-9A-Fa-f]{64}")
    }
}
