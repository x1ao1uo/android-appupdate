# android-appupdate

[![JitPack](https://jitpack.io/v/x1ao1uo/android-appupdate.svg)](https://jitpack.io/#x1ao1uo/android-appupdate)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

> Minimal Android in-app update library. `DownloadManager` downloads, `PackageInstaller` installs, and **you actually get the result**.
> 一个只做应用升级的纯库：系统下载器 + `PackageInstaller` 会话，失败原因可枚举，零 UI 依赖。

[中文](#中文) · [English](#english) · [Changelog](CHANGELOG.md)

---

## 中文

### 为什么还要再造一个

现成的更新库（`azhon/AppUpdate`、`jenly1314/AppUpdater` 等）都停在「下载完 → `ACTION_VIEW` 拉起系统安装器」：用户点了取消、签名冲突、空间不足，你的 App 一概不知道。这个库补的正是那一环，并且把另外几个坑一起填了：

| | 本库 | 常见做法 |
| --- | --- | --- |
| 安装 | `PackageInstaller` 会话 + 静态 receiver，**拿得到结果** | 一次 `ACTION_VIEW`，无结果 |
| 结果粒度 | 取消 / 被拦 / 冲突 / 不兼容 / 超时 / 包损坏 / 空间不足，逐项可读 | 只有「成功/没成功」甚至没有 |
| 下载 | 系统 `DownloadManager`：通知栏、断点续传、进程被杀继续 | 自己 `HttpURLConnection` + 协程，杀进程即断 |
| 完整性 | SHA-256 + APK 签名主体双校验（支持签名轮换） | 最多比 MD5 判「是否已下过」 |
| 安全 | 不动全局 TLS 配置；拒绝 https→http 降级 | 有的库用 `trustAllHosts()` 关掉全进程证书校验 |
| UI | 零 UI 依赖，只给 `StateFlow` | 自带自绘对话框，和 M3 打架 |
| 依赖 | `coroutines` + `serialization`，无 OkHttp / 无 Hilt / 无 Compose | 常带一整套下载框架 |

**能力边界（不吹）**：普通签名应用**不能**静默安装，系统一定会弹一次确认页——这是 Android 的设计，不是本库的缺陷。静默安装需要系统签名、Device Owner 或 root/Shizuku。

变更记录见 [CHANGELOG.md](CHANGELOG.md)。

### 环境要求

- 消费方：Kotlin 编译器 ≥ 2.1（库与依赖的 metadata 都是 2.2.0）、`compileSdk ≥ 34`、`minSdk 24`；已用 AGP 9.5.x 自带 Kotlin 2.2.10 + compileSdk 34 实测
- 源码构建：JDK 21（Kotlin 工具链 21 + `-Xjdk-release=17`）、AGP 9.5.x、Kotlin 2.2.10（AGP 自带）

### 接入

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

// app/build.gradle.kts
dependencies {
    implementation("com.github.x1ao1uo:android-appupdate:0.2.2")
}
```

坐标 `com.github.x1ao1uo:android-appupdate:0.2.2`（JitPack 会把 `<user>/<repo>` 折叠成 `com.github.<user>:<repo>`，模块名不进商品坐标）。`minSdk 24`。库清单已带 `INTERNET` 与 `REQUEST_INSTALL_PACKAGES`，无需重复声明。

### 快速开始

```kotlin
// Application.onCreate()
AppUpdate.configure(
    this,
    AppUpdateConfig(manifestUrl = "https://your.host/app/latest.json"),
)

// 任意位置（Activity / ViewModel / Service）
lifecycleScope.launch {
    AppUpdate.check(context)          // 有新版本 → state 变 Available
}

// UI 里订阅（collect 是挂起函数，要放在协程里）
lifecycleScope.launch {
    AppUpdate.state.collect { state ->
        when (state) {
            is UpdateState.Available -> showDialog(state.manifest.versionName, state.forced)
            is UpdateState.Downloading -> showProgress(state.fraction)
            is UpdateState.Installed -> toast("已更新到 ${state.versionCode}")
            is UpdateState.Failed -> showError(state.status)   // 枚举，直接 when
            else -> Unit
        }
    }
}

AppUpdate.download(context)          // 先 check 出 Available，再 download：下载 → 校验 → 自动进安装
AppUpdate.cancel()                   // 取消在途下载（Downloading / Verifying 回到 Idle）
```

`Failed.status` 里的 `PERMISSION_REQUIRED` 表示用户没开「安装未知应用」：

```kotlin
AppUpdate.openUnknownSourcesSettings(context)
```

`autoInstall = false` 时，下载完成后状态回到 `Available`，由宿主自己触发安装（失败后重试同理）：

```kotlin
AppUpdate.install(context)
```

**App 在后台时**：系统确认页会被后台启动限制（BAL）拦下，库不会强行拉起；确认页 Intent 会保留下来，宿主在 `onResume` 里兜底拉起：

```kotlin
override fun onResume() {
    super.onResume()
    AppUpdate.consumePendingUserAction()?.let { startActivity(it) }
}
```

### 清单格式

```json
{
  "versionCode": 2,
  "versionName": "0.2.0",
  "apkUrl": "https://your.host/app/app-0.2.0.apk",
  "sha256": "…",                     // 可选，给了就强校验
  "sizeBytes": 2813456,              // 可选，仅用于展示
  "notes": "修了什么",                // 可选
  "minSupportedVersionCode": 0       // 可选，低于它的版本视为强制更新
}
```

- 未知字段忽略；`apkUrl` 必须是 `http://` 或 `https://` 地址，否则整份清单视为无效。
- 清单不可用（断网、超时、非 200、响应超过 64KB、JSON 解析失败）时 `check()` 返回 null 并把状态置为 `Failed(NETWORK_ERROR)`，**不会崩**——要不要提示由宿主的 `when` 决定。
- 整体超时是 `timeoutMs × 4`（默认 32 秒）；重定向最多 3 次，且拒绝 `https → http` 的降级。
- 清单地址建议 `Cache-Control: no-store`，否则用户拿到旧清单永远不提示更新。
- **只认上面这一套字段**。XUpdate 的 `Code / UpdateStatus / VersionCode / DownloadUrl / ApkSize(KiB) / ApkMd5` 不支持，也不做别名兼容：那套没有「最低可运行版本」概念，强制只能是全员强制，且 `ApkSize` 单位是 KiB、校验是 MD5，与本库的 `minSupportedVersionCode` + SHA-256 语义不同。要复用旧清单请先在服务端转换一次。

### API

| 符号 | 说明 |
| --- | --- |
| `AppUpdate.configure(context, config)` | 初始化并立刻做进程恢复（推荐） |
| `AppUpdate.configure(config)` | 仅初始化；进程恢复在首次 `check` 时进行 |
| `AppUpdate.state` | `StateFlow<UpdateState>`，唯一状态出口 |
| `suspend AppUpdate.check(context)` | 拉清单并比版本；失败置 `Failed(NETWORK_ERROR)` |
| `AppUpdate.download(context)` | 先 `check` 出 `Available`，再下载；完成时按配置自动安装；重复调用会取消上一轮 |
| `AppUpdate.cancel()` | 取消在途下载（`Downloading`/`Verifying` → `Idle`；`Installing` 不可取消） |
| `AppUpdate.install(context)` | 安装已下载的包（`autoInstall = false` 或失败重试时调） |
| `AppUpdate.openUnknownSourcesSettings(context)` | 引导开「安装未知应用」 |
| `AppUpdate.consumePendingUserAction()` | 取系统确认页 Intent（库已尝试自动拉起；App 在后台时由宿主 `onResume` 兜底） |
| `AppUpdate.reset()` | 回到 `Idle`，取消在途下载 |
| `AppUpdate.setSource(UpdateSource)` | 换掉默认 HTTP 清单来源（自建 CDN / 测试夹具），与 `configure` 调用顺序无关 |
| `AppUpdate.source(UpdateSource)` | 已弃用，等价于 `setSource` |

`AppUpdateConfig` 字段：

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `manifestUrl` | 必填 | 版本清单地址 |
| `timeoutMs` | `8000` | 拉清单的读/连超时，毫秒；整体超时是它的 4 倍 |
| `verifySha256` | `true` | 清单给了 `sha256` 时是否强校验（关掉只为调试） |
| `autoInstall` | `true` | 下载完成是否自动进入安装 |
| `allowedOverMetered` | `true` | 是否允许走移动网络下载 |
| `allowedOverRoaming` | `true` | 是否允许漫游时下载 |

### InstallStatus 对照表

| 状态 | 含义 | 出现阶段 | 会出现在 `Failed`？ | 建议动作 |
| --- | --- | --- | --- | --- |
| `SUCCESS` | 装完了 | 安装回执 | 否（进 `Installed`） | 提示已更新 |
| `PENDING_USER_ACTION` | 系统已弹确认页，等用户点 | 安装回执 | 仅确认页 Intent 缺失时 | 一般不用处理；进 `Failed` 时提示重试 |
| `ABORTED` | 用户取消安装 | 安装回执 | 是 | 提示已取消，可重试 `install()` |
| `BLOCKED` | 被系统或设备策略拦下 | 安装回执 | 是 | 引导设置或联系管理员 |
| `CONFLICT` | 与已装包冲突 | 安装回执 | 是 | 提示重新下载 / 卸载重装 |
| `INCOMPATIBLE` | 与本机不兼容（minSdk、ABI） | 安装回执 | 是 | 提示设备不支持 |
| `TIMEOUT` | 安装会话超时（API 34+） | 安装回执 | 是 | 提示重试 |
| `INVALID` | APK 解析失败 / 包损坏 | 安装前校验 / 安装回执 | 是 | 重新下载 |
| `STORAGE` | 存储空间不足 | 安装回执 | 是 | 提示清理空间后重试 |
| `FAILURE` | 其余失败的兜底（含未捕获异常） | 任意阶段 | 是 | 看 `detail` 日志定位，提示重试 |
| `NOT_CONFIGURED` | 没调用 `AppUpdate.configure` | `check` / `download` | 是 | 检查初始化 |
| `NETWORK_ERROR` | 拉清单失败（断网、超时、非 200、超 64KB、清单不合法） | `check` | 是 | 静默或提示网络，稍后重试 |
| `DOWNLOAD_ERROR` | 下载失败 / 下完拿不到文件 | 下载 | 是 | 看 `detail` 里的系统原因码，提示重试 |
| `CHECKSUM_MISMATCH` | SHA-256 与清单不符 | 安装前校验 | 是 | 重新下载 |
| `SIGNATURE_MISMATCH` | 签名与已装包不一致 | 安装前校验 | 是 | 提示渠道不一致 / 重新下载 |
| `PACKAGE_MISMATCH` | APK 包名不是本应用 | 安装前校验 | 是 | 重新下载 |
| `DOWNGRADE` | APK versionCode 不大于本机 | 安装前校验 | 是 | 已是最新，忽略 |
| `PERMISSION_REQUIRED` | 用户没开「安装未知应用」 | 安装前 | 是 | `AppUpdate.openUnknownSourcesSettings(context)` |

### 状态机

```
Idle ──check──▶ Checking ──▶ Available ──download──▶ Downloading ──▶ Verifying ──▶ Installing ──系统回执──▶ Installed
  ▲                │            ▲                        │              │              │
  │                ├─ 已是最新 ──┘                        │              │              └─ 失败回执 ─▶ Failed(status)
  │                └─ 失败 ─▶ Failed(NETWORK_ERROR)      └─ 失败 ─▶ Failed(DOWNLOAD_ERROR)
  └────────────────────────────── reset()：取消在途下载，回到 Idle ─────────────────────────────────────┘
```

- `autoInstall = false`：下载完成后回到 `Available`，宿主调 `install()`。
- APK 被保留时（用户取消、未开安装权限等），`Failed` 后可调 `install()` 重试。
- 下载/安装进行中时 `check()` 被忽略；并发 `check()` 合并为一次请求。

### 装完之后的「结果认定」

系统的安装结果是**不可靠的**：提交 `PackageInstaller` 会话之后，进程随时会被杀掉（换包必然杀），
用户还可能不走库弹的确认页、而是点系统下载通知用系统安装器装好。这两种情况都会给在途会话回
`FAILURE_ABORTED` 之类的回执——照单全收就会把成功的升级报成失败。

所以库在提交会话前记一笔账（目标 `versionCode` + 会话 id），并在 `configure(context, config)`（以及首次 `check`）时做进程恢复：

1. **已装待确认**：安装回执认出的「已装」会写成标记，宿主下次进来读到 `Installed` 后清除——不丢，也不重复弹。
2. **在途安装对账**：已装版本号 ≥ 目标 → 判定 `Installed`，清账，**忽略任何失败回执**；没有在途记录、或会话 id 对不上的失败回执直接丢弃（成功回执仍然认）。
3. **在途下载续接**：记账本里还有下载 id 时，按系统下载的实际状态续上——进行中重新订阅进度、已成功直接走校验安装（遵守 `autoInstall`）、已失败清记录报 `DOWNLOAD_ERROR`。
4. **孤儿 APK 清理**：下载目录里没有记账的 `update-*.apk` 会被删掉。

### ProGuard / R8

库自带 consumer rules（保留 `InstallResultReceiver`）；序列化规则由 kotlinx-serialization 自带。**消费方无需额外配置。**

### 弃用策略

0.x 小版本内只新增、不改名；删除或改名任何公开符号前，至少保留一个小版本的 `@Deprecated` 过渡。

### 目录

```
appupdate/   库本体（唯一发布物）
sample/      验证夹具：check / download / retry install 三个按钮 + 一行状态文本，不发布。
             真机验证前先把 MainActivity 里的 MANIFEST_URL 改成自建清单服务地址，见 sample/README.md。
```

构建：`./gradlew :appupdate:testDebugUnitTest :appupdate:lintRelease :appupdate:assembleRelease`

---

## English

### Why another update library

The existing libraries (`azhon/AppUpdate`, `jenly1314/AppUpdater`, …) stop at "download done → `ACTION_VIEW` opens the system installer": your app never learns whether the user cancelled, hit a signature conflict, or ran out of storage. This library fills exactly that gap, plus a few related ones:

| | This library | Typical approach |
| --- | --- | --- |
| Install | `PackageInstaller` session + static receiver, **result delivered** | one `ACTION_VIEW`, no result |
| Result granularity | cancelled / blocked / conflict / incompatible / timed out / invalid / storage, one enum each | success-or-not, or nothing |
| Download | system `DownloadManager`: notification, resume, survives process death | own `HttpURLConnection` + coroutines, dies with the process |
| Integrity | SHA-256 + APK signing certificate (rotation-aware) | at most MD5 to tell "downloaded before" |
| Security | never touches global TLS config; rejects https→http redirects | some libraries call `trustAllHosts()` |
| UI | zero UI dependencies, just `StateFlow` | ships its own dialog, fights Material 3 |
| Dependencies | `coroutines` + `serialization`; no OkHttp / Hilt / Compose | a whole download framework |

**Honest limit:** a regularly signed app **cannot** install silently — the system always shows one confirmation. That is Android's design, not a defect of this library. Silent install needs a platform signature, Device Owner, or root/Shizuku.

See [CHANGELOG.md](CHANGELOG.md) for changes.

### Requirements

- Consumer: Kotlin compiler ≥ 2.1 (the library and its dependencies all carry metadata 2.2.0), `compileSdk ≥ 34`, `minSdk 24`; tested with AGP 9.5.x built-in Kotlin 2.2.10 + compileSdk 34
- Building from source: JDK 21 (Kotlin toolchain 21 + `-Xjdk-release=17`), AGP 9.5.x, Kotlin 2.2.10 (the one AGP ships)

### Setup

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

// app/build.gradle.kts
dependencies {
    implementation("com.github.x1ao1uo:android-appupdate:0.2.2")
}
```

Coordinate `com.github.x1ao1uo:android-appupdate:0.2.2` (JitPack folds `<user>/<repo>` into `com.github.<user>:<repo>`; the module name is not part of the coordinate). `minSdk 24`. The library manifest already declares `INTERNET` and `REQUEST_INSTALL_PACKAGES` — no need to repeat them.

### Quick start

```kotlin
// Application.onCreate()
AppUpdate.configure(
    this,
    AppUpdateConfig(manifestUrl = "https://your.host/app/latest.json"),
)

// anywhere (Activity / ViewModel / Service)
lifecycleScope.launch {
    AppUpdate.check(context)          // newer version → state becomes Available
}

// subscribe in UI (collect is suspending, so run it in a coroutine)
lifecycleScope.launch {
    AppUpdate.state.collect { state ->
        when (state) {
            is UpdateState.Available -> showDialog(state.manifest.versionName, state.forced)
            is UpdateState.Downloading -> showProgress(state.fraction)
            is UpdateState.Installed -> toast("Updated to ${state.versionCode}")
            is UpdateState.Failed -> showError(state.status)   // enum, just when on it
            else -> Unit
        }
    }
}

AppUpdate.download(context)          // call check() first to reach Available; download → verify → auto install
AppUpdate.cancel()                   // cancel an in-flight download (Downloading / Verifying → Idle)
```

`Failed.status == PERMISSION_REQUIRED` means the user hasn't allowed "install unknown apps":

```kotlin
AppUpdate.openUnknownSourcesSettings(context)
```

With `autoInstall = false`, the state returns to `Available` after the download finishes and the host triggers the install itself (same for retrying after a failure):

```kotlin
AppUpdate.install(context)
```

**When the app is in the background:** the system confirmation page is blocked by background activity launch (BAL) limits — the library will not force it. The confirmation intent is kept; consume it when the host resumes:

```kotlin
override fun onResume() {
    super.onResume()
    AppUpdate.consumePendingUserAction()?.let { startActivity(it) }
}
```

### Manifest format

```json
{
  "versionCode": 2,
  "versionName": "0.2.0",
  "apkUrl": "https://your.host/app/app-0.2.0.apk",
  "sha256": "…",                     // optional; verified when present
  "sizeBytes": 2813456,              // optional, display only
  "notes": "what changed",           // optional
  "minSupportedVersionCode": 0       // optional; versions below it are forced updates
}
```

- Unknown fields are ignored; `apkUrl` must be an `http://` or `https://` URL, otherwise the whole manifest is treated as invalid.
- When the manifest is unavailable (offline, timeout, non-200, body over 64 KB, invalid JSON) `check()` returns null and sets `Failed(NETWORK_ERROR)` — it never crashes; whether to show anything is the host's `when`.
- The overall timeout is `timeoutMs × 4` (32 s by default); at most 3 redirects, and `https → http` downgrades are rejected.
- Serve the manifest with `Cache-Control: no-store`, or users may keep seeing a stale manifest.
- **Only the keys above are supported.** The XUpdate schema (`Code / UpdateStatus / VersionCode / DownloadUrl / ApkSize` in KiB, `ApkMd5`) is deliberately **not** aliased: it has no "minimum supported version" concept and checks MD5, not SHA-256. Convert old manifests on the server first.

### API

| Symbol | Description |
| --- | --- |
| `AppUpdate.configure(context, config)` | Initialize and run process recovery immediately (recommended) |
| `AppUpdate.configure(config)` | Initialize only; process recovery happens on the first `check` |
| `AppUpdate.state` | `StateFlow<UpdateState>`, the single state output |
| `suspend AppUpdate.check(context)` | Fetch manifest and compare versions; failures set `Failed(NETWORK_ERROR)` |
| `AppUpdate.download(context)` | Requires `Available` from `check`; downloads and (per config) installs; a repeated call cancels the previous one |
| `AppUpdate.cancel()` | Cancel an in-flight download (`Downloading`/`Verifying` → `Idle`; `Installing` cannot be cancelled) |
| `AppUpdate.install(context)` | Install the downloaded package (for `autoInstall = false` or retrying after failure) |
| `AppUpdate.openUnknownSourcesSettings(context)` | Open the "install unknown apps" settings |
| `AppUpdate.consumePendingUserAction()` | Take the system confirmation intent (the library tries to launch it; hosts recover it in `onResume` when backgrounded) |
| `AppUpdate.reset()` | Back to `Idle`, cancels any in-flight download |
| `AppUpdate.setSource(UpdateSource)` | Replace the default HTTP manifest source (CDN / test fixture); order relative to `configure` does not matter |
| `AppUpdate.source(UpdateSource)` | Deprecated alias of `setSource` |

`AppUpdateConfig` fields:

| Field | Default | Description |
| --- | --- | --- |
| `manifestUrl` | required | Manifest URL |
| `timeoutMs` | `8000` | Connect/read timeout for the manifest, ms; overall timeout is 4× |
| `verifySha256` | `true` | Verify `sha256` when the manifest provides it (disable only for debugging) |
| `autoInstall` | `true` | Start installing automatically once the download completes |
| `allowedOverMetered` | `true` | Allow downloading over metered networks |
| `allowedOverRoaming` | `true` | Allow downloading while roaming |

### InstallStatus reference

| Status | Meaning | Stage | Can appear in `Failed`? | Suggested action |
| --- | --- | --- | --- | --- |
| `SUCCESS` | Installed | install receipt | no (becomes `Installed`) | show "updated" |
| `PENDING_USER_ACTION` | System confirmation page is up, waiting for the user | install receipt | only if the confirmation intent is missing | usually nothing; if it reaches `Failed`, offer retry |
| `ABORTED` | User cancelled the install | install receipt | yes | tell them it was cancelled; `install()` can retry |
| `BLOCKED` | Blocked by the system or device policy | install receipt | yes | guide to settings or the admin |
| `CONFLICT` | Conflicts with the installed package | install receipt | yes | re-download / uninstall and reinstall |
| `INCOMPATIBLE` | Incompatible with this device (minSdk, ABI) | install receipt | yes | tell the user it is unsupported |
| `TIMEOUT` | Install session timed out (API 34+) | install receipt | yes | offer retry |
| `INVALID` | APK cannot be parsed / corrupted | pre-install check / receipt | yes | re-download |
| `STORAGE` | Not enough storage | install receipt | yes | ask to free space and retry |
| `FAILURE` | Catch-all (including unexpected exceptions) | any stage | yes | inspect `detail`, offer retry |
| `NOT_CONFIGURED` | `AppUpdate.configure` was never called | `check` / `download` | yes | fix initialization |
| `NETWORK_ERROR` | Manifest fetch failed (offline, timeout, non-200, >64 KB, invalid manifest) | `check` | yes | stay silent or show a network hint; retry later |
| `DOWNLOAD_ERROR` | Download failed / no file after download | download | yes | inspect the system reason in `detail`, retry |
| `CHECKSUM_MISMATCH` | SHA-256 does not match the manifest | pre-install check | yes | re-download |
| `SIGNATURE_MISMATCH` | Signature differs from the installed app | pre-install check | yes | wrong distribution channel / re-download |
| `PACKAGE_MISMATCH` | APK belongs to another package | pre-install check | yes | re-download |
| `DOWNGRADE` | APK versionCode is not newer | pre-install check | yes | already up to date; ignore |
| `PERMISSION_REQUIRED` | User has not allowed "install unknown apps" | pre-install | yes | `AppUpdate.openUnknownSourcesSettings(context)` |

### State machine

```
Idle ──check──▶ Checking ──▶ Available ──download──▶ Downloading ──▶ Verifying ──▶ Installing ──receipt──▶ Installed
  ▲                │            ▲                        │              │              │
  │                ├─ up to date ┘                        │              │              └─ failure receipt ─▶ Failed(status)
  │                └─ failure ─▶ Failed(NETWORK_ERROR)   └─ failure ─▶ Failed(DOWNLOAD_ERROR)
  └────────────────────────────── reset(): cancel in-flight download, back to Idle ──────────────────────┘
```

- `autoInstall = false`: after the download the state returns to `Available`; the host calls `install()`.
- When the APK is kept (user cancelled, permission missing, …), `install()` can retry from `Failed`.
- `check()` is ignored while a download/install is in flight; concurrent `check()` calls are coalesced into one request.

### How an install is confirmed

Install results from the system are **unreliable**: after a `PackageInstaller` session is committed the process can be killed at any moment (replacing the package always kills it), and the user may install via the system download notification instead of the confirmation page. Either way the in-flight session reports `FAILURE_ABORTED`-style receipts — taking them at face value would report a successful upgrade as a failure.

So the library writes a small journal before committing a session (target `versionCode` + session id) and runs process recovery on `configure(context, config)` (and on the first `check`):

1. **Installed, pending confirmation**: when a receipt proves the upgrade happened, the library stores a mark; the next host entry reads `Installed` and clears it — never lost, never repeated.
2. **In-flight install reconciliation**: installed versionCode ≥ target → `Installed`, clear the journal, **ignore any failure receipt**; failure receipts with no in-flight record or a mismatched session id are dropped (success receipts are still honoured).
3. **In-flight download resume**: if the journal has a download id, resume by the actual `DownloadManager` state — in progress: re-subscribe to progress; succeeded: verify and install (honouring `autoInstall`); failed: clear and report `DOWNLOAD_ERROR`.
4. **Orphan APK cleanup**: `update-*.apk` files with no journal record are deleted.

### ProGuard / R8

The AAR ships consumer rules that keep `InstallResultReceiver`; serialization rules come with kotlinx-serialization. **No extra configuration is required.**

### Deprecation policy

Within 0.x minor versions symbols are only added, never renamed; any public symbol is kept as `@Deprecated` for at least one minor release before removal.

### Project layout

```
appupdate/   the library (the only published artifact)
sample/      verification fixture: check / download / retry install buttons + one status line, not published.
             Point MANIFEST_URL in MainActivity at your own manifest server before running it; see sample/README.md.
```

Build: `./gradlew :appupdate:testDebugUnitTest :appupdate:lintRelease :appupdate:assembleRelease`

---

## License

Apache-2.0. See [LICENSE](LICENSE).

## Android Debug / 测试版发布政策（2026-12-30 起）

自 2026-12-30 起，不再发布 Android Debug / 测试 APK，也不再通过 OTA 通道发布或分发 Debug / 测试版，只发布正式版。内部验证仅在本地或独立 Android 模拟器完成。历史归档只保留作历史记录，不再作为发布或灾备通道；保留历史产物，不删除。
