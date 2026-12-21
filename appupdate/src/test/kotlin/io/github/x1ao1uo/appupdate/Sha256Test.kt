package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class Sha256Test {

    @Test
    fun `matches the published digest of abc`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.ofBytes("abc".toByteArray()),
        )
    }

    @Test
    fun `empty input has the well known digest`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Sha256.ofBytes(ByteArray(0)),
        )
    }

    @Test
    fun `file digest equals byte digest`() {
        val file = File.createTempFile("appupdate", ".bin").apply {
            writeBytes("abc".toByteArray())
            deleteOnExit()
        }

        assertEquals(Sha256.ofBytes("abc".toByteArray()), Sha256.ofFile(file))
    }

    @Test
    fun `missing file yields null`() {
        assertNull(Sha256.ofFile(File("/definitely/not/here.apk")))
    }
}
