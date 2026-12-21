package io.github.x1ao1uo.appupdate

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import java.io.File

/** 安装能力的窄接口：AppUpdate 依赖它，测试可注入 fake。 */
internal interface InstallGateway {
    fun install(apk: File, manifest: UpdateManifest): InstallStatus?
}

/**
 * 用官方 [PackageInstaller] 会话安装：写流 → fsync → commit，结果经
 * [InstallResultReceiver] 回传。这是本库与「一次 `ACTION_VIEW`」方案的唯一实质差别。
 */
internal class UpdateInstaller(
    private val context: Context,
    private val config: AppUpdateConfig,
    private val journal: UpdateJournal,
) : InstallGateway {

    /** 返回 null 表示会话已提交（结果异步来）；非 null 表示提交前的拦截原因。 */
    override fun install(apk: File, manifest: UpdateManifest): InstallStatus? {
        // 没开「安装未知应用」时平台会在建会话后拒绝（API 26+）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            return InstallStatus.PERMISSION_REQUIRED
        }
        if (!apk.exists() || apk.length() <= 0L) return InstallStatus.DOWNLOAD_ERROR

        if (config.verifySha256 && !manifest.sha256.isNullOrBlank()) {
            val actual = Sha256.ofFile(apk) ?: return InstallStatus.DOWNLOAD_ERROR
            if (!actual.equals(manifest.sha256, ignoreCase = true)) {
                return InstallStatus.CHECKSUM_MISMATCH
            }
        }

        val pm = context.packageManager
        val flags = signatureFlags()
        val archive: PackageInfo =
            pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return InstallStatus.INVALID
        if (InstallChecks.packageNameMismatch(archive.packageName.orEmpty(), context.packageName)) {
            return InstallStatus.PACKAGE_MISMATCH
        }

        val archiveCode = archive.longVersionCodeCompat() ?: return InstallStatus.FAILURE
        val installedCode = currentVersionCode(pm, context.packageName) ?: return InstallStatus.FAILURE
        if (InstallChecks.isDowngrade(archiveCode, installedCode)) return InstallStatus.DOWNGRADE

        val installed = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
            ?: return InstallStatus.SIGNATURE_MISMATCH
        if (!InstallChecks.signaturesMatch(
                archiveSigners = archive.apkSigners(),
                installedSigners = installed.apkSigners(),
                archiveHistory = archive.signingHistory(),
            )
        ) {
            return InstallStatus.SIGNATURE_MISMATCH
        }

        val installer = pm.packageInstaller
        var sessionId = -1
        return try {
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL,
            ).apply {
                setAppPackageName(context.packageName)
                // setInstallReason 是 API 26，setRequireUserAction 是 API 31；minSdk 24 必须守卫
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setInstallReason(PackageManager.INSTALL_REASON_USER)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // 普通签名应用唯一合法选项：NOT_REQUIRED 需要系统签名或 Device Owner
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
                setSize(apk.length())
            }
            sessionId = installer.createSession(params)
            // 先记账再写字节：会话一旦提交，进程就可能随时被系统杀掉。
            journal.beginInstall(archiveCode, sessionId)
            val session = installer.openSession(sessionId)
            try {
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { input -> input.copyTo(output) }
                    session.fsync(output)
                }
                session.commit(resultPendingIntent(sessionId).intentSender)
            } finally {
                session.close()
            }
            null
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (sessionId != -1) {
                runCatching { installer.abandonSession(sessionId) }
            }
            journal.clear()
            Log.w(TAG, "install session failed", t)
            InstallStatus.FAILURE
        }
    }

    private fun resultPendingIntent(sessionId: Int): PendingIntent {
        val intent = Intent(context, InstallResultReceiver::class.java)
            .setAction(InstallResultReceiver.ACTION_INSTALL_RESULT)
            .putExtra(InstallResultReceiver.EXTRA_SESSION_ID, sessionId)
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // 系统要往里面塞 EXTRA_STATUS / EXTRA_INTENT，必须是 MUTABLE
            flags = flags or PendingIntent.FLAG_MUTABLE
        }
        return PendingIntent.getBroadcast(context, sessionId, intent, flags)
    }

    private companion object {
        const val TAG = "UpdateInstaller"
    }
}
