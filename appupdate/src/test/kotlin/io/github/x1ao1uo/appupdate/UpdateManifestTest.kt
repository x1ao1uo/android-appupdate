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

    @Test
    fun `parse rejects blank or non-http apkUrl`() {
        assertNull(ManifestJson.parse("""{"versionCode":6,"apkUrl":""}"""))
        assertNull(ManifestJson.parse("""{"versionCode":6,"apkUrl":"ftp://x/a.apk"}"""))
        assertNull(ManifestJson.parse("""{"versionCode":6,"apkUrl":"not-a-url"}"""))
        assertEquals(
            "https://h/a.apk",
            ManifestJson.parse("""{"versionCode":6,"apkUrl":"https://h/a.apk"}""")?.apkUrl,
        )
        assertEquals(
            "http://h/a.apk",
            ManifestJson.parse("""{"versionCode":6,"apkUrl":"http://h/a.apk"}""")?.apkUrl,
        )
    }

    /** 真实发布产物：zcgl 的 tools/gen-manifest.sh 生成，逐字节贴进来当契约夹具。 */
    @Test
    fun `parses real published manifest`() {
        val json = """
            {
              "versionCode": 1,
              "versionName": "0.1.0",
              "apkUrl": "http://120.76.56.33:2828/zcgl/app/zcgl-0.1.0.apk",
              "sha256": "905fafa45076b80dcf1463caf2db8f19f47d4dde76bd660d072d655484c4abe9",
              "sizeBytes": 3389855,
              "notes": "首个接入在线更新能力的版本：下载走系统 DownloadManager，安装走 PackageInstaller 会话，安装结果可回传。",
              "minSupportedVersionCode": 0
            }
        """.trimIndent()

        val manifest = ManifestJson.parse(json)

        assertEquals(1L, manifest?.versionCode)
        assertEquals("0.1.0", manifest?.versionName)
        assertEquals("http://120.76.56.33:2828/zcgl/app/zcgl-0.1.0.apk", manifest?.apkUrl)
        assertEquals(3389855L, manifest?.sizeBytes)
        assertFalse(manifest!!.forcesUpdate(1))
        assertTrue(manifest.isNewerThan(0))
    }
}
