package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RobolectricSmokeTest {

    @Test
    fun applicationContextBoots() {
        assertNotNull(RuntimeEnvironment.getApplication())
    }
}
