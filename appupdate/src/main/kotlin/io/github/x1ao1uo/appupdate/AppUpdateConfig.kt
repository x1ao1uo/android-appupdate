package io.github.x1ao1uo.appupdate

/**
 * 库的全局配置。只需在 `Application.onCreate` 里调用一次 [AppUpdate.configure]。
 */
public data class AppUpdateConfig(
    /** 版本清单地址，返回 [UpdateManifest] 的 JSON。 */
    val manifestUrl: String,
    /** 拉清单的读/连超时，毫秒。 */
    val timeoutMs: Int = 8_000,
    /** 清单里给了 `sha256` 时是否强校验（关掉只是为了调试）。 */
    val verifySha256: Boolean = true,
    /** 下载完成是否自动进入安装（false 则等宿主自己调 [AppUpdate.install]）。 */
    val autoInstall: Boolean = true,
    /** 是否允许走移动网络下载。默认 true（与 0.1.x 行为一致）。 */
    val allowedOverMetered: Boolean = true,
    /** 是否允许漫游时下载。默认 true（与 0.1.x 行为一致）。 */
    val allowedOverRoaming: Boolean = true,
) {
    /**
     * 0.1.x 的 4 参构造签名，保留以维持 JVM 二进制兼容；
     * 等价于把下载网络开关都设为默认的 `true`。
     */
    public constructor(
        manifestUrl: String,
        timeoutMs: Int,
        verifySha256: Boolean,
        autoInstall: Boolean,
    ) : this(
        manifestUrl = manifestUrl,
        timeoutMs = timeoutMs,
        verifySha256 = verifySha256,
        autoInstall = autoInstall,
        allowedOverMetered = true,
        allowedOverRoaming = true,
    )

    init {
        require(manifestUrl.isNotBlank()) { "manifestUrl must not be blank" }
        require(timeoutMs > 0) { "timeoutMs must be positive" }
    }
}
