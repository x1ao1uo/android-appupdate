package io.github.x1ao1uo.appupdate.sample

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.x1ao1uo.appupdate.AppUpdate
import io.github.x1ao1uo.appupdate.AppUpdateConfig
import io.github.x1ao1uo.appupdate.InstallStatus
import io.github.x1ao1uo.appupdate.UpdateState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * 验证夹具：不是示例 App，只用来证明「查 → 下 → 装 → 回执」这条链在真机上能走通。
 */
class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppUpdate.configure(AppUpdateConfig(manifestUrl = MANIFEST_URL))

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        status = TextView(this).apply { textSize = 14f }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(72), dp(20), dp(20))
            addView(
                status,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                Button(this@MainActivity).apply {
                    text = "check"
                    setOnClickListener { scope.launch { AppUpdate.check(this@MainActivity) } }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(24) },
            )
            addView(
                Button(this@MainActivity).apply {
                    text = "download"
                    setOnClickListener { AppUpdate.download(this@MainActivity) }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                Button(this@MainActivity).apply {
                    text = "retry install"
                    setOnClickListener { AppUpdate.install(this@MainActivity) }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        setContentView(container)

        scope.launch { AppUpdate.state.collect(::render) }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun render(state: UpdateState) {
        status.text = when (state) {
            is UpdateState.Idle -> "idle / already up to date"
            is UpdateState.Checking -> "checking…"
            is UpdateState.Available -> buildString {
                append("available: ").append(state.manifest.versionName.ifBlank { "${state.manifest.versionCode}" })
                if (state.forced) append("  (forced)")
                if (state.manifest.notes.isNotBlank()) append("\n").append(state.manifest.notes)
            }
            is UpdateState.Downloading -> {
                val percent = state.fraction?.let { "%.1f%%".format(it * 100) } ?: "?"
                "downloading $percent  (${state.downloadedBytes}/${state.totalBytes})"
            }
            is UpdateState.Verifying -> "verifying sha256 & signature…"
            is UpdateState.Installing -> "installer session committed, waiting for the system dialog…"
            is UpdateState.Installed -> "installed, now on versionCode ${state.versionCode}"
            is UpdateState.Failed -> buildString {
                append("failed: ").append(state.status.explain())
                if (!state.detail.isNullOrBlank()) append("\n").append(state.detail)
                if (state.status == InstallStatus.PERMISSION_REQUIRED) {
                    append("\n(tap here) ")
                    status.setOnClickListener {
                        AppUpdate.openUnknownSourcesSettings(this@MainActivity)
                    }
                }
            }
        }
    }

    private fun InstallStatus.explain(): String = when (this) {
        InstallStatus.SUCCESS -> "success"
        InstallStatus.PENDING_USER_ACTION -> "waiting for user confirmation"
        InstallStatus.ABORTED -> "user cancelled the installation"
        InstallStatus.BLOCKED -> "blocked by the system or device policy"
        InstallStatus.CONFLICT -> "version conflict with the installed package"
        InstallStatus.INCOMPATIBLE -> "apk is incompatible with this device"
        InstallStatus.INVALID -> "apk cannot be parsed"
        InstallStatus.TIMEOUT -> "install timed out, try again"
        InstallStatus.STORAGE -> "not enough storage"
        InstallStatus.FAILURE -> "install failed"
        InstallStatus.NOT_CONFIGURED -> "AppUpdate.configure() was not called"
        InstallStatus.NETWORK_ERROR -> "cannot read the update manifest"
        InstallStatus.DOWNLOAD_ERROR -> "download failed"
        InstallStatus.CHECKSUM_MISMATCH -> "sha256 mismatch"
        InstallStatus.SIGNATURE_MISMATCH -> "signature differs from the installed app"
        InstallStatus.PACKAGE_MISMATCH -> "apk belongs to another package"
        InstallStatus.DOWNGRADE -> "apk versionCode is not newer"
        InstallStatus.PERMISSION_REQUIRED -> "please allow installing unknown apps"
    }

    private companion object {
        // 换成你自己的清单地址；sample 不内置任何真实服务
        const val MANIFEST_URL = "https://example.com/latest.json"
    }
}
