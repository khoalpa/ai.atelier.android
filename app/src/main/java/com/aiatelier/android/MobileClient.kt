package com.aiatelier.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

internal data class Peer(val origin: String, val fingerprint: String, val token: String = "") {
    val identity: String get() = "$origin#$fingerprint"

    companion object {
        fun invite(text: String): Pair<Peer, String> {
            val uri = URI(text.trim())
            val host = uri.host ?: error("Missing host")
            val octets = host.split('.').map { it.toIntOrNull() ?: -1 }
            require(octets.size == 4 && octets.all { it in 0..255 })
            require(octets[0] == 10 || octets[0] == 127 || octets[0] == 192 && octets[1] == 168 ||
                octets[0] == 172 && octets[1] in 16..31)
            require(uri.scheme == "https" && uri.port in 1..65535 && uri.userInfo == null &&
                uri.rawPath.isEmpty() && uri.rawQuery == null)
            val parts = uri.rawFragment.orEmpty().split('.')
            require(parts.size == 2 && parts[0].matches(Regex("[a-f0-9]{64}")) &&
                parts[1].matches(Regex("[A-Za-z0-9_-]{32}")))
            return Peer("https://$host:${uri.port}", parts[0]) to parts[1]
        }
    }
}

internal class MobileHttpError(val status: Int, val code: String) : IOException(code)

internal class MobileClient(private val peer: Peer) {
    private val socketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(pinTrust(peer.fingerprint)), null)
    }.socketFactory

    fun pair(code: String): Peer {
        val response = json("/v1/pair", "POST", JSONObject().put("code", code))
        val token = response.getString("token")
        require(token.matches(Regex("[A-Za-z0-9_-]{43}")))
        return peer.copy(token = token)
    }

    fun json(path: String, method: String = "GET", value: JSONObject? = null): JSONObject =
        request(path, method) { connection ->
            if (value != null) {
                val payload = value.toString().encodeToByteArray()
                connection.writeBody("application/json", payload.size.toLong()) { it.write(payload) }
            }
            connection.readJson()
        }

    fun submit(id: String, image: File): JSONObject = request("/v1/jobs/$id", "PUT") { connection ->
        connection.writeBody("image/png", image.length()) { out -> image.inputStream().use { it.copyTo(out) } }
        connection.readJson()
    }

    fun download(id: String, variant: String, file: File) = request("/v1/jobs/$id/$variant", "GET") { connection ->
        connection.checkStatus()
        if (connection.contentType != "image/png") throw IOException("Unexpected result format")
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            connection.inputStream.use { input ->
                val buffer = ByteArray(32768)
                var bytes = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    bytes += count
                    if (bytes > 80L * 1024 * 1024) throw IOException("Result too large")
                    stream.write(buffer, 0, count)
                }
                if (bytes == 0L) throw IOException("Empty result")
            }
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
    }

    private inline fun <T> request(path: String, method: String, block: (HttpsURLConnection) -> T): T {
        val connection = URI(peer.origin + path).toURL().openConnection(java.net.Proxy.NO_PROXY) as HttpsURLConnection
        try {
            connection.sslSocketFactory = socketFactory
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            connection.connectTimeout = 5_000
            connection.readTimeout = 25_000
            if (peer.token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer ${peer.token}")
            return block(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun HttpsURLConnection.writeBody(mime: String, length: Long, write: (java.io.OutputStream) -> Unit) {
        requestProperty(mime, length)
        outputStream.use(write)
    }

    private fun HttpsURLConnection.requestProperty(mime: String, length: Long) {
        setRequestProperty("Content-Type", mime)
        doOutput = true
        setFixedLengthStreamingMode(length)
    }

    private fun HttpsURLConnection.readJson(): JSONObject {
        checkStatus()
        return inputStream.use { JSONObject(it.bufferedReader().readText()) }
    }

    private fun HttpsURLConnection.checkStatus() {
        val status = responseCode
        if (status !in 200..299) {
            val code = errorStream?.use { stream ->
                runCatching { JSONObject(stream.bufferedReader().readText()).optString("error") }.getOrNull()
            }
            throw MobileHttpError(status, code.orEmpty())
        }
    }

    private fun pinTrust(fingerprint: String) = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            throw java.security.cert.CertificateException("Client certificates are unsupported")

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val cert = chain.firstOrNull() ?: throw java.security.cert.CertificateException("No certificate")
            cert.checkValidity()
            val actual = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            val expected = fingerprint.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            if (!MessageDigest.isEqual(actual, expected)) {
                throw java.security.cert.CertificateException("Windows certificate changed")
            }
        }
    }
}

internal class PeerVault(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "windows.session"))

    fun load(): Peer? {
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val json = JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
        return Peer(json.getString("origin"), json.getString("pin"), json.getString("token"))
    }

    fun save(peer: Peer) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val json = JSONObject().put("origin", peer.origin).put("pin", peer.fingerprint).put("token", peer.token)
        check(cipher.iv.size == 12)
        val encrypted = cipher.iv + cipher.doFinal(json.toString().encodeToByteArray())
        val out = file.startWrite()
        try {
            out.write(encrypted)
            file.finishWrite(out)
        } catch (error: Exception) {
            file.failWrite(out)
            throw error
        }
    }

    fun clear() = file.delete()

    private fun key(): SecretKey = synchronized(PeerVault::class.java) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "atelier.mobile.session.v1"
        (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }
}
