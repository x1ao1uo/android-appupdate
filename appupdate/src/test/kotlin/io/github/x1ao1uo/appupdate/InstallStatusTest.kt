package io.github.x1ao1uo.appupdate

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Test

class InstallStatusTest {

    @Test
    fun `maps every documented installer status`() {
        assertEquals(
            InstallStatus.SUCCESS,
            InstallStatus.fromPackageInstaller(PackageInstaller.STATUS_SUCCESS),
        )
        assertEquals(
            InstallStatus.PENDING_USER_ACTION,
            InstallStatus.fromPackageInstaller(PackageInstaller.STATUS_PENDING_USER_ACTION),
        )
        assertEquals(
            InstallStatus.ABORTED,
            InstallStatus.fromPackageInstaller(PackageInstaller.STATUS_FAILURE_ABORTED),
        )
        assertEquals(
            InstallStatus.BLOCKED,
            InstallStatus.fromPackageInstaller(PackageInstaller.STATUS_FAILURE_BLOCKED),
        )
        assertEquals(
            InstallStatus.CONFLICT,
            InstallStatus.fromPackageInstaller(PackageInstaller.STATUS_FAILURE_CONFLICT),
        )
        assertEquals(
            InstallStatus.INCOMPATIBLE,
            InstallStatus.fromPackageInstaller(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE),
        )
    }

    @Test
    fun `invalid and storage have their own reasons`() {
        assertEquals(
            InstallStatus.INVALID,
            InstallStatus.fromPackageInstaller(PackageInstaller.STATUS_FAILURE_INVALID),
        )
        assertEquals(
            InstallStatus.STORAGE,
            InstallStatus.fromPackageInstaller(PackageInstaller.STATUS_FAILURE_STORAGE),
        )
    }

    @Test
    fun `unknown status falls back to generic failure`() {
        assertEquals(InstallStatus.FAILURE, InstallStatus.fromPackageInstaller(-12345))
    }

    @Test
    fun `timeout has its own reason`() {
        assertEquals(
            InstallStatus.TIMEOUT,
            InstallStatus.fromPackageInstaller(PackageInstaller.STATUS_FAILURE_TIMEOUT),
        )
    }
}
