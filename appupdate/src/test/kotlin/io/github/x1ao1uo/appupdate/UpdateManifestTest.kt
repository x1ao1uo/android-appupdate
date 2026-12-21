package io.github.x1ao1uo.appupdate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestTest {

    @Test
    fun `parses full json`() {
        val json = """
            {
              "versionCode": 12,
              "versionName": "0.2.0",
              "apkUrl": "http://host/app.apk",
              "sha256": "abc",
              "sizeBytes": 1024,
              "notes": "修了什么",
              "minSupportedVersionCode": 8
            }
        """.trimIndent()

        val manifest = ManifestJson.parse(json)

        assertEquals(12L, manifest?.versionCode)
        assertEquals("0.2.0", manifest?.versionName)
        assertEquals("http://host/app.apk", manifest?.apkUrl)
        assertEquals("abc", manifest?.sha256)
        assertEquals(1024L, manifest?.sizeBytes)
        assertEquals(8L, manifest?.minSupportedVersionCode)
    }

    @Test
    fun `sha256 and notes are optional`() {
        val manifest = ManifestJson.parse("""{"versionCode":3,"apkUrl":"http://h/a.apk"}""")

        assertEquals(3L, manifest?.versionCode)
        assertNull(manifest?.sha256)
        assertEquals("", manifest?.notes)
        assertEquals(0L, manifest?.minSupportedVersionCode)
    }

    @Test
    fun `unknown fields are ignored`() {
        val json = """{"versionCode":4,"apkUrl":"http://h/a.apk","rollout":30,"channel":"beta"}"""

        assertEquals(4L, ManifestJson.parse(json)?.versionCode)
    }

    @Test
    fun `broken payload yields null instead of throwing`() {
        assertNull(ManifestJson.parse(null))
        assertNull(ManifestJson.parse(""))
        assertNull(ManifestJson.parse("<html>404</html>"))
        assertNull(ManifestJson.parse("{not json"))
        // 缺 apkUrl 属于契约违约，同样按“没有更新”处理
        assertNull(ManifestJson.parse("""{"versionCode":5}"""))
    }

    @Test
    fun `version comparison`() {
        val manifest = UpdateManifest(versionCode = 10, apkUrl = "http://h/a.apk")

        assertTrue(manifest.isNewerThan(9))
        assertFalse(manifest.isNewerThan(10))
        assertFalse(manifest.isNewerThan(11))
    }

    @Test
    fun `force update when installed version is below the floor`() {
        val manifest = UpdateManifest(
            versionCode = 10,
            apkUrl = "http://h/a.apk",
            minSupportedVersionCode = 7,
        )

        assertTrue(manifest.forcesUpdate(6))
        assertFalse(manifest.forcesUpdate(7))
        assertFalse(manifest.forcesUpdate(9))
    }
}
