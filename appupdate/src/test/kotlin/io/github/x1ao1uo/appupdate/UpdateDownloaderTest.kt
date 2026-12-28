package io.github.x1ao1uo.appupdate

import android.app.DownloadManager
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class UpdateDownloaderTest {

    @Test
    fun isFinishedPausedIsNotTerminal() {
        assertFalse(UpdateDownloader.isFinished(DownloadManager.STATUS_PENDING))
        assertFalse(UpdateDownloader.isFinished(DownloadManager.STATUS_RUNNING))
        assertFalse(UpdateDownloader.isFinished(DownloadManager.STATUS_PAUSED))
        assertTrue(UpdateDownloader.isFinished(DownloadManager.STATUS_SUCCESSFUL))
        assertTrue(UpdateDownloader.isFinished(DownloadManager.STATUS_FAILED))
    }

    @Test
    fun enqueueAndRemove() {
        val context = RuntimeEnvironment.getApplication()
        val downloader = UpdateDownloader(context)
        val manifest = UpdateManifest(versionCode = 2, apkUrl = "https://example.com/app.apk")

        val id = downloader.enqueue(manifest, AppUpdateConfig(manifestUrl = "https://example.com/latest.json"))

        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val shadow = Shadows.shadowOf(dm)
        assertEquals(1, shadow.requestCount)
        assertNotEquals(-1, downloader.status(id))

        downloader.remove(id)
        assertEquals(0, shadow.requestCount)
    }

    @Test
    fun retryingSameVersionUsesDifferentDestinationFiles() {
        val context = RuntimeEnvironment.getApplication()
        val downloader = UpdateDownloader(context)
        val manifest = UpdateManifest(versionCode = 2, apkUrl = "https://example.com/app.apk")
        val config = AppUpdateConfig(manifestUrl = "https://example.com/latest.json")
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val shadow = Shadows.shadowOf(dm)

        val firstId = downloader.enqueue(manifest, config)
        val secondId = downloader.enqueue(manifest, config)

        val firstDestination = Shadows.shadowOf(shadow.getRequest(firstId)).destination
        val secondDestination = Shadows.shadowOf(shadow.getRequest(secondId)).destination
        assertNotEquals(firstDestination, secondDestination)
    }
}

