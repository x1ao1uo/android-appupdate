package io.github.x1ao1uo.appupdate

import android.app.DownloadManager
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AppUpdateTest {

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
    fun notConfiguredFailsCheck() = runTest(dispatcher) {
        assertNull(AppUpdate.check(context))
        assertEquals(UpdateState.Failed(InstallStatus.NOT_CONFIGURED), AppUpdate.state.value)
    }

    @Test
    fun checkNewVersionGoesAvailable() = runTest(dispatcher) {
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))
        AppUpdate.setSource { manifest }

        val result = AppUpdate.check(context)

        assertEquals(manifest, result)
        assertEquals(UpdateState.Available(manifest, forced = false), AppUpdate.state.value)
    }

    @Test
    fun checkNoUpdateGoesIdle() = runTest(dispatcher) {
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))
        AppUpdate.setSource { UpdateManifest(versionCode = 0, apkUrl = "https://example.com/app.apk") }

        assertNull(AppUpdate.check(context))
        assertEquals(UpdateState.Idle, AppUpdate.state.value)
    }

    @Test
    fun checkFailureGoesFailedNetworkError() = runTest(dispatcher) {
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))
        AppUpdate.setSource { null }

        assertNull(AppUpdate.check(context))
        assertEquals(UpdateState.Failed(InstallStatus.NETWORK_ERROR), AppUpdate.state.value)
    }

    @Test
    fun concurrentCheckFetchesOnce() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))
        AppUpdate.setSource(UpdateSource {
            calls++
            gate.await()
            manifest
        })

        val first = async { AppUpdate.check(context) }
        val second = async { AppUpdate.check(context) }
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, calls)
        assertEquals(manifest, first.await())
        assertEquals(manifest, second.await())
    }

    @Test
    fun downloadBeforeCheckIsIgnored() = runTest(dispatcher) {
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))

        AppUpdate.download(context)
        advanceUntilIdle()

        assertEquals(0, downloader.enqueueCount)
        assertEquals(UpdateState.Idle, AppUpdate.state.value)
    }

    @Test
    fun autoInstallFalseReturnsAvailableAfterDownload() = runTest(dispatcher) {
        downloader.progressFlow = flowOf(UpdateDownloader.Progress(3, 3, DownloadManager.STATUS_SUCCESSFUL))
        downloader.file = tempApk()
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl, autoInstall = false))
        AppUpdate.setSource { manifest }
        AppUpdate.check(context)

        AppUpdate.download(context)
        advanceUntilIdle()

        assertTrue(AppUpdate.state.value is UpdateState.Available)

        AppUpdate.install(context)
        advanceUntilIdle()

        assertEquals(UpdateState.Installing, AppUpdate.state.value)
        assertEquals(1, installer.calls)
    }

    @Test
    fun installTwiceCreatesOneSession() = runTest(dispatcher) {
        downloader.progressFlow = flowOf(UpdateDownloader.Progress(3, 3, DownloadManager.STATUS_SUCCESSFUL))
        downloader.file = tempApk()
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl, autoInstall = false))
        AppUpdate.setSource { manifest }
        AppUpdate.check(context)
        AppUpdate.download(context)
        advanceUntilIdle()

        AppUpdate.install(context)
        AppUpdate.install(context)
        advanceUntilIdle()

        assertEquals(1, installer.calls)

        // 已进入 Installing 后再点一次也不开新会话
        AppUpdate.install(context)
        advanceUntilIdle()
        assertEquals(1, installer.calls)
    }

    @Test
    fun setSourceIsUsedForCheck() = runTest(dispatcher) {
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))
        AppUpdate.setSource { manifest }
        assertEquals(manifest, AppUpdate.check(context))
    }

    @Test
    fun cancelStopsDownload() = runTest(dispatcher) {
        downloader.progressFlow = flow {
            emit(UpdateDownloader.Progress(0, 0, DownloadManager.STATUS_RUNNING))
            awaitCancellation()
        }
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))
        AppUpdate.setSource { manifest }
        AppUpdate.check(context)
        AppUpdate.download(context)
        advanceUntilIdle()

        AppUpdate.cancel()
        advanceUntilIdle()

        assertEquals(UpdateState.Idle, AppUpdate.state.value)
        assertEquals(listOf(downloader.enqueuedIds.single()), downloader.removed)
        assertEquals(-1L, UpdateJournal(context).downloadId)
    }

    @Test
    fun cancelIsNoOpWhileInstalling() = runTest(dispatcher) {
        downloader.progressFlow = flowOf(UpdateDownloader.Progress(3, 3, DownloadManager.STATUS_SUCCESSFUL))
        downloader.file = tempApk()
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))
        AppUpdate.setSource { manifest }
        AppUpdate.check(context)
        AppUpdate.download(context)
        advanceUntilIdle()
        assertEquals(UpdateState.Installing, AppUpdate.state.value)

        AppUpdate.cancel()
        advanceUntilIdle()

        assertEquals(UpdateState.Installing, AppUpdate.state.value)
    }

    @Test
    fun downloadPassesConfigToDownloader() = runTest(dispatcher) {
        downloader.progressFlow = flowOf(UpdateDownloader.Progress(3, 3, DownloadManager.STATUS_SUCCESSFUL))
        downloader.file = tempApk()
        val cfg = AppUpdateConfig(
            manifestUrl = manifestUrl,
            autoInstall = false,
            allowedOverMetered = false,
            allowedOverRoaming = false,
        )
        AppUpdate.configure(cfg)
        AppUpdate.setSource { manifest }
        AppUpdate.check(context)
        AppUpdate.download(context)
        advanceUntilIdle()

        assertEquals(cfg, downloader.lastConfig)
    }

    @Test
    fun resetCancelsDownload() = runTest(dispatcher) {
        downloader.progressFlow = flow {
            emit(UpdateDownloader.Progress(0, 0, DownloadManager.STATUS_RUNNING))
            awaitCancellation()
        }
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))
        AppUpdate.setSource { manifest }
        AppUpdate.check(context)

        AppUpdate.download(context)
        advanceUntilIdle()
        assertTrue(AppUpdate.state.value is UpdateState.Downloading)

        AppUpdate.reset()
        advanceUntilIdle()

        assertEquals(UpdateState.Idle, AppUpdate.state.value)
        assertEquals(listOf(downloader.enqueuedIds.single()), downloader.removed)
    }

    @Test
    fun downloadFailureGoesFailedDownloadError() = runTest(dispatcher) {
        downloader.progressFlow = flowOf(UpdateDownloader.Progress(0, 0, DownloadManager.STATUS_FAILED))
        downloader.failureReasonValue = DownloadManager.ERROR_DEVICE_NOT_FOUND
        AppUpdate.configure(AppUpdateConfig(manifestUrl = manifestUrl))
        AppUpdate.setSource { manifest }
        AppUpdate.check(context)

        AppUpdate.download(context)
        advanceUntilIdle()

        val state = AppUpdate.state.value
        assertTrue(state is UpdateState.Failed)
        assertEquals(InstallStatus.DOWNLOAD_ERROR, (state as UpdateState.Failed).status)
        assertEquals(listOf(downloader.enqueuedIds.single()), downloader.removed)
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

        override fun status(id: Long): Int = -1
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
