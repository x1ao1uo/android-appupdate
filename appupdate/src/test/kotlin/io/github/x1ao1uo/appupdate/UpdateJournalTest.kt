package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class UpdateJournalTest {

    private lateinit var journal: UpdateJournal

    @Before
    fun setUp() {
        journal = UpdateJournal(RuntimeEnvironment.getApplication())
        journal.clear()
    }

    @Test
    fun beginInstallWritesTargetAndClearsDownload() {
        journal.beginDownload(42L, """{"versionCode":2}""")

        journal.beginInstall(2L, 7)

        assertEquals(2L, journal.targetCode)
        assertEquals(7, journal.sessionId)
        assertEquals(-1L, journal.downloadId)
        assertNull(journal.manifestJson)
    }

    @Test
    fun beginDownloadWritesIdAndManifest() {
        journal.beginDownload(42L, """{"versionCode":2}""")

        assertEquals(42L, journal.downloadId)
        assertEquals("""{"versionCode":2}""", journal.manifestJson)
    }

    @Test
    fun markInstalledWritesMarkAndClearsRecords() {
        journal.beginInstall(2L, 7)
        journal.beginDownload(42L, """{"versionCode":2}""")

        journal.markInstalled(2L)

        assertEquals(2L, journal.installedVersionCode)
        assertEquals(0L, journal.targetCode)
        assertEquals(0, journal.sessionId)
        assertEquals(-1L, journal.downloadId)
        assertNull(journal.manifestJson)
    }

    @Test
    fun clearResetsEverything() {
        journal.beginInstall(2L, 7)
        journal.beginDownload(42L, """{"versionCode":2}""")
        journal.markInstalled(2L)

        journal.clear()

        assertEquals(0L, journal.targetCode)
        assertEquals(0, journal.sessionId)
        assertEquals(-1L, journal.downloadId)
        assertNull(journal.manifestJson)
        assertEquals(0L, journal.installedVersionCode)
    }
}
