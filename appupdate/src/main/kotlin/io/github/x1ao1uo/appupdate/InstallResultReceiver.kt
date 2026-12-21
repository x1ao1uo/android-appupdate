package io.github.x1ao1uo.appupdate

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 安装结果回执入口。系统回调，宿主不要直接使用。
 *
 * 在库清单里静态注册（`exported=false`），所以进程被杀、App 被系统回收，
 * 结果也不会丢——下次启动读到 `Installed` 状态即可。
 */
internal class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        AppUpdate.onInstallResult(context, intent)
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "io.github.x1ao1uo.appupdate.INSTALL_RESULT"
        const val EXTRA_SESSION_ID = "io.github.x1ao1uo.appupdate.EXTRA_SESSION_ID"
    }
}
