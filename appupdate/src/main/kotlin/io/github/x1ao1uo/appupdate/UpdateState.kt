package io.github.x1ao1uo.appupdate

/**
 * 更新流程的唯一状态出口。宿主只订阅它，不需要自己拼状态。
 */
sealed interface UpdateState {

    /** 什么都没发生，或已是最新。 */
    data object Idle : UpdateState

    /** 正在拉清单。 */
    data object Checking : UpdateState

    /** 有可用版本。[forced] 为 true 时本机版本已低于底线。 */
    data class Available(
        val manifest: UpdateManifest,
        val forced: Boolean = false,
    ) : UpdateState

    /** 下载中，字节数来自系统 DownloadManager。 */
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateState {
        /** 0..1；总量未知时返回 null。 */
        val fraction: Float?
            get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
    }

    /** 下载完成，正在校验摘要与签名。 */
    data object Verifying : UpdateState

    /** 已提交安装会话，等系统弹确认或正在安装。 */
    data object Installing : UpdateState

    /** 装完了，[versionCode] 是装完后回读到的版本号。 */
    data class Installed(val versionCode: Long) : UpdateState

    /** 某一步失败。[detail] 只用于打日志，展示请用 [status]。 */
    data class Failed(
        val status: InstallStatus,
        val detail: String? = null,
    ) : UpdateState
}
