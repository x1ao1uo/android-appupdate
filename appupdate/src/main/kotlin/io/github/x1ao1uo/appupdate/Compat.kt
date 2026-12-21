package io.github.x1ao1uo.appupdate

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build

internal fun PackageInfo.longVersionCodeCompat(): Long? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        longVersionCode
    } else {
        @Suppress("DEPRECATION")
        versionCode.toLong()
    }
}.getOrNull()

/** 全部当前签名证书字节（API 28+ 用 SigningInfo，<28 用 GET_SIGNATURES）。 */
internal fun PackageInfo.apkSigners(): List<ByteArray> = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        signingInfo?.apkContentsSigners?.map { it.toByteArray() } ?: emptyList()
    } else {
        @Suppress("DEPRECATION")
        signatures?.map { it.toByteArray() } ?: emptyList()
    }
}.getOrDefault(emptyList())

/** 签名轮换历史（仅 API 28+ 有；<28 返回空）。 */
internal fun PackageInfo.signingHistory(): List<ByteArray> = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        signingInfo?.signingCertificateHistory?.map { it.toByteArray() } ?: emptyList()
    } else {
        emptyList()
    }
}.getOrDefault(emptyList())

internal fun signatureFlags(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
    }

internal fun currentVersionCode(pm: PackageManager, packageName: String): Long? =
    runCatching { pm.getPackageInfo(packageName, 0) }.getOrNull()?.longVersionCodeCompat()
