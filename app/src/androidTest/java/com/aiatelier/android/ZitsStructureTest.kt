package com.aiatelier.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.FloatBuffer
import kotlin.math.abs

class ZitsStructureTest {
    @Test
    fun exportedStructureMatchesPyTorchOnAndroid() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("zitsStructure") == "true")
        val automation = instrumentation.uiAutomation
        fun fixture(name: String): InputStream = ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("cat /data/local/tmp/$name"),
        )
        val model = File.createTempFile("zits-structure-", ".onnx", instrumentation.targetContext.cacheDir)
        try {
            fixture("atelier-zits-structure.onnx").use { source ->
                model.outputStream().use { source.copyTo(it) }
            }
            assertTrue("Missing graph fixture", model.length() > 0)
            fixture("atelier-zits-structure.f32").buffered().use { input ->
                runParity(model, DataInputStream(input))
            }
        } finally {
            model.delete()
        }
    }

    private fun runParity(model: File, reference: DataInputStream) {
        val side = 256
        val area = side * side
        val env = OrtEnvironment.getEnvironment()
        val image = FloatArray(3 * area) { (it % 97 - 48) / 64f }
        val lines = FloatArray(area) { if (it % side % 16 == 0 || it / side % 16 == 0) 1f else 0f }
        val singleChannel = longArrayOf(1, 1, side.toLong(), side.toLong())
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            env.createSession(model.path, options).use { session ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(image),
                    longArrayOf(1, 3, side.toLong(), side.toLong())).use { imageTensor ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(lines), singleChannel).use { lineTensor ->
                        for (trial in 0..1) {
                            val mask = FloatArray(area) { index ->
                                val x = index % side + trial * 24
                                val y = index / side - trial * 32
                                if (x in 72 until 184 && y in 88 until 168) 1f else 0f
                            }
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(mask), singleChannel).use { maskTensor ->
                                val started = SystemClock.elapsedRealtime()
                                session.run(mapOf("image" to imageTensor, "line" to lineTensor, "mask" to maskTensor))
                                    .use { results ->
                                        Log.i("AtelierZits", "Structure trial $trial inference: ${SystemClock.elapsedRealtime() - started} ms")
                                        for (name in listOf("edge_prediction", "line_prediction")) {
                                            val output = results.get(name).get() as OnnxTensor
                                            assertTrue(output.info.shape.contentEquals(singleChannel))
                                            val actual = output.floatBuffer
                                            assertEquals(area, actual.remaining())
                                            for (i in 0 until area) {
                                                val expected = Float.fromBits(Integer.reverseBytes(reference.readInt()))
                                                val value = actual.get()
                                                if (!expected.isFinite() || !value.isFinite() ||
                                                    abs(value - expected) > 1e-4f + 1e-3f * abs(expected)) {
                                                    throw AssertionError("$name trial $trial pixel $i: expected $expected, got $value")
                                                }
                                            }
                                        }
                                    }
                            }
                        }
                    }
                }
            }
        }
        assertEquals("Unexpected extra reference data", -1, reference.read())
    }
}
