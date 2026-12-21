package io.github.x1ao1uo.appupdate

import android.annotation.SuppressLint
import android.content.Context

/**
 * 在途安装与下载的记账本。
 *
 * 存在的理由很实际：提交安装会话或下载完成之后，进程随时可能被系统杀掉（换包必然杀），
 * 用户也完全可能不走弹窗、而是点系统下载通知用系统安装器装。等下一次启动时，
 * 只有这份记录能回答「上一次到底装上了没有」「下载到哪了」——否则只能拿到一条孤零零的
 * `FAILURE_ABORTED`，然后把已经成功的升级报成失败。
 */
internal class UpdateJournal(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 在途安装的目标 versionCode；0 表示没有在途安装。 */
    val targetCode: Long
        get() = prefs.getLong(KEY_TARGET, 0L)

    /** 在途安装的会话 id；0 表示未知。 */
    val sessionId: Int
        get() = prefs.getInt(KEY_SESSION, 0)

    /** 在途下载的 DownloadManager id；-1 表示没有在途下载。 */
    val downloadId: Long
        get() = prefs.getLong(KEY_DOWNLOAD, -1L)

    /** 在途下载的清单 JSON（[UpdateManifest] 序列化）。 */
    val manifestJson: String?
        get() = prefs.getString(KEY_MANIFEST, null)

    /** 已装待确认的 versionCode；0 表示没有待确认的升级完成提示。 */
    val installedVersionCode: Long
        get() = prefs.getLong(KEY_INSTALLED, 0L)

    // 下面用 commit() 而不是 apply() 是有意的：进程随时会被系统杀掉，必须同步落盘。

    /** 记录安装开始，同时清空下载字段（安装开始意味着下载已完成）。 */
    @SuppressLint("ApplySharedPref")
    fun beginInstall(targetCode: Long, sessionId: Int) {
        prefs.edit()
            .putLong(KEY_TARGET, targetCode)
            .putInt(KEY_SESSION, sessionId)
            .remove(KEY_DOWNLOAD)
            .remove(KEY_MANIFEST)
            .commit()
    }

    /** 记录下载开始。 */
    @SuppressLint("ApplySharedPref")
    fun beginDownload(downloadId: Long, manifestJson: String) {
        prefs.edit()
            .putLong(KEY_DOWNLOAD, downloadId)
            .putString(KEY_MANIFEST, manifestJson)
            .commit()
    }

    /** 只清下载字段（取消下载 / 下载失败时用），不动在途安装与已装待确认标记。 */
    fun clearDownload() {
        prefs.edit()
            .remove(KEY_DOWNLOAD)
            .remove(KEY_MANIFEST)
            .apply()
    }

    /** 只清在途安装字段（回执已处理时用），不动已装待确认标记。 */
    @SuppressLint("ApplySharedPref")
    fun clearInstall() {
        prefs.edit()
            .remove(KEY_TARGET)
            .remove(KEY_SESSION)
            .commit()
    }

    /** 记录「已装待确认」：清掉在途记录，只留这一个标记等宿主消费。 */
    @SuppressLint("ApplySharedPref")
    fun markInstalled(versionCode: Long) {
        prefs.edit()
            .putLong(KEY_INSTALLED, versionCode)
            .remove(KEY_TARGET)
            .remove(KEY_SESSION)
            .remove(KEY_DOWNLOAD)
            .remove(KEY_MANIFEST)
            .commit()
    }

    @SuppressLint("ApplySharedPref")
    fun clear() {
        prefs.edit()
            .remove(KEY_TARGET)
            .remove(KEY_SESSION)
            .remove(KEY_DOWNLOAD)
            .remove(KEY_MANIFEST)
            .remove(KEY_INSTALLED)
            .commit()
    }

    private companion object {
        const val PREFS = "io.github.x1ao1uo.appupdate.journal"
        const val KEY_TARGET = "target_version_code"
        const val KEY_SESSION = "install_session_id"
        const val KEY_DOWNLOAD = "download_id"
        const val KEY_MANIFEST = "manifest_json"
        const val KEY_INSTALLED = "installed_version_code"
    }
}
