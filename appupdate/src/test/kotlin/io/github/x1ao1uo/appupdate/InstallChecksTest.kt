package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallChecksTest {

    private val certA = "cert-A".toByteArray()
    private val certB = "cert-B".toByteArray()
    private val certC = "cert-C".toByteArray()

    @Test
    fun packageNameMismatch() {
        assertFalse(InstallChecks.packageNameMismatch("io.github.x1ao1uo.appupdate", "io.github.x1ao1uo.appupdate"))
        assertTrue(InstallChecks.packageNameMismatch("com.other.app", "io.github.x1ao1uo.appupdate"))
    }

    @Test
    fun isDowngrade() {
        assertTrue(InstallChecks.isDowngrade(2L, 2L))
        assertTrue(InstallChecks.isDowngrade(2L, 3L))
        assertFalse(InstallChecks.isDowngrade(3L, 2L))
    }

    @Test
    fun signaturesMatchIdenticalSet() {
        assertTrue(InstallChecks.signaturesMatch(listOf(certA), listOf(certA), emptyList()))
    }

    @Test
    fun signaturesMatchDifferentCertFails() {
        assertFalse(InstallChecks.signaturesMatch(listOf(certB), listOf(certA), emptyList()))
    }

    @Test
    fun signaturesMatchMultiSignerOrderInsensitive() {
        assertTrue(InstallChecks.signaturesMatch(listOf(certB, certA), listOf(certA, certB), emptyList()))
    }

    @Test
    fun signaturesMatchSubsetFails() {
        assertFalse(InstallChecks.signaturesMatch(listOf(certA), listOf(certA, certB), emptyList()))
    }

    @Test
    fun signaturesMatchAllowsRotationHistory() {
        assertTrue(
            InstallChecks.signaturesMatch(
                archiveSigners = listOf(certB),
                installedSigners = listOf(certA),
                archiveHistory = listOf(certA, certB),
            ),
        )
    }

    @Test
    fun signaturesMatchEmptyFails() {
        assertFalse(InstallChecks.signaturesMatch(emptyList(), listOf(certA), emptyList()))
        assertFalse(InstallChecks.signaturesMatch(listOf(certA), emptyList(), emptyList()))
    }

    @Test
    fun signaturesMatchUnrelatedHistoryFails() {
        assertFalse(
            InstallChecks.signaturesMatch(
                archiveSigners = listOf(certB),
                installedSigners = listOf(certA),
                archiveHistory = listOf(certC, certB),
            ),
        )
    }
}
