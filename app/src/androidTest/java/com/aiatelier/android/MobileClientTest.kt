package com.aiatelier.android

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.net.ssl.SSLException

class MobileClientTest {
    @Test fun pinsAndUsesTheWindowsContractFromAndroid() {
        val invite = InstrumentationRegistry.getArguments().getString("bridgeInvite").orEmpty()
        assumeTrue(invite.isNotEmpty())
        val (peer, code) = Peer.invite(invite)
        val invalid = peer.copy(fingerprint = "0".repeat(64))
        val trustFailure = runCatching { MobileClient(invalid).pair(code) }.exceptionOrNull()
        assertTrue("An unexpected certificate must fail the TLS handshake", trustFailure is SSLException)
        val paired = MobileClient(peer).pair(code)
        val client = MobileClient(paired)
        assertTrue(client.json("/v1/capabilities").getBoolean("modelReady"))

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File.createTempFile("atelier-contract-", ".png", context.cacheDir)
        val output = File.createTempFile("atelier-result-", ".png", context.cacheDir)
        try {
            val image = android.graphics.Bitmap.createBitmap(32, 24, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                input.outputStream().use { assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                image.recycle()
            }
            val job = java.util.UUID.randomUUID().toString().replace("-", "")
            assertEquals(job, client.submit(job, input).getString("id"))
            assertEquals(job, client.submit(job, input).getString("id"))
            var status = ""
            repeat(15) {
                if (status != "completed") {
                    status = client.json("/v1/jobs/$job").getString("status")
                    if (status != "completed") Thread.sleep(400)
                }
            }
            assertEquals("completed", status)
            client.download(job, "result", output)
            assertEquals(8L, output.length())
            client.json("/v1/session", "DELETE")
            val revoked = runCatching { client.json("/v1/capabilities") }.exceptionOrNull()
            assertEquals(401, (revoked as MobileHttpError).status)
        } finally {
            input.delete()
            output.delete()
        }
    }
}
