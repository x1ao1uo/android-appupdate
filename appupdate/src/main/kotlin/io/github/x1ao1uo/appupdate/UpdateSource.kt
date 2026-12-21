package io.github.x1ao1uo.appupdate

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * 版本清单来源。默认实现是 [HttpUpdateSource]；换成自己的 CDN、或直接返回本地文件都行。
 */
fun interface UpdateSource {
    /** 返回 null 表示“拿不到”，调用方按“不更新”处理，不弹任何错误。 */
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
                        current = if (location.startsWith("http")) {
                            location
                        } else {
                            URL(URL(current), location).toString()
                        }
                        redirects++
                    }

                    HttpURLConnection.HTTP_OK -> {
                        val text = connection.inputStream.bufferedReader().use { it.readText() }
                        return@withContext ManifestJson.parse(text)
                    }

                    else -> {
                        if (code >= 500) {
                            // 5xx 视为暂时不可用，仍然按“不更新”处理
                        }
                        return@withContext null
                    }
                }
            } catch (t: Throwable) {
                return@withContext null
            } finally {
                connection.disconnect()
            }
        }
        null
    }

    private companion object {
        const val MAX_REDIRECTS = 3
    }
}

/** 测试与调试用：直接给一个固定清单。 */
internal class FixedUpdateSource(private val manifest: UpdateManifest?) : UpdateSource {
    override suspend fun fetch(): UpdateManifest? = manifest
}
