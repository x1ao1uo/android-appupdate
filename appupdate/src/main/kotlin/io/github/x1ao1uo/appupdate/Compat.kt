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

internal fun PackageInfo.signaturesCompat(): ByteArray? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
    } else {
        @Suppress("DEPRECATION")
        signatures?.firstOrNull()?.toByteArray()
    }
}.getOrNull()

internal fun currentVersionCode(pm: PackageManager, packageName: String): Long? =
    runCatching { pm.getPackageInfo(packageName, 0) }.getOrNull()?.longVersionCodeCompat()
