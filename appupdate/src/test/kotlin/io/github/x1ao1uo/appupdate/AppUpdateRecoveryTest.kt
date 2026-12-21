package io.github.x1ao1uo.appupdate

import android.app.ActivityManager
import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Environment
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AppUpdateRecoveryTest {

    private val manifestUrl = "https://example.com/latest.json"
    private val manifest = UpdateManifest(
        versionCode = 2,
        versionName = "0.2.0",
        apkUrl = "https://example.com/app.apk",
    )

    private lateinit var context: Context
    private lateinit var dispatcher: TestDispatcher
    private lateinit var downloader: FakeDownloader
    private lateinit var installer: FakeInstaller

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        Dispatchers.setMain(dispatcher)
        context = RuntimeEnvironment.getApplication()
        AppUpdate.resetForTest()
        UpdateJournal(context).clear()
        downloader = FakeDownloader()
        installer = FakeInstaller()
        AppUpdate.ioDispatcher = dispatcher
        AppUpdate.downloadGateway = { downloader }
        AppUpdate.installGateway = { _, _, _ -> installer }
    }

    @After
    fun tearDown() {
        AppUpdate.resetForTest()
        AppUpdate.ioDispatcher = Dispatchers.IO
        AppUpdate.downloadGateway = { UpdateDownloader(it) }
        AppUpdate.installGateway = { c, cfg, j -> UpdateInstaller(c, cfg, j) }
        Dispatchers.resetMain()
    }

    @Test
    fun installedMarkConsumedOnce() = runTest(dispatcher) {
        setInstalledVersionCode(2)
        UpdateJournal(context).markInstalled(2)

        AppUpdate.configure(context, AppUpdateConfig(manifestUrl = manifestUrl))
        advanceUntilIdle()
        assertEquals(UpdateState.Installed(2), AppUpdate.state.value)

        // mark 已被消费：第二次 configure 不会重复弹 Installed
        AppUpdate.configure(context, AppUpdateConfig(manifestUrl = manifestUrl))
        advanceUntilIdle()
        assertEquals(UpdateState.Idle, AppUpdate.state.value)
    }

    @Test
    fun installedMarkNotRewrittenWhenAlreadyInstalled() = runTest(dispatcher) {
        setInstalledVersionCode(2)
        UpdateJournal(context).markInstalled(2)
        AppUpdate.configure(context, AppUpdateConfig(manifestUrl = manifestUrl))
        advanceUntilIdle()
        assertEquals(UpdateState.Installed(2), AppUpdate.state.value)

        val receipt = Intent(InstallResultReceiver.ACTION_INSTALL_RESULT)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)
        AppUpdate.onInstallResult(context, receipt)
        advanceUntilIdle()

        assertEquals(0L, UpdateJournal(context).installedVersionCode)
        assertEquals(UpdateState.Installed(2), AppUpdate.state.value)
    }

    @Test
    fun resumeDownloadRespectsAutoInstallFalse() = runTest(dispatcher) {
        downloader.statusValue = DownloadManager.STATUS_SUCCESSFUL
        downloader.file = tempApk()
        UpdateJournal(context).beginDownload(77L, ManifestJson.encode(manifest))

        AppUpdate.configure(context, AppUpdateConfig(manifestUrl = manifestUrl, autoInstall = false))
        advanceUntilIdle()

        assertEquals(UpdateState.Available(manifest, forced = false), AppUpdate.state.value)
        assertEquals(0, installer.calls)

        // pendingInstall 已从记账本重建：install() 可用
        AppUpdate.install(context)
        advanceUntilIdle()
        assertEquals(1, installer.calls)
        assertEquals(UpdateState.Installing, AppUpdate.state.value)
    }

    @Test
    fun resumeDownloadAutoInstallsWhenConfigured() = runTest(dispatcher) {
        downloader.statusValue = DownloadManager.STATUS_SUCCESSFUL
        downloader.file = tempApk()
        UpdateJournal(context).beginDownload(77L, ManifestJson.encode(manifest))

        AppUpdate.configure(context, AppUpdateConfig(manifestUrl = manifestUrl))
        advanceUntilIdle()

        assertEquals(1, installer.calls)
        assertEquals(UpdateState.Installing, AppUpdate.state.value)
    }

    @Test
    fun resumedInProgressDownloadFinishes() = runTest(dispatcher) {
        downloader.statusValue = DownloadManager.STATUS_RUNNING
        downloader.progressFlow = flowOf(UpdateDownloader.Progress(3, 3, DownloadManager.STATUS_SUCCESSFUL))
        downloader.file = tempApk()
        UpdateJournal(context).beginDownload(77L, ManifestJson.encode(manifest))

        AppUpdate.configure(context, AppUpdateConfig(manifestUrl = manifestUrl, autoInstall = false))
        advanceUntilIdle()

        assertEquals(UpdateState.Available(manifest, forced = false), AppUpdate.state.value)
        assertEquals(0, downloader.enqueueCount)
    }

    @Test
    fun pendingUserActionKeptWhenBackground() = runTest(dispatcher) {
        setProcessImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_BACKGROUND)
        UpdateJournal(context).beginInstall(2L, 7)

        AppUpdate.onInstallResult(context, pendingUserActionReceipt(7))
        advanceUntilIdle()

        assertEquals(UpdateState.Installing, AppUpdate.state.value)
        assertNotNull(AppUpdate.consumePendingUserAction())
        assertNull(Shadows.shadowOf(context as Application).nextStartedActivity)
    }

    @Test
    fun pendingUserActionKeptWhenForegroundServiceOnly() = runTest(dispatcher) {
        setProcessImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE)
        UpdateJournal(context).beginInstall(2L, 7)

        AppUpdate.onInstallResult(context, pendingUserActionReceipt(7))
        advanceUntilIdle()

        assertEquals(UpdateState.Installing, AppUpdate.state.value)
        assertNotNull(AppUpdate.consumePendingUserAction())
        assertNull(Shadows.shadowOf(context as Application).nextStartedActivity)
    }

    @Test
    fun pendingUserActionLaunchedWhenForeground() = runTest(dispatcher) {
        setProcessImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
        UpdateJournal(context).beginInstall(2L, 7)

        AppUpdate.onInstallResult(context, pendingUserActionReceipt(7))
        advanceUntilIdle()

        assertEquals(UpdateState.Installing, AppUpdate.state.value)
        assertNull(AppUpdate.consumePendingUserAction())
        assertNotNull(Shadows.shadowOf(context as Application).nextStartedActivity)
    }

    @Test
    fun orphanApkCleaned() = runTest(dispatcher) {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!
        dir.mkdirs()
        val orphan = File(dir, "update-999.apk").apply { writeBytes(byteArrayOf(1)) }
        val unrelated = File(dir, "something-else.apk").apply { writeBytes(byteArrayOf(1)) }

        AppUpdate.configure(context, AppUpdateConfig(manifestUrl = manifestUrl))
        advanceUntilIdle()

        assertFalse(orphan.exists())
        assertTrue(unrelated.exists())
    }

    private fun pendingUserActionReceipt(sessionId: Int): Intent =
        Intent(InstallResultReceiver.ACTION_INSTALL_RESULT)
            .putExtra(InstallResultReceiver.EXTRA_SESSION_ID, sessionId)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(Intent.EXTRA_INTENT, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/confirm")))

    private fun setInstalledVersionCode(code: Long) {
        val pm = context.packageManager
        val shadow = Shadows.shadowOf(pm)
        val info = shadow.getInternalMutablePackageInfo(context.packageName)
        if (info != null) {
            info.longVersionCode = code
        }
    }

    private fun setProcessImportance(importance: Int) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.RunningAppProcessInfo(context.packageName, Process.myPid(), arrayOf<String>()).apply {
            this.importance = importance
        }
        Shadows.shadowOf(am).setProcesses(listOf(info))
    }

    private fun tempApk(): File =
        File.createTempFile("update-test-", ".apk").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            deleteOnExit()
        }

    private class FakeDownloader : DownloadGateway {
        var enqueueCount = 0
        val enqueuedIds = mutableListOf<Long>()
        val removed = mutableListOf<Long>()
        var progressFlow: Flow<UpdateDownloader.Progress> = flowOf()
        var file: File? = null
        var statusValue = -1
        var failureReasonValue = 0
        var lastConfig: AppUpdateConfig? = null

        override fun enqueue(manifest: UpdateManifest, config: AppUpdateConfig): Long {
            enqueueCount++
            lastConfig = config
            val id = 1000L + enqueuedIds.size
            enqueuedIds += id
            return id
        }

        override fun progress(id: Long): Flow<UpdateDownloader.Progress> = progressFlow
        override fun completedFile(id: Long): File? = file
        override fun failureReason(id: Long): Int = failureReasonValue
        override fun remove(id: Long) {
            removed += id
        }

        override fun status(id: Long): Int = statusValue
    }

    private class FakeInstaller : InstallGateway {
        var calls = 0
        var result: InstallStatus? = null
        override fun install(apk: File, manifest: UpdateManifest): InstallStatus? {
            calls++
            return result
        }
    }
}
