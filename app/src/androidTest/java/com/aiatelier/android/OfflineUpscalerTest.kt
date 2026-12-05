package com.aiatelier.android

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OfflineUpscalerTest {
    @Test fun bundledModelUpscalesAcrossTileBoundariesWithoutNetworkPermission() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val declaredPermissions = context.packageManager.getPackageInfo(
            context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS,
        ).requestedPermissions.orEmpty()
        assertFalse(android.Manifest.permission.INTERNET in declaredPermissions)
        val input = Bitmap.createBitmap(209, 24, Bitmap.Config.ARGB_8888)
        try {
            input.eraseColor(Color.rgb(60, 100, 140))
            input.setPixel(0, 0, Color.TRANSPARENT)
            val steps = mutableListOf<Pair<Int, Int>>()
            val result = OfflineUpscaler(context).upscale(input) { done, total -> steps += done to total }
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
