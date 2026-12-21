package io.github.x1ao1uo.appupdate

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 版本清单来源。默认实现是 [HttpUpdateSource]；换成自己的 CDN、或直接返回本地文件都行。
 */
fun interface UpdateSource {
    /**
     * 返回 null 表示「拿不到」（断网、超时、非 200、响应过大、清单不合法），
     * [AppUpdate.check] 会把它呈现为 `Failed(InstallStatus.NETWORK_ERROR)`。
     * 想表达「已是最新」请返回一个版本号不高于本机的清单，而不是 null。
     */
    suspend fun fetch(): UpdateManifest?
}

/**
 * 用 `java.net.HttpURLConnection` 拉 JSON —— 不引 OkHttp，库保持零 HTTP 依赖。
 */
class HttpUpdateSource(
    private val url: String,
    private val timeoutMs: Int = 8_000,
) : UpdateSource {

    override suspend fun fetch(): UpdateManifest? = withContext(Dispatchers.IO) {
        val deadlineNanos = System.nanoTime() + timeoutMs.toLong() * TIMEOUT_MULTIPLIER * 1_000_000L
        var current = url
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            val connection = try {
                URL(current).openConnection() as HttpURLConnection
            } catch (t: Throwable) {
                return@withContext null
            }
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", "application/json")
                // 关掉 gzip：避免个别静态服务器给长度不一致的响应
                connection.setRequestProperty("Accept-Encoding", "identity")

                when (val code = connection.responseCode) {
                    in 300..399 -> {
                        val location = connection.getHeaderField("Location") ?: return@withContext null
                        current = resolveRedirect(current, location) ?: return@withContext null
                        redirects++
                    }

                    HttpURLConnection.HTTP_OK -> {
                        val text = readBody(connection, deadlineNanos) ?: return@withContext null
                        return@withContext ManifestJson.parse(text)
                    }

                    else -> return@withContext null
                }
            } catch (t: Throwable) {
                return@withContext null
            } finally {
                connection.disconnect()
            }
        }
        null
    }

    /** 按字节上限与截止时间读响应体；超限或超时返回 null。 */
    private fun readBody(connection: HttpURLConnection, deadlineNanos: Long): String? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        connection.inputStream.use { input ->
            while (true) {
                if (System.nanoTime() > deadlineNanos) return null
                val read = input.read(buffer)
                if (read < 0) break
                if (output.size() + read > MAX_BODY_BYTES) return null
                output.write(buffer, 0, read)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    companion object {
        private const val MAX_REDIRECTS = 3
        private const val MAX_BODY_BYTES = 64 * 1024
        private const val TIMEOUT_MULTIPLIER = 4L

        /** 解析重定向目标；拒绝 https→http 降级（返回 null）。 */
        internal fun resolveRedirect(current: String, location: String): String? {
            val base = URL(current)
            val resolved = URL(base, location)
            if (base.protocol.equals("https", ignoreCase = true) &&
                resolved.protocol.equals("http", ignoreCase = true)
            ) {
                return null
            }
            return resolved.toString()
        }
    }
}

/** 测试与调试用：直接给一个固定清单。 */
internal class FixedUpdateSource(private val manifest: UpdateManifest?) : UpdateSource {
    override suspend fun fetch(): UpdateManifest? = manifest
}
