# android-appupdate

> Minimal Android in-app update library. `DownloadManager` downloads, `PackageInstaller` installs, and **you actually get the result**.
> 一个只做应用升级的纯库：系统下载器 + `PackageInstaller` 会话，失败原因可枚举，零 UI 依赖。

[中文](#中文) · [English](#english)

---

## 中文

### 为什么还要再造一个

现成的更新库（`azhon/AppUpdate`、`jenly1314/AppUpdater` 等）都停在「下载完 → `ACTION_VIEW` 拉起系统安装器」：用户点了取消、签名冲突、空间不足，你的 App 一概不知道。这个库补的正是那一环，并且把另外几个坑一起填了：

| | 本库 | 常见做法 |
| --- | --- | --- |
| 安装 | `PackageInstaller` 会话 + 静态 receiver，**拿得到结果** | 一次 `ACTION_VIEW`，无结果 |
| 结果粒度 | 取消 / 被拦 / 冲突 / 不兼容 / 包损坏 / 空间不足，逐项可读 | 只有「成功/没成功」甚至没有 |
| 下载 | 系统 `DownloadManager`：通知栏、断点续传、进程被杀继续 | 自己 `HttpURLConnection` + 协程，杀进程即断 |
| 完整性 | SHA-256 + APK 签名主体双校验 | 最多比 MD5 判「是否已下过」 |
| 安全 | 不动全局 TLS 配置 | 有的库用 `trustAllHosts()` 关掉全进程证书校验 |
| UI | 零 UI 依赖，只给 `StateFlow` | 自带自绘对话框，和 M3 打架 |
| 依赖 | `coroutines` + `serialization`，无 OkHttp / 无 Hilt / 无 Compose | 常带一整套下载框架 |

**能力边界（不吹）**：普通签名应用**不能**静默安装，系统一定会弹一次确认页——这是 Android 的设计，不是本库的缺陷。静默安装需要系统签名、Device Owner 或 root/Shizuku。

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
    implementation("com.github.x1ao1uo:android-appupdate:0.1.0")
}
```

坐标 `com.github.x1ao1uo:android-appupdate:0.1.0`（JitPack 会把 `<user>/<repo>` 折叠成 `com.github.<user>:<repo>`，模块名不进商品坐标）。`minSdk 24`。库清单已带 `INTERNET` 与 `REQUEST_INSTALL_PACKAGES`，无需重复声明。

### 快速开始

```kotlin
// Application.onCreate()
AppUpdate.configure(
    AppUpdateConfig(manifestUrl = "https://your.host/app/latest.json"),
)

// 任意位置（Activity / ViewModel / Service）
lifecycleScope.launch {
    AppUpdate.check(context)          // 有新版本 → state 变 Available
}

// UI 里订阅
AppUpdate.state.collect { state ->
    when (state) {
        is UpdateState.Available -> showDialog(state.manifest.versionName, state.forced)
        is UpdateState.Downloading -> showProgress(state.fraction)
        is UpdateState.Installed -> toast("已更新到 ${state.versionCode}")
        is UpdateState.Failed -> showError(state.status)   // 枚举，直接 when
        else -> Unit
    }
}

AppUpdate.download(context)          // 下载 → 校验 → 自动进安装
```

`Failed.status` 里的 `PERMISSION_REQUIRED` 表示用户没开「安装未知应用」：

```kotlin
AppUpdate.openUnknownSourcesSettings(context)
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

- 未知字段忽略；解析失败 / 非 200 / 超时一律按「没有更新」处理，**不会崩、不会弹错**。
- 清单地址建议 `Cache-Control: no-store`，否则用户拿到旧清单永远不提示更新。
- **只认上面这一套字段**。XUpdate 的 `Code / UpdateStatus / VersionCode / DownloadUrl / ApkSize(KiB) / ApkMd5` 不支持，也不做别名兼容：那套没有「最低可运行版本」概念，强制只能是全员强制，且 `ApkSize` 单位是 KiB、校验是 MD5，与本库的 `minSupportedVersionCode` + SHA-256 语义不同。要复用旧清单请先在服务端转换一次。

### API

| 符号 | 说明 |
| --- | --- |
| `AppUpdate.configure(config)` | 初始化，一次即可 |
| `AppUpdate.state` | `StateFlow<UpdateState>`，唯一状态出口 |
| `suspend AppUpdate.check(context)` | 拉清单并比版本 |
| `AppUpdate.download(context)` | 下载当前 `Available` 的包，完成时按配置自动安装 |
| `AppUpdate.install(context)` | 手动重试安装 |
| `AppUpdate.openUnknownSourcesSettings(context)` | 引导开「安装未知应用」 |
| `AppUpdate.consumePendingUserAction()` | 取系统确认页 Intent（默认库已自动拉起，仅在自动拉起失败时需要） |
| `AppUpdate.reset()` | 回到 `Idle` |
| `AppUpdate.source(UpdateSource)` | 换掉默认 HTTP 清单来源（自建 CDN / 测试夹具） |

### 状态机

```
Idle ──check──▶ Checking ──┬─▶ Available ──download──▶ Downloading ──▶ Verifying
                           └─▶ Idle（已是最新）                          │
                                                                        ▼
                          Installed ◀── Installing ◀────────────────────┘
                              ▲            │
                              └── 系统回执 ─┴─▶ Failed(status)
```

### 目录

```
appupdate/   库本体（唯一发布物）
sample/      验证夹具，一个按钮 + 一行状态文本，不发布
```

构建：`./gradlew :appupdate:testDebugUnitTest :appupdate:assembleRelease`

---

## English

**android-appupdate** is a small Android library that does one thing: in-app updates.

- `DownloadManager` for downloads (notification, resume, survives process death)
- `PackageInstaller` session for installs, with a **static receiver that reports the result** (user cancelled / blocked / conflict / incompatible / invalid / storage)
- SHA-256 + APK signing-certificate verification before the session is created
- Zero UI, zero Compose, zero OkHttp. Just `StateFlow<UpdateState>`.

```kotlin
AppUpdate.configure(AppUpdateConfig(manifestUrl = "https://your.host/app/latest.json"))
AppUpdate.state.collect { /* Idle, Checking, Available, Downloading, Verifying, Installing, Installed, Failed */ }
AppUpdate.check(context)     // suspend
AppUpdate.download(context)  // then install automatically
```

Regularly signed apps **cannot** install silently — the system always shows one confirmation. That is Android's design; silent install requires a platform signature, Device Owner, or root/Shizuku.

Manifest keys are exactly `versionCode / versionName / apkUrl / sha256 / sizeBytes / notes / minSupportedVersionCode`. The XUpdate schema (`Code / UpdateStatus / DownloadUrl / ApkSize` in KiB, `ApkMd5`) is deliberately **not** aliased: it has no "minimum supported version" concept and checks MD5, not SHA-256.

---

## License

Apache-2.0. See [LICENSE](LICENSE).

## 装完之后的「结果认定」

系统的安装结果是**不可靠的**：提交 `PackageInstaller` 会话之后，进程随时会被杀掉（换包必然杀），
用户还可能不走库弹的确认页、而是点系统下载通知用系统安装器装好。这两种情况都会给在途会话回
`FAILURE_ABORTED` 之类的回执——照单全收就会把成功的升级报成失败。

所以库在提交会话前记一笔账（目标 `versionCode` + 会话 id），下次启动先对账：

1. 已装版本号 ≥ 目标 → 判定 `Installed`，清账，**忽略任何失败回执**；
2. 没有在途记录、或会话 id 对不上的失败回执 → 直接丢弃（成功回执仍然认）；
3. 只有在途安装真实失败（被拦、签名冲突等）才会进 `Failed`。

`configure(context, config)` 会在初始化时立刻对账；用旧的 `configure(config)` 则在第一次 `check` 时对账。
