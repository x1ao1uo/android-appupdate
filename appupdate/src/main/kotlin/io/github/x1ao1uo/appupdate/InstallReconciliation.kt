package io.github.x1ao1uo.appupdate

/**
 * 「到底装上了没有」的判定规则，单独放出来是为了能离线单测。
 *
 * 背景：提交安装会话之后，进程随时会被系统杀掉（换包必然杀）。用户还可能不走库弹的
 * 确认页，而是点系统下载通知、由系统安装器装好。这两种情况下，在途会话都会收到
 * `FAILURE_ABORTED` 之类的回执——如果照单全收，就会把一次成功的升级报成失败。
 */
internal object InstallReconciliation {

    /**
     * 磁盘上的事实优先：已装版本号达到目标，就算装好了。
     *
     * @param targetCode 记账本记录的目标 versionCode；0 表示没有在途安装
     * @param installedCode 当前实际安装的 versionCode
     */
    fun isInstalled(targetCode: Long, installedCode: Long): Boolean =
        targetCode > 0L && installedCode >= targetCode

    /**
     * 回执是否属于「历史遗留」，应当直接丢弃。
     *
     * 两种情况：没有在途安装记录（说明这次回执来自更早的会话），
     * 或者会话 id 与在途记录对不上。成功回执不受第一条限制——装好了就是装好了。
     */
    fun isStale(
        status: InstallStatus,
        targetCode: Long,
        sessionId: Int,
        trackedSessionId: Int,
    ): Boolean {
        val differentSession = sessionId > 0 && trackedSessionId > 0 && sessionId != trackedSessionId
        if (status == InstallStatus.SUCCESS) return differentSession
        return targetCode <= 0L || differentSession
    }
}
