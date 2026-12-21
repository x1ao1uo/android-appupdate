package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateStateTest {

    @Test
    fun `fraction is clamped and null when total is unknown`() {
        assertEquals(0.5f, UpdateState.Downloading(50, 100).fraction)
        assertEquals(1f, UpdateState.Downloading(120, 100).fraction)
        assertEquals(0f, UpdateState.Downloading(-5, 100).fraction)
        assertNull(UpdateState.Downloading(10, 0).fraction)
    }

    @Test
    fun `available carries the forced flag`() {
        val manifest = UpdateManifest(versionCode = 2, apkUrl = "http://h/a.apk")

        val state = UpdateState.Available(manifest, forced = true)

        assertEquals(manifest, state.manifest)
        assertEquals(true, state.forced)
    }
}
