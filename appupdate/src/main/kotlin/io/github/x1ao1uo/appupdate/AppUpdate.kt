package io.github.x1ao1uo.appupdate

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 库的唯一入口。宿主只需：`configure(...)` → 订阅 [state] → `check(context)`。
 * 之后下载、校验、安装、结果回传都由库推进。
 *
 * 约定：
 * - 只支持单进程，请在主进程调用。
 * - 除 [check] 外，公开方法在主线程调用；[state] 可在任意线程收集。
 * - [source] 与 [configure] 的调用顺序无关。
 */
public object AppUpdate {

    @Volatile private var config: AppUpdateConfig? = null
    @Volatile private var customSource: UpdateSource? = null
    @Volatile private var appContext: Context? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)

    /** 唯一状态出口。Compose、View、Service 都能用。 */
    public val state: StateFlow<UpdateState> = _state.asStateFlow()

    // lazy：首次真正启动协程时才碰 Dispatchers.Main，纯 JVM 单测可以只测判定函数
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    /** 阻塞 IO 的调度器；测试里替换成测试调度器。 */
    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    /** 下载器工厂；测试里注入 fake。 */
    internal var downloadGateway: (Context) -> DownloadGateway = { UpdateDownloader(it) }

    /** 安装器工厂；测试里注入 fake。 */
    internal var installGateway: (Context, AppUpdateConfig, UpdateJournal) -> InstallGateway =
        { c, cfg, j -> UpdateInstaller(c, cfg, j) }

    @Volatile private var downloadJob: Job? = null
    @Volatile private var activeDownloadId: Long = NO_DOWNLOAD
    @Volatile private var pendingInstall: PendingInstall? = null
    @Volatile private var pendingUserAction: Intent? = null
    @Volatile private var journalRef: UpdateJournal? = null

    private val installInFlight = AtomicBoolean(false)

    private val checkLock = Any()

    @Volatile private var inFlightCheck: CompletableDeferred<UpdateManifest?>? = null

    private data class PendingInstall(
        val apk: File,
        val manifest: UpdateManifest,
        val downloadId: Long,
    )

    private const val NO_DOWNLOAD = -1L

    /** 初始化。重复调用会重置状态；不会清掉 [source] 设置的自定义来源。 */
    public fun configure(config: AppUpdateConfig) {
        this.config = config
        reset()
    }

    /**
     * 初始化并立刻做进程恢复：消费已装待确认标记、续接在途下载、对账在途安装、清理孤儿 APK。
     * 上一次装到一半就被系统杀掉（换包必然杀）时，只有这里能认出「其实已经装上了」。
     * 用单参 [configure] 时，恢复会在首次 [check] 时进行。
     */
    public fun configure(context: Context, config: AppUpdateConfig) {
        configure(config)
        val app = rememberContext(context)
        scope.launch { recover(app) }
    }

    /** 换掉默认的 HTTP 清单来源（自建 CDN、灰度、测试夹具都从这里接）。与 [configure] 调用顺序无关。 */
    public fun setSource(source: UpdateSource) {
        customSource = source
    }

    /** 旧名字，等价于 [setSource]。 */
    @Deprecated("Use setSource()", ReplaceWith("setSource(source)"))
    public fun source(source: UpdateSource): Unit = setSource(source)

    /**
     * 拉清单并比较版本。
     *
     * - 有新版本时返回清单并置为 [UpdateState.Available]；已是最新返回 null 并置为 [UpdateState.Idle]。
     * - 拉清单失败（断网、超时、非 200、响应过大、清单不合法）置为 [UpdateState.Failed] 并返回 null。
     * - 并发调用会合并成一次请求；下载/安装进行中或状态为 [UpdateState.Installed] 时直接返回 null，不发起检查。
     * - 上一次安装已完成时先对账，认出已装并置为 [UpdateState.Installed] 后返回 null。
     */
    public suspend fun check(context: Context): UpdateManifest? {
        val app = rememberContext(context)
        val cfg = config
        if (cfg == null) {
            _state.value = UpdateState.Failed(InstallStatus.NOT_CONFIGURED)
            return null
        }
        inFlightCheck?.let { return it.await() }
        val deferred = CompletableDeferred<UpdateManifest?>()
        val owner = synchronized(checkLock) {
            val existing = inFlightCheck
            if (existing != null) {
                existing
            } else {
                inFlightCheck = deferred
                deferred
            }
        }
        if (owner !== deferred) return owner.await()
        try {
            val result = doCheck(app, cfg)
            deferred.complete(result)
            return result
        } catch (t: Throwable) {
            deferred.complete(null)
            throw t
        } finally {
            synchronized(checkLock) {
                if (inFlightCheck === deferred) inFlightCheck = null
            }
        }
    }

    private suspend fun doCheck(app: Context, cfg: AppUpdateConfig): UpdateManifest? {
        // 先走一遍进程恢复：已装待确认 / 续接在途下载 / 在途安装对账
        if (recover(app)) return null
        // 本进程刚认出「升级完成」时不要再往下查：查完会收敛回 Idle，把完成提示顶掉。
        if (_state.value is UpdateState.Installed) return null
        if (shouldSkipCheck(_state.value, downloadJob?.isActive == true)) return null
        _state.value = UpdateState.Checking
        val fetched = (customSource ?: HttpUpdateSource(cfg.manifestUrl, cfg.timeoutMs)).fetch()
        // 拉清单期间可能已经装完了，别再把它覆盖掉
        if (reconcile(app)) return null
        if (_state.value is UpdateState.Installed) return null
        if (fetched == null) {
            _state.value = UpdateState.Failed(InstallStatus.NETWORK_ERROR)
            return null
        }
        val installed = currentVersionCode(app.packageManager, app.packageName) ?: 0L
        return if (fetched.isNewerThan(installed)) {
            _state.value = UpdateState.Available(fetched, fetched.forcesUpdate(installed))
            fetched
        } else {
            _state.value = UpdateState.Idle
            null
        }
    }

    /**
     * 下载当前 [UpdateState.Available] 的包；结束后按配置自动进入安装。
     *
     * - 需先用 [check] 得到 [UpdateState.Available]，否则调用被忽略。
     * - 重复调用会取消上一轮（含系统下载条目）并重新开始；[reset] / [configure] 也会取消在途下载。
     * - `autoInstall = false` 时，下载完成后状态回到 [UpdateState.Available]，由宿主调用 [install]。
     */
    public fun download(context: Context) {
        val app = rememberContext(context)
        val cfg = config
        if (cfg == null) {
            _state.value = UpdateState.Failed(InstallStatus.NOT_CONFIGURED)
            return
        }
        val available = _state.value as? UpdateState.Available ?: return
        val manifest = available.manifest
        cancelDownload()
        downloadJob = scope.launch { runDownload(app, manifest, available.forced, cfg) }
    }

    private suspend fun runDownload(
        app: Context,
        manifest: UpdateManifest,
        forced: Boolean,
        cfg: AppUpdateConfig,
        existingId: Long? = null,
    ) {
        try {
            val downloader = downloadGateway(app)
            val id = if (existingId != null) {
                // 进程恢复：续接系统里还在跑的那条下载，不重复 enqueue
                activeDownloadId = existingId
                existingId
            } else {
                withContext(ioDispatcher) {
                    val newId = downloader.enqueue(manifest, cfg)
                    activeDownloadId = newId
                    journal(app).beginDownload(newId, ManifestJson.encode(manifest))
                    newId
                }
            }
            var lastStatus = DownloadManager.STATUS_PENDING
            downloader.progress(id).collect { progress ->
                lastStatus = progress.status
                _state.value = UpdateState.Downloading(progress.downloadedBytes, progress.totalBytes)
            }
            if (lastStatus != DownloadManager.STATUS_SUCCESSFUL) {
                val reason = withContext(ioDispatcher) { downloader.failureReason(id) }
                discardDownload(app, downloader, id)
                _state.value = UpdateState.Failed(
                    InstallStatus.DOWNLOAD_ERROR,
                    "status=$lastStatus reason=$reason",
                )
                return
            }
            _state.value = UpdateState.Verifying
            val apk = withContext(ioDispatcher) { downloader.completedFile(id) }
            if (apk == null) {
                discardDownload(app, downloader, id)
                _state.value = UpdateState.Failed(
                    InstallStatus.DOWNLOAD_ERROR,
                    "no local file, status=$lastStatus",
                )
                return
            }
            activeDownloadId = NO_DOWNLOAD
            pendingInstall = PendingInstall(apk, manifest, id)
            if (cfg.autoInstall) {
                runInstall(app, apk, manifest, cfg)
            } else {
                _state.value = UpdateState.Available(manifest, forced)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            _state.value = UpdateState.Failed(InstallStatus.FAILURE, t.message)
        }
    }

    /** 下载失败：移除系统下载条目并清掉下载记录（保留已装待确认标记）。 */
    private suspend fun discardDownload(app: Context, downloader: DownloadGateway, id: Long) {
        withContext(ioDispatcher) {
            runCatching { downloader.remove(id) }
            journal(app).clearDownload()
        }
        activeDownloadId = NO_DOWNLOAD
    }

    /**
     * 安装 [download] 下载好的包（`autoInstall = false` 时由宿主触发，或失败后重试）。
     * 在 IO 线程执行，不阻塞调用线程。
     */
    public fun install(context: Context) {
        val app = rememberContext(context)
        val cfg = config ?: return
        if (_state.value is UpdateState.Installing) return
        val pending = pendingInstall ?: return
        scope.launch { runInstall(app, pending.apk, pending.manifest, cfg) }
    }

    /** 安装防重入：同一时刻只允许一个安装流程在跑（双击、autoInstall 与手动调用叠加都算）。 */
    private suspend fun runInstall(app: Context, apk: File, manifest: UpdateManifest, cfg: AppUpdateConfig) {
        if (!installInFlight.compareAndSet(false, true)) return
        try {
            installNow(app, apk, manifest, cfg)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            _state.value = UpdateState.Failed(InstallStatus.FAILURE, t.message)
        } finally {
            installInFlight.set(false)
        }
    }

    private suspend fun installNow(app: Context, apk: File, manifest: UpdateManifest, cfg: AppUpdateConfig) {
        val blocked = withContext(ioDispatcher) {
            installGateway(app, cfg, journal(app)).install(apk, manifest)
        }
        if (blocked == null) {
            _state.value = UpdateState.Installing
        } else {
            cleanupApkIfNeeded(app, blocked)
            _state.value = UpdateState.Failed(blocked)
        }
    }

    /** 终态失败时清理 APK 与下载记录；可重试的失败（用户取消、权限未开等）保留 APK 以便重试。 */
    private suspend fun cleanupApkIfNeeded(app: Context, status: InstallStatus) {
        if (!shouldCleanupApk(status)) return
        val pending = pendingInstall ?: return
        pendingInstall = null
        withContext(ioDispatcher) {
            runCatching { downloadGateway(app).remove(pending.downloadId) }
            runCatching { pending.apk.delete() }
            journal(app).clearDownload()
        }
    }

    /** 引导用户去开“安装未知应用”。 */
    public fun openUnknownSourcesSettings(context: Context) {
        val app = context.applicationContext
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${app.packageName}"),
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }

    /**
     * 取走系统确认页的 Intent（库默认已自动拉起；只有在自动拉起失败时才需要宿主自己处理）。
     */
    public fun consumePendingUserAction(): Intent? {
        val intent = pendingUserAction
        pendingUserAction = null
        return intent
    }

    /** 回到 [UpdateState.Idle]，取消在途下载并清掉临时文件引用。 */
    public fun reset() {
        cancelDownload()
        pendingInstall = null
        pendingUserAction = null
        _state.value = UpdateState.Idle
    }

    /**
     * 取消在途下载：取消协程、移除系统下载条目、清掉下载记录。
     * 状态为 [UpdateState.Downloading] / [UpdateState.Verifying] 时回到 [UpdateState.Idle]；
     * 已提交安装会话（[UpdateState.Installing]）不可取消，由用户在系统确认页处理。
     */
    public fun cancel() {
        val inFlight = downloadJob?.isActive == true ||
            _state.value is UpdateState.Downloading ||
            _state.value is UpdateState.Verifying
        if (!inFlight) return
        cancelDownload()
        pendingInstall = null
        _state.value = UpdateState.Idle
    }

    internal fun onInstallResult(context: Context, intent: Intent) {
        val app = rememberContext(context)
        val book = journal(app)
        val sessionId = intent.getIntExtra(InstallResultReceiver.EXTRA_SESSION_ID, 0)
        val status = InstallStatus.fromPackageInstaller(
            intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
        )

        // 1) 磁盘上的事实优先。系统换包时会给在途会话回 FAILURE_ABORTED / FAILURE_CONFLICT，
        //    那不是失败，是「用别的方式（比如点系统下载通知）装好了」。以已装版本号为准。
        //    回执进程通常没人看着界面：记下「已装待确认」，宿主下次进来还能看到 Installed。
        if (reconcile(app, persistMark = true)) return

        // 2) 历史遗留或别的会话的回执，丢掉，别拿去覆盖真实状态。
        if (InstallReconciliation.isStale(status, book.targetCode, sessionId, book.sessionId)) return

        when (status) {
            InstallStatus.PENDING_USER_ACTION -> {
                val confirm = intent.readIntent(Intent.EXTRA_INTENT)
                if (confirm == null) {
                    _state.value = UpdateState.Failed(InstallStatus.PENDING_USER_ACTION)
                    return
                }
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // 总是先存：App 在后台时 startActivity 会被 BAL 拦下且不抛异常，
                // 留着让宿主 onResume 时 consumePendingUserAction() 兜底拉起。
                pendingUserAction = confirm
                if (isForeground(app)) {
                    val started = runCatching { app.startActivity(confirm) }.isSuccess
                    if (started) pendingUserAction = null
                }
                _state.value = UpdateState.Installing
            }

            InstallStatus.SUCCESS -> {
                val installed = currentVersionCode(app.packageManager, app.packageName) ?: 0L
                recordInstalled(book, installed)
                discardPendingApk(app)
                _state.value = UpdateState.Installed(installed)
            }

            else -> {
                if (shouldCleanupApk(status)) {
                    discardPendingApk(app)
                } else {
                    book.clearInstall()
                }
                _state.value = UpdateState.Failed(
                    status = status,
                    detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                )
            }
        }
    }

    /**
     * 用记账本对账：目标版本已经装上，就算升级成功，并清掉在途记录。
     *
     * @return true 表示认出了「升级已完成」，状态已置为 [UpdateState.Installed]
     */
    internal fun reconcile(context: Context): Boolean = reconcile(context, persistMark = false)

    private fun reconcile(context: Context, persistMark: Boolean): Boolean {
        val app = context.applicationContext
        val book = journal(app)
        val target = book.targetCode
        if (target <= 0L) return false
        val installed = currentVersionCode(app.packageManager, app.packageName) ?: 0L
        if (!InstallReconciliation.isInstalled(target, installed)) return false
        if (persistMark && shouldPersistInstalledMark()) {
            book.markInstalled(installed)
        } else {
            book.clearInstall()
        }
        pendingInstall = null
        _state.value = UpdateState.Installed(installed)
        return true
    }

    /**
     * 进程恢复：消费已装待确认标记 → 续接在途下载 → 在途安装对账 → 清理孤儿 APK。
     *
     * @return true 表示状态已被恢复流程接管，调用方不要再往下走
     */
    internal suspend fun recover(context: Context): Boolean {
        val app = rememberContext(context)
        if (consumeInstalledMark(app)) return true
        if (resumeDownload(app)) return true
        if (reconcile(app)) return true
        cleanupOrphanApks(app)
        return false
    }

    private fun consumeInstalledMark(app: Context): Boolean {
        val book = journal(app)
        val mark = book.installedVersionCode
        if (mark <= 0L) return false
        val installed = currentVersionCode(app.packageManager, app.packageName) ?: 0L
        if (installed < mark) return false
        book.clear()
        _state.value = UpdateState.Installed(installed)
        return true
    }

    private suspend fun resumeDownload(app: Context): Boolean {
        if (downloadJob?.isActive == true) return true
        val book = journal(app)
        val id = book.downloadId
        if (id == NO_DOWNLOAD) return false
        val manifest = book.manifestJson?.let { ManifestJson.parse(it) }
        val cfg = config
        if (manifest == null || cfg == null) {
            book.clearDownload()
            return false
        }
        val downloader = downloadGateway(app)
        val status = withContext(ioDispatcher) { downloader.status(id) }
        return when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> {
                val apk = withContext(ioDispatcher) { downloader.completedFile(id) }
                if (apk == null) {
                    withContext(ioDispatcher) {
                        runCatching { downloader.remove(id) }
                        book.clearDownload()
                    }
                    _state.value = UpdateState.Failed(InstallStatus.DOWNLOAD_ERROR, "resume: no local file")
                    true
                } else {
                    pendingInstall = PendingInstall(apk, manifest, id)
                    if (cfg.autoInstall) {
                        downloadJob = scope.launch { runInstall(app, apk, manifest, cfg) }
                    } else {
                        val installed = currentVersionCode(app.packageManager, app.packageName) ?: 0L
                        _state.value = UpdateState.Available(manifest, manifest.forcesUpdate(installed))
                    }
                    true
                }
            }

            DownloadManager.STATUS_FAILED -> {
                withContext(ioDispatcher) {
                    runCatching { downloader.remove(id) }
                    book.clearDownload()
                }
                _state.value = UpdateState.Failed(InstallStatus.DOWNLOAD_ERROR, "resume: status=$status")
                true
            }

            -1 -> {
                // 系统里的下载条目已经没了：清掉记录，按正常流程走
                book.clearDownload()
                false
            }

            else -> {
                // PENDING / RUNNING / PAUSED：续接系统里还在跑的那条下载
                val installed = currentVersionCode(app.packageManager, app.packageName) ?: 0L
                downloadJob = scope.launch {
                    runDownload(app, manifest, manifest.forcesUpdate(installed), cfg, existingId = id)
                }
                true
            }
        }
    }

    private suspend fun cleanupOrphanApks(app: Context) {
        val book = journal(app)
        if (pendingInstall != null || book.downloadId != NO_DOWNLOAD || book.targetCode > 0L) return
        withContext(ioDispatcher) {
            val dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return@withContext
            dir.listFiles()
                ?.filter { it.name.startsWith("update-") && it.name.endsWith(".apk") }
                ?.forEach { runCatching { it.delete() } }
        }
    }

    /** 记下「已装待确认」标记（仅当宿主此刻没在看——不是 Installed/Installing）；否则只清在途记录。 */
    private fun recordInstalled(book: UpdateJournal, installed: Long) {
        if (shouldPersistInstalledMark()) {
            book.markInstalled(installed)
        } else {
            book.clearInstall()
        }
    }

    private fun shouldPersistInstalledMark(): Boolean =
        _state.value !is UpdateState.Installed && _state.value !is UpdateState.Installing

    /** 清掉待安装的 APK（best-effort，异步）：移除系统下载条目、删文件、清下载记录。 */
    private fun discardPendingApk(app: Context) {
        val pending = pendingInstall
        pendingInstall = null
        if (pending == null) {
            journalRef?.clearDownload()
            return
        }
        scope.launch {
            withContext(ioDispatcher) {
                runCatching { downloadGateway(app).remove(pending.downloadId) }
                runCatching { pending.apk.delete() }
                journal(app).clearDownload()
            }
        }
    }

    /** 是否应当跳过 check（下载/安装进行中时）。 */
    internal fun shouldSkipCheck(state: UpdateState, downloadActive: Boolean): Boolean =
        downloadActive || when (state) {
            is UpdateState.Downloading, UpdateState.Verifying, UpdateState.Installing -> true
            else -> false
        }

    /** 该结果下能否安全删除已下载的 APK。 */
    internal fun shouldCleanupApk(status: InstallStatus): Boolean = when (status) {
        InstallStatus.SUCCESS,
        InstallStatus.DOWNLOAD_ERROR,
        InstallStatus.CHECKSUM_MISMATCH,
        InstallStatus.SIGNATURE_MISMATCH,
        InstallStatus.PACKAGE_MISMATCH,
        InstallStatus.DOWNGRADE,
        InstallStatus.INVALID,
        -> true
        else -> false
    }

    /** 本进程此刻是否有可见界面（后台启动 Activity 会被 BAL 拦下）。取不到信息时按前台处理。 */
    internal fun isForeground(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        val info = am.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() } ?: return true
        // 纯前台服务进程（125）数值虽 ≤ VISIBLE，但没有可见窗口，startActivity 会被 BAL 静默拦下
        if (info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) return false
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
    }

    /** 仅测试用：把单例恢复到未配置状态。 */
    internal fun resetForTest() {
        cancelDownload()
        config = null
        customSource = null
        pendingInstall = null
        pendingUserAction = null
        journalRef = null
        appContext = null
        inFlightCheck = null
        _state.value = UpdateState.Idle
    }

    private fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        val id = activeDownloadId
        activeDownloadId = NO_DOWNLOAD
        if (id != NO_DOWNLOAD) {
            appContext?.let { app -> runCatching { downloadGateway(app).remove(id) } }
            journalRef?.clearDownload()
        }
    }

    private fun rememberContext(context: Context): Context {
        val app = context.applicationContext
        appContext = app
        return app
    }

    private fun journal(context: Context): UpdateJournal =
        journalRef ?: UpdateJournal(context).also { journalRef = it }
}

private fun Intent.readIntent(key: String): Intent? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, Intent::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(key)
    }
