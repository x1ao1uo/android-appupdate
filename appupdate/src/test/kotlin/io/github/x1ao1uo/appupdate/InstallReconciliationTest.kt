package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallReconciliationTest {

    @Test
    fun `installedAtOrAboveTargetCountsAsInstalled`() {
        assertTrue(InstallReconciliation.isInstalled(targetCode = 9, installedCode = 9))
        assertTrue(InstallReconciliation.isInstalled(targetCode = 9, installedCode = 10))
    }

    @Test
    fun `belowTargetIsNotInstalled`() {
        assertFalse(InstallReconciliation.isInstalled(targetCode = 9, installedCode = 8))
    }

    @Test
    fun `noTrackedInstallIsNotInstalled`() {
        assertFalse(InstallReconciliation.isInstalled(targetCode = 0, installedCode = 9))
    }

    @Test
    fun `failureReceiptAfterSystemReplaceIsStale`() {
        // 真实事故：库里提交了会话，用户改点系统下载通知装好了，在途会话回 FAILURE_ABORTED。
        // 此时记账本已被对账清空(targetCode=0)，这条失败必须丢掉，不能弹「升级失败」。
        assertTrue(
            InstallReconciliation.isStale(
                status = InstallStatus.ABORTED,
                targetCode = 0,
                sessionId = 42,
                trackedSessionId = 0,
            ),
        )
    }

    @Test
    fun `realFailureDuringTrackedInstallIsReported`() {
        assertFalse(
            InstallReconciliation.isStale(
                status = InstallStatus.BLOCKED,
                targetCode = 9,
                sessionId = 42,
                trackedSessionId = 42,
            ),
        )
    }

    @Test
    fun `otherSessionReceiptIsStale`() {
        assertTrue(
            InstallReconciliation.isStale(
                status = InstallStatus.CONFLICT,
                targetCode = 9,
                sessionId = 41,
                trackedSessionId = 42,
            ),
        )
    }

    @Test
    fun `successReceiptWithoutJournalIsAccepted`() {
        assertFalse(
            InstallReconciliation.isStale(
                status = InstallStatus.SUCCESS,
                targetCode = 0,
                sessionId = 42,
                trackedSessionId = 0,
            ),
        )
    }
}
