package io.github.x1ao1uo.appupdate

import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * 用官方 [PackageInstaller] 会话安装：写流 → fsync → commit，结果经
 * [InstallResultReceiver] 回传。这是本库与「一次 `ACTION_VIEW`」方案的唯一实质差别。
 */
internal class UpdateInstaller(
    private val context: Context,
    private val config: AppUpdateConfig,
    private val journal: UpdateJournal,
) {

    /** 返回 null 表示会话已提交（结果异步来）；非 null 表示提交前的拦截原因。 */
    fun install(apk: File, manifest: UpdateManifest): InstallStatus? {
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
        if (archive.packageName != context.packageName) return InstallStatus.PACKAGE_MISMATCH

        val archiveCode = archive.longVersionCodeCompat() ?: return InstallStatus.FAILURE
        val installedCode = currentVersionCode(pm, context.packageName) ?: return InstallStatus.FAILURE
        if (archiveCode <= installedCode) return InstallStatus.DOWNGRADE

        if (!signaturesMatch(pm, archive, flags)) return InstallStatus.SIGNATURE_MISMATCH

        val installer = pm.packageInstaller
        var sessionId = -1
        return try {
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL,
            ).apply {
                setAppPackageName(context.packageName)
                setInstallReason(PackageManager.INSTALL_REASON_USER)
                // 普通签名应用唯一合法选项：NOT_REQUIRED 需要系统签名或 Device Owner
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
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
            if (sessionId != -1) {
                runCatching { installer.abandonSession(sessionId) }
            }
            journal.clear()
            InstallStatus.FAILURE
        }
    }

    private fun signaturesMatch(pm: PackageManager, archive: PackageInfo, flags: Int): Boolean {
        val installed = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
            ?: return false
        val incoming = archive.signaturesCompat() ?: return false
        val existing = installed.signaturesCompat() ?: return false
        return MessageDigest.isEqual(incoming, existing)
    }

    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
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
}
