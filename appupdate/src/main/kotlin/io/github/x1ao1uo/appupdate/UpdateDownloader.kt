package io.github.x1ao1uo.appupdate

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import java.io.File

/**
 * 下载交给系统的 [DownloadManager]：通知栏、断点续传、进程被杀后继续，都由系统负责。
 */
internal class UpdateDownloader(private val context: Context) {

    data class Progress(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val status: Int,
    )

    private val manager: DownloadManager
        get() = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun enqueue(manifest: UpdateManifest): Long {
        val request = DownloadManager.Request(Uri.parse(manifest.apkUrl)).apply {
            val label = manifest.versionName.ifBlank { manifest.versionCode.toString() }
            setTitle("Update $label")
            if (manifest.notes.isNotBlank()) setDescription(manifest.notes.take(120))
            setMimeType(APK_MIME_TYPE)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            // 产品决定：不做任何网络类型限制，移动网络、漫游都直接下，别让用户「等 Wi-Fi」。
            setAllowedOverMetered(true)
            setAllowedOverRoaming(true)
            setDestinationInExternalFilesDir(
                context,
                Environment.DIRECTORY_DOWNLOADS,
                "update-${manifest.versionCode}.apk",
            )
        }
        return manager.enqueue(request)
    }

    /**
     * 轮询进度直到下载结束（成功/失败/暂停）。失败时最后一个元素 status 为
     * [DownloadManager.STATUS_FAILED]。
     */
    fun progress(id: Long): Flow<Progress> = flow {
        while (currentCoroutineContext().isActive) {
            val snapshot = query(id)
            if (snapshot == null) {
                emit(Progress(0, 0, DownloadManager.STATUS_FAILED))
                break
            }
            emit(Progress(snapshot.downloadedBytes, snapshot.totalBytes, snapshot.status))
            val finished = snapshot.status != DownloadManager.STATUS_PENDING &&
                snapshot.status != DownloadManager.STATUS_RUNNING
            if (finished) break
            delay(POLL_INTERVAL_MS)
        }
    }

    /** 下载成功时返回落地文件；否则 null。 */
    fun completedFile(id: Long): File? {
        val snapshot = query(id) ?: return null
        if (snapshot.status != DownloadManager.STATUS_SUCCESSFUL) return null
        val localUri = snapshot.localUri ?: return null
        val uri = Uri.parse(localUri)
        return if (uri.scheme == "file") uri.path?.let(::File) else null
    }

    /** 下载失败时系统的原因码（[DownloadManager.COLUMN_REASON]），查不到就是 0。 */
    fun failureReason(id: Long): Int = query(id)?.reason ?: 0

    private fun query(id: Long): Snapshot? {
        val query = DownloadManager.Query().setFilterById(id)
        manager.query(query).use { cursor ->
            if (cursor == null || !cursor.moveToFirst()) return null
            return Snapshot(
                status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                downloadedBytes = cursor.getLong(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                ).coerceAtLeast(0L),
                totalBytes = cursor.getLong(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                ).coerceAtLeast(0L),
                localUri = cursor.getString(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI),
                ),
                reason = runCatching {
                    cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                }.getOrDefault(0),
            )
        }
    }

    private data class Snapshot(
        val status: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val localUri: String?,
        val reason: Int,
    )

    private companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val POLL_INTERVAL_MS = 300L
    }
}
