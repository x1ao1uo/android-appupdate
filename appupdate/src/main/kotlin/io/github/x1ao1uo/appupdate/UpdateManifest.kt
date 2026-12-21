package io.github.x1ao1uo.appupdate

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 版本清单。字段最小集刻意与常见发布脚本对齐，多出来的字段一律忽略。
 *
 * ```json
 * {
 *   "versionCode": 2,
 *   "versionName": "0.2.0",
 *   "apkUrl": "http://host/app/app-0.2.0.apk",
 *   "sha256": "…",
 *   "sizeBytes": 2813456,
 *   "notes": "修了什么",
 *   "minSupportedVersionCode": 0
 * }
 * ```
 */
@Serializable
data class UpdateManifest(
    val versionCode: Long,
    val versionName: String = "",
    val apkUrl: String,
    val sha256: String? = null,
    val sizeBytes: Long = 0L,
    val notes: String = "",
    val minSupportedVersionCode: Long = 0L,
) {
    /** 是否比本机新。 */
    fun isNewerThan(currentVersionCode: Long): Boolean = versionCode > currentVersionCode

    /** 本机版本低于底线，必须更新。 */
    fun forcesUpdate(currentVersionCode: Long): Boolean =
        minSupportedVersionCode > currentVersionCode
}

internal object ManifestJson {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** 解析失败、或不是 JSON 对象，一律返回 null（调用方按“没有更新”处理）。 */
    fun parse(text: String?): UpdateManifest? {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.length < 2 || !trimmed.startsWith("{")) return null
        return runCatching { json.decodeFromString<UpdateManifest>(trimmed) }.getOrNull()
    }
}
