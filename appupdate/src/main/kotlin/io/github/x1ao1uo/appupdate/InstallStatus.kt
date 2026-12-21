package io.github.x1ao1uo.appupdate

import android.content.pm.PackageInstaller

/**
 * 失败原因的**穷举**。宿主可以直接 `when` 出人话，不需要解析字符串。
 */
public enum class InstallStatus {
    /** 装完了。 */
    SUCCESS,

    /** 系统已弹出确认页，等用户点。 */
    PENDING_USER_ACTION,

    /** 用户取消。 */
    ABORTED,

    /** 被系统或安全策略拦下（如设备管理策略、未知来源被禁）。 */
    BLOCKED,

    /** 与已装包冲突（版本更低、或签名不同的同名包）。 */
    CONFLICT,

    /** 与本机不兼容（minSdk、ABI、降级等）。 */
    INCOMPATIBLE,

    /** 包本身坏了，解析不出 APK。 */
    INVALID,

    /** 存储空间不足。 */
    STORAGE,

    /** 其余失败的兜底。 */
    FAILURE,

    /** 没调用 [AppUpdate.configure]。 */
    NOT_CONFIGURED,

    /** 拉清单失败：断网、超时、非 200、JSON 解析不出来。 */
    NETWORK_ERROR,

    /** 下载失败，或下完拿不到文件。 */
    DOWNLOAD_ERROR,

    /** 摘要与清单里的 sha256 不符。 */
    CHECKSUM_MISMATCH,

    /** 签名与已装包不一致——装上去也覆盖不了，提前拦住。 */
    SIGNATURE_MISMATCH,

    /** APK 里的包名不是本应用。 */
    PACKAGE_MISMATCH,

    /** APK 的 versionCode 不大于本机，属于降级。 */
    DOWNGRADE,

    /** 用户没开“安装未知应用”。 */
    PERMISSION_REQUIRED,

    /** 安装会话超时（API 34+ 的 `STATUS_FAILURE_TIMEOUT`），提示用户重试即可。 */
    TIMEOUT,
    ;

    public companion object {
        /** [PackageInstaller.EXTRA_STATUS] 的整数 → 枚举。 */
        public fun fromPackageInstaller(status: Int): InstallStatus = when (status) {
            PackageInstaller.STATUS_SUCCESS -> SUCCESS
            PackageInstaller.STATUS_PENDING_USER_ACTION -> PENDING_USER_ACTION
            PackageInstaller.STATUS_FAILURE_ABORTED -> ABORTED
            PackageInstaller.STATUS_FAILURE_BLOCKED -> BLOCKED
            PackageInstaller.STATUS_FAILURE_CONFLICT -> CONFLICT
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> INCOMPATIBLE
            PackageInstaller.STATUS_FAILURE_INVALID -> INVALID
            PackageInstaller.STATUS_FAILURE_STORAGE -> STORAGE
            // STATUS_FAILURE_TIMEOUT 是 API 34 常量，编译期内联，运行时安全
            PackageInstaller.STATUS_FAILURE_TIMEOUT -> TIMEOUT
            else -> FAILURE
        }
    }
}
