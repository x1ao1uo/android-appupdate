package io.github.x1ao1uo.appupdate

import android.content.Context

/**
 * 在途安装的记账本。只记两件事：准备装到哪个 `versionCode`、用的是哪个安装会话。
 *
 * 存在的理由很实际：提交安装会话之后，进程随时可能被系统杀掉（换包必然杀），
 * 用户也完全可能不走弹窗、而是点系统下载通知用系统安装器装。等下一次启动时，
 * 只有这份记录能回答「上一次到底装上了没有」——否则只能拿到一条孤零零的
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

    fun begin(targetCode: Long, sessionId: Int) {
        prefs.edit()
            .putLong(KEY_TARGET, targetCode)
            .putInt(KEY_SESSION, sessionId)
            .apply()
    }

    fun clear() {
        prefs.edit()
            .remove(KEY_TARGET)
            .remove(KEY_SESSION)
            .apply()
    }

    private companion object {
        const val PREFS = "io.github.x1ao1uo.appupdate.journal"
        const val KEY_TARGET = "target_version_code"
        const val KEY_SESSION = "install_session_id"
    }
}
