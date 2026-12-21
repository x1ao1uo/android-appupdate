package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateLogicTest {

    private val manifest = UpdateManifest(versionCode = 2, apkUrl = "https://example.com/app.apk")

    @Test
    fun shouldSkipCheckWhileUpdateInFlight() {
        assertTrue(AppUpdate.shouldSkipCheck(UpdateState.Downloading(0, 0), downloadActive = false))
        assertTrue(AppUpdate.shouldSkipCheck(UpdateState.Verifying, downloadActive = false))
        assertTrue(AppUpdate.shouldSkipCheck(UpdateState.Installing, downloadActive = false))
        assertTrue(AppUpdate.shouldSkipCheck(UpdateState.Checking, downloadActive = true))
    }

    @Test
    fun shouldNotSkipCheckAtRest() {
        assertFalse(AppUpdate.shouldSkipCheck(UpdateState.Idle, downloadActive = false))
        assertFalse(AppUpdate.shouldSkipCheck(UpdateState.Available(manifest), downloadActive = false))
        assertFalse(AppUpdate.shouldSkipCheck(UpdateState.Failed(InstallStatus.NETWORK_ERROR), downloadActive = false))
        assertFalse(AppUpdate.shouldSkipCheck(UpdateState.Installed(2), downloadActive = false))
    }

    @Test
    fun shouldCleanupApkOnTerminalOutcomes() {
        listOf(
            InstallStatus.SUCCESS,
            InstallStatus.DOWNLOAD_ERROR,
            InstallStatus.CHECKSUM_MISMATCH,
            InstallStatus.SIGNATURE_MISMATCH,
            InstallStatus.PACKAGE_MISMATCH,
            InstallStatus.DOWNGRADE,
            InstallStatus.INVALID,
        ).forEach { assertTrue("expected cleanup for $it", AppUpdate.shouldCleanupApk(it)) }
    }

    @Test
    fun shouldKeepApkForRetryableOutcomes() {
        listOf(
            InstallStatus.ABORTED,
            InstallStatus.BLOCKED,
            InstallStatus.PENDING_USER_ACTION,
            InstallStatus.PERMISSION_REQUIRED,
        ).forEach { assertFalse("expected keep for $it", AppUpdate.shouldCleanupApk(it)) }
    }
}
