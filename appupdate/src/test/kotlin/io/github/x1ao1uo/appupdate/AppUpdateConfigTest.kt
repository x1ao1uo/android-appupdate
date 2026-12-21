package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateConfigTest {

    @Test
    fun `keeps the 0_1_x four-argument JVM constructor`() {
        val ctor = AppUpdateConfig::class.java.getConstructor(
            String::class.java,
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        val config = ctor.newInstance("https://example.com/latest.json", 8_000, true, false)

        assertEquals("https://example.com/latest.json", config.manifestUrl)
        assertEquals(8_000, config.timeoutMs)
        assertTrue(config.allowedOverMetered)
        assertTrue(config.allowedOverRoaming)
        assertEquals(false, config.autoInstall)
    }
}
