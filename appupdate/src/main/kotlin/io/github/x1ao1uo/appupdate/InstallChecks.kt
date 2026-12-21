package io.github.x1ao1uo.appupdate

import java.security.MessageDigest

/**
 * 安装前的纯逻辑判定（包名 / 降级 / 签名）。不依赖 Android 类型，方便 JVM 单测直接覆盖。
 */
internal object InstallChecks {

    fun packageNameMismatch(archivePackage: String, expectedPackage: String): Boolean =
        archivePackage != expectedPackage

    /** APK 的 versionCode 不大于已装版本即视为降级。 */
    fun isDowngrade(archiveCode: Long, installedCode: Long): Boolean =
        archiveCode <= installedCode

    /**
     * 签名比对：
     * 1) 当前签名集合完全相同 → 通过（多签名与顺序无关）；
     * 2) 否则若待装包的签名轮换历史（API 28+ `signingCertificateHistory`）含已装包任一当前签名 → 通过；
     * 3) 任一方为空 → 不通过。
     */
    fun signaturesMatch(
        archiveSigners: List<ByteArray>,
        installedSigners: List<ByteArray>,
        archiveHistory: List<ByteArray>,
    ): Boolean {
        if (archiveSigners.isEmpty() || installedSigners.isEmpty()) return false
        if (sameSet(archiveSigners, installedSigners)) return true
        return archiveHistory.any { history ->
            installedSigners.any { installed -> MessageDigest.isEqual(history, installed) }
        }
    }

    private fun sameSet(a: List<ByteArray>, b: List<ByteArray>): Boolean {
        if (a.size != b.size) return false
        val sortedA = a.sortedWith(::compareBytes)
        val sortedB = b.sortedWith(::compareBytes)
        return sortedA.indices.all { MessageDigest.isEqual(sortedA[it], sortedB[it]) }
    }

    private fun compareBytes(x: ByteArray, y: ByteArray): Int {
        val n = minOf(x.size, y.size)
        for (i in 0 until n) {
            val diff = (x[i].toInt() and 0xFF) - (y[i].toInt() and 0xFF)
            if (diff != 0) return diff
        }
        return x.size - y.size
    }
}
