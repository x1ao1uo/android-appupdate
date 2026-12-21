package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

class InstallResultReceiverTest {

    @Test
    fun `receiver stays instantiable by the system via manifest class name`() {
        val clazz = Class.forName("io.github.x1ao1uo.appupdate.InstallResultReceiver")
        assertTrue(Modifier.isPublic(clazz.modifiers))
    }
}
