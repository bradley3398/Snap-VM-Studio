package com.ruralerides.snapvm

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.service.AssetDownloadForegroundService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssetDownloadForegroundServiceTest {

    @Test
    fun `AssetDownloadForegroundService promotes to foreground immediately on onCreate and onStartCommand`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = Robolectric.buildService(AssetDownloadForegroundService::class.java)

        val service = controller.create().get()
        val shadowService = shadowOf(service)

        // Check foreground notification on create
        assertNotNull(shadowService.lastForegroundNotification)

        // Start intent
        val startIntent = Intent(context, AssetDownloadForegroundService::class.java).apply {
            action = AssetDownloadForegroundService.ACTION_START_OR_UPDATE
            putExtra(AssetDownloadForegroundService.EXTRA_TITLE, "Test Download")
            putExtra(AssetDownloadForegroundService.EXTRA_STATUS, "Downloading 50%")
        }
        service.onStartCommand(startIntent, 0, 1)
        assertNotNull(shadowOf(service).lastForegroundNotification)

        // Stop intent
        val stopIntent = Intent(context, AssetDownloadForegroundService::class.java).apply {
            action = AssetDownloadForegroundService.ACTION_STOP
        }
        service.onStartCommand(stopIntent, 0, 2)

        controller.destroy()
    }
}
