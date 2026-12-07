package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class OfflineUpscalerTest {
    @Test fun importedModelUpscalesAcrossTileBoundaries() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertFalse(context.assets.list("").orEmpty().any { it.endsWith(".onnx") })
        val fixture = File.createTempFile("espcn-test-", ".onnx", context.cacheDir)
        val models = ModelStore(context)
        val model = try {
            val descriptor = instrumentation.uiAutomation.executeShellCommand(
                "cat /data/local/tmp/atelier-espcn-test.onnx")
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { source ->
                fixture.outputStream().use { source.copyTo(it) }
            }
            models.import(Uri.fromFile(fixture)) {}
            fixture.writeText("invalid replacement")
            try {
                models.import(Uri.fromFile(fixture)) {}
                fail("Unexpectedly accepted invalid model")
            } catch (_: InvalidModel) {
                assertNotNull(models.installedFile())
            }
            checkNotNull(ModelStore(context).installedFile())
        } finally {
            fixture.delete()
        }
        val input = Bitmap.createBitmap(209, 24, Bitmap.Config.ARGB_8888)
        try {
            input.eraseColor(Color.rgb(60, 100, 140))
            input.setPixel(0, 0, Color.TRANSPARENT)
            val steps = mutableListOf<Pair<Int, Int>>()
            val output = ByteArrayOutputStream()
            OfflineUpscaler(model).write(input.width, input.height, output, input::copyTile) { done, total ->
                steps += done to total
            }
            val png = output.toByteArray()
            val result = checkNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
            try {
                assertEquals(627, result.width)
                assertEquals(72, result.height)
                assertEquals(0, Color.alpha(result.getPixel(0, 0)))
                assertEquals(Color.rgb(60, 100, 140), input.getPixel(2, 2))
                assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), steps)
            } finally {
                result.recycle()
            }
        } finally {
            input.recycle()
        }
    }
}

