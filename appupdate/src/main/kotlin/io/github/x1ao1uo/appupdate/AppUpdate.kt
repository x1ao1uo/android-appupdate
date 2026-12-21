package io.github.x1ao1uo.appupdate

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 库的唯一入口。宿主只需：`configure(...)` → 订阅 [state] → `check(context)`。
 * 之后下载、校验、安装、结果回传都由库推进。
 */
object AppUpdate {

    private var config: AppUpdateConfig? = null
    private var customSource: UpdateSource? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)

    /** 唯一状态出口。Compose、View、Service 都能用。 */
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var pendingApk: File? = null
    private var pendingUserAction: Intent? = null
    private var journalRef: UpdateJournal? = null

    /** 初始化。重复调用会重置状态。 */
    fun configure(config: AppUpdateConfig) {
        this.config = config
        this.customSource = null
        reset()
    }

    /**
     * 初始化并**立刻对账**。上一次装到一半就被系统杀掉（换包必然杀）时，
     * 只有这里能认出「其实已经装上了」，不会等用户下次看到一条假的失败提示。
     */
    fun configure(context: Context, config: AppUpdateConfig) {
        configure(config)
        reconcile(context.applicationContext)
    }

    /** 换掉默认的 HTTP 清单来源（自建 CDN、灰度、测试夹具都从这里接）。 */
    fun source(source: UpdateSource) {
        customSource = source
    }

    /**
     * 拉清单并比较版本。
     *
     * @return 有新版本时返回清单并置为 [UpdateState.Available]；已是最新返回 null；
     *         失败置为 [UpdateState.Failed] 并返回 null。
     */
    suspend fun check(context: Context): UpdateManifest? {
        val app = context.applicationContext
        val cfg = config
        if (cfg == null) {
            _state.value = UpdateState.Failed(InstallStatus.NOT_CONFIGURED)
            return null
        }
        // 先对账：上一轮已经装好了，就别再当成「没更新」，更别把失败回执当成事实。
        if (reconcile(app)) return null
        // 本进程刚认出「升级完成」时不要再往下查：查完会收敛回 Idle，把完成提示顶掉。
        if (_state.value is UpdateState.Installed) return null
        _state.value = UpdateState.Checking
        val fetched = (customSource ?: HttpUpdateSource(cfg.manifestUrl, cfg.timeoutMs)).fetch()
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

    /** 下载当前 [UpdateState.Available] 的包；结束后按配置自动进入安装。 */
    fun download(context: Context) {
        val app = context.applicationContext
        val cfg = config
        if (cfg == null) {
            _state.value = UpdateState.Failed(InstallStatus.NOT_CONFIGURED)
            return
        }
        val manifest = (_state.value as? UpdateState.Available)?.manifest ?: return
        scope.launch {
            try {
                val downloader = UpdateDownloader(app)
                val id = withContext(Dispatchers.IO) { downloader.enqueue(manifest) }
                var lastStatus = DownloadManager.STATUS_PENDING
                downloader.progress(id).collect { progress ->
                    lastStatus = progress.status
                    _state.value = UpdateState.Downloading(
                        downloadedBytes = progress.downloadedBytes,
                        totalBytes = progress.totalBytes,
                    )
                }
                if (lastStatus != DownloadManager.STATUS_SUCCESSFUL) {
                    val reason = withContext(Dispatchers.IO) { downloader.failureReason(id) }
                    _state.value = UpdateState.Failed(
                        InstallStatus.DOWNLOAD_ERROR,
                        "status=$lastStatus reason=$reason",
                    )
                    return@launch
                }
                _state.value = UpdateState.Verifying
                val apk = withContext(Dispatchers.IO) { downloader.completedFile(id) }
                if (apk == null) {
                    _state.value = UpdateState.Failed(
                        InstallStatus.DOWNLOAD_ERROR,
                        "no local file, status=$lastStatus",
                    )
                    return@launch
                }
                pendingApk = apk
                if (cfg.autoInstall) installNow(app, apk, manifest, cfg)
            } catch (t: Throwable) {
                _state.value = UpdateState.Failed(InstallStatus.FAILURE, t.message)
            }
        }
    }

    /** 手动重试安装（[UpdateState.Failed] 后重来，或 `autoInstall = false` 时自己触发）。 */
    fun install(context: Context) {
        val app = context.applicationContext
        val cfg = config ?: return
        val apk = pendingApk ?: return
        val manifest = (_state.value as? UpdateState.Available)?.manifest ?: return
        installNow(app, apk, manifest, cfg)
    }

    /** 引导用户去开“安装未知应用”。 */
    fun openUnknownSourcesSettings(context: Context) {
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
    fun consumePendingUserAction(): Intent? {
        val intent = pendingUserAction
        pendingUserAction = null
        return intent
    }

    /** 回到 [UpdateState.Idle]，清掉临时文件引用。 */
    fun reset() {
        pendingApk = null
        pendingUserAction = null
        _state.value = UpdateState.Idle
    }

    internal fun onInstallResult(context: Context, intent: Intent) {
        val app = context.applicationContext
        val book = journal(app)
        val sessionId = intent.getIntExtra(InstallResultReceiver.EXTRA_SESSION_ID, 0)
        val status = InstallStatus.fromPackageInstaller(
            intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
        )

        // 1) 磁盘上的事实优先。系统换包时会给在途会话回 FAILURE_ABORTED / FAILURE_CONFLICT，
        //    那不是失败，是「用别的方式（比如点系统下载通知）装好了」。以已装版本号为准。
        if (reconcile(app)) return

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
                val started = runCatching {
                    app.startActivity(confirm)
                }.isSuccess
                if (!started) pendingUserAction = confirm
                _state.value = UpdateState.Installing
            }

            InstallStatus.SUCCESS -> {
                val installed = currentVersionCode(app.packageManager, app.packageName) ?: 0L
                book.clear()
                pendingApk = null
                _state.value = UpdateState.Installed(installed)
            }

            else -> {
                book.clear()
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
    internal fun reconcile(context: Context): Boolean {
        val app = context.applicationContext
        val book = journal(app)
        val target = book.targetCode
        if (target <= 0L) return false
        val installed = currentVersionCode(app.packageManager, app.packageName) ?: 0L
        if (!InstallReconciliation.isInstalled(target, installed)) return false
        book.clear()
        pendingApk = null
        _state.value = UpdateState.Installed(installed)
        return true
    }

    private fun journal(context: Context): UpdateJournal =
        journalRef ?: UpdateJournal(context).also { journalRef = it }

    private fun installNow(
        app: Context,
        apk: File,
        manifest: UpdateManifest,
        cfg: AppUpdateConfig,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !app.packageManager.canRequestPackageInstalls()
        ) {
            _state.value = UpdateState.Failed(InstallStatus.PERMISSION_REQUIRED)
            return
        }
        val blocked = UpdateInstaller(app, cfg, journal(app)).install(apk, manifest)
        _state.value = if (blocked == null) {
            UpdateState.Installing
        } else {
            UpdateState.Failed(blocked)
        }
    }
}

private fun Intent.readIntent(key: String): Intent? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, Intent::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(key)
    }
