# android-appupdate 全方位审计报告

| 项目 | 值 |
| --- | --- |
| 审计对象 | [x1ao1uo/android-appupdate](https://github.com/x1ao1uo/android-appupdate) @ `a4facf4`（main） |
| 审计版本 | 已发布 `0.2.1`（JitPack） |
| 审计日期 | 2026-12-22 |
| 库规模 | 12 个源文件 ~1000 行；16 个测试文件 ~1200 行；74 个 `@Test` |
| 审计方法 | 6 个方向并行审计（路线对照 / 状态机并发 / 下载安装 / 安全 / API 设计 / 工程发布）→ 2 名对抗核验者逐条查证 → 1 名完整性审查员找漏；关键结论由审计者二次实测（消费方工程编译、已发布 AAR 反编译、JitPack/Play 政策原文、CI 运行记录） |
| 结论 | **路线选对了，工程与定位没做完**。核心机制（PackageInstaller 会话 + DownloadManager + exported=false 回执 + 记账本对账）与官方「自分发」路线逐条对齐，机制层面没有走偏；真正的问题集中在**消费方能不能用起来**（3 个必修项直接让编译不过）与**发布链路自身不可复现**。 |

---

## 0. 一句话结论

**在「非 Google Play 分发的应用自己给自己装新版本」这个场景里，本库的路线就是官方标准，没有更标准的替代品；但在「应用已经上架 Play」这个场景里，本库不是标准解法，而且 README 完全没有说这件事。** 另有 3 个必修项会让消费方**编译不过**（Kotlin 编译器版本、compileSdk 门槛），1 个必修项会让**同一版本号的更新永远下载不了**。

---

## 1. 核心问题：这是不是最标准的安卓升级方式？

### 1.1 安卓「App 运行时给自己装新版本」只有三条官方路线

| 路线 | 谁下载 | 谁安装 | 要不要用户确认 | 适用前提 | 本库是否覆盖 |
| --- | --- | --- | --- | --- | --- |
| **A. Google Play In-App Updates**（`com.google.android.play:app-update(-ktx):2.1.0`） | Play | Play | flexible 不弹安装页但要同意下载；immediate 全屏并由 Play 重启 | **必须经 Play 分发**，Play 政策明文禁止其他方式自更新 | ❌ 有意不做，但 README 未声明 |
| **B. 自分发 + PackageInstaller 会话** | 自己（可用系统 DownloadManager） | 自己 | 普通签名应用**必须**弹一次系统确认页 | 应用不在 Play，或走企业/内网/第三方市场 | ✅ **本库走的就是这条** |
| **C. Device Owner / 企业 DPC** | 系统 | 系统 | 系统直接免确认 | 应用是设备管理员 | ➖ 部署形态，非库能力 |

官方依据：

- Play Core 是「your app's runtime interface with the Google Play Store」——它不是一个独立安装器，而是商店的运行时接口；下载与安装都由 Play 负责。来源：<https://developer.android.com/guide/playcore/in-app-updates>
- Play 政策原文：**「An app distributed via Google Play may not modify, replace, or update itself using any method other than Google Play's update mechanism」**。来源：<https://support.google.com/googleplay/android-developer/answer/9888379>（Device and Network Abuse）
- Play 对 `REQUEST_INSTALL_PACKAGES` 的 permitted uses 限定在 6 类核心功能（浏览搜索 / 带附件通信 / 文件传输管理 / 企业设备管理 / 备份恢复 / 换机），且必须提交 Permissions Declaration Form；**自更新不在允许类别内**。来源：<https://support.google.com/googleplay/android-developer/answer/12085295>

### 1.2 判定

**路线 B 上，本库是标准解，且做得比同类库完整。** 逐项对照官方契约：

| 官方要求 | 本库实现 | 判定 |
| --- | --- | --- |
| `PackageInstaller.Session.commit(IntentSender)`，结果经回调回传 | `UpdateInstaller.kt:69-121` 建会话 → `openWrite` → `fsync` → `commit`；结果经库清单里 `exported=false` 的静态 `BroadcastReceiver` 接收 | ✅ |
| 自更新应用必须声明 `REQUEST_INSTALL_PACKAGES` | `AndroidManifest.xml:6` 声明；`canRequestPackageInstalls()` 预判并给出可枚举的 `PERMISSION_REQUIRED` | ✅（但见 P1-6 的 Play 政策问题） |
| 安装前包名/签名/版本号必须与已装包一致 | `InstallChecks.kt`：包名一致、签名一致或合法签名轮换（`signingCertificateHistory`）、versionCode 必须更高，另加 SHA-256 | ✅ 超出官方最低要求 |
| 确认页 Intent 取 `Intent.EXTRA_INTENT` 拉起 | `AppUpdate.kt:373-388`；App 在后台时不硬拉（BAL 会静默拦截），保留 Intent 交宿主 `onResume` 兜底 | ✅ |
| `setRequireUserAction`（API 31）默认行为 | 显式设 `USER_ACTION_REQUIRED`——官方原文：持 `REQUEST_INSTALL_PACKAGES` 的安装器在 unspecified 时**本来就等同 REQUIRED**，显式写出来是正确且更清晰的 | ✅ |

**没有第 5 条路线。** 自分发场景下官方没有更高层封装，`PackageInstaller` 就是终点。

### 1.3 与 Google Play In-App Updates 的能力对照（README 缺的就是这张表）

| 维度 | Play In-App Updates | 本库 |
| --- | --- | --- |
| 下载 | Play 下载 | 自己/系统 DownloadManager 下载 |
| 安装 | Play 安装（immediate 还会重启 App） | PackageInstaller 会话，用户确认后系统安装 |
| 失败原因 | 只有「可用/不可用/进行中」，拿不到细粒度原因 | 18 项 `InstallStatus` 枚举（取消/被拦/冲突/不兼容/超时/包损坏/空间不足/校验不符…） |
| 权限 | 不需要 `REQUEST_INSTALL_PACKAGES` | 需要（且被 Play 政策限制） |
| 自定义清单/灰度 | 不行，版本由 Play 决定 | 行，自己定义 JSON 清单、`minSupportedVersionCode` 强制更新 |
| 分发前提 | 必须在 Play 上架 | 不限（内网/企业/第三方市场/自建 CDN） |
| 离线/内网 | 不行 | 行 |

**两者不冲突，可并存**：上了 Play 的应用用 Play In-App Updates；内网/企业/自建服务器分发的应用用本库。

### 1.4 README 必须补的一段（可直接抄）

> **能力边界 · 与 Google Play In-App Updates 的分工**
>
> 本库用于**自分发**场景：应用不从 Google Play 分发（自建服务器、内网、企业 MDM、第三方市场），由 App 自己在运行时拉清单、下载 APK、调 `PackageInstaller` 会话安装。
> 若你的应用通过 Google Play 分发，请用官方 **Play In-App Updates**（`com.google.android.play:app-update-ktx`）：由 Play 负责下载与安装，且 Play 政策不允许应用用其他方式更新自己。
> 另外，本库清单会声明 `REQUEST_INSTALL_PACKAGES`——该权限受 Play 高危权限政策限制，自更新不在允许类别内。上架 Play 的应用请用 `tools:node="remove"` 在自己的清单里移除该权限，或直接改用 Play In-App Updates。

同时建议修正 README 现有的绝对化表述：「静默安装需要系统签名、Device Owner 或 root/Shizuku」→ 官方 `setRequireUserAction` 文档列出了 Android 12+ 上免确认自更新的合法条件（声明 `UPDATE_PACKAGES_WITHOUT_USER_ACTION` + target 达标 + 是自身更新 + 是 installer of record）。本库保守地始终按 `USER_ACTION_REQUIRED` 处理并正确处理 `STATUS_PENDING_USER_ACTION`，因此**不会**走免确认路线——但也不该把「静默安装」说成绝对不可能。

---

## 2. 问题分布

| 维度 | 发现数 | Blocker | Major | Minor/Nit/Info |
| --- | --- | --- | --- | --- |
| 路线与标准对照 | 5 | 0 | 2（均已并入 P1-6） | 3 |
| 状态机与并发 | 10 | 0 | 2 | 8 |
| 下载与安装子系统 | 10 | 1（P0-3） | 2 | 7 |
| 安全 | 10 | 0 | 2（并入 P1-6） | 8 |
| 公开 API 与宿主集成 | 12 | 0 | 3 | 9 |
| 工程、发布、测试、合规 | 14 | 1（P0-1） | 9 | 4 |
| **去重后** | **约 40 条独立问题** | **3** | **14** | **约 23** |

去重说明：`AU-01`≡`state-machine F6`；`F2(dl)`≡`AU-09`；`F7(dl)`≡`AU-05`；`F8(dl)`≡`COR-01`；`SEC-01`≡`pos-01`≡`ENG-14`；`AU-03`≡`ENG-02`≡`ENG-13`；`state-machine F1` 与 `ENG-01` 合并。

**证据分级**：✅ = 审计中实测/官方原文核实；⚠️ = 读码成立但未做运行时复现；📄 = 单一来源（未独立复核）。

---

## 3. P0 — 必修（会让消费方用不起来）

### P0-1 已发布的 AAR 要求消费方 Kotlin 编译器 ≥ 2.5，否则编译直接失败 ✅

- **严重度**：Blocker
- **证据**：
  - 我独立复核：下载 `https://jitpack.io/com/github/x1ao1uo/android-appupdate/0.2.1/android-appupdate-0.2.1.aar` 解包后 `javap -v AppUpdate.class` → `kotlin.Metadata(mv=[2,5,0])`。
  - 审计员在真实消费方工程复现：`Class 'io.github.x1ao1uo.appupdate.AppUpdateConfig' was compiled with an incompatible version of Kotlin. The actual metadata version is 2.5.0, but the compiler version 2.2.0 can read versions up to 2.3.0.`（消费方用 AGP 9.5.x 自带 Kotlin 2.2.10）📄
  - 规则：Kotlin 编译器必须 ≥ 产物的 metadata 版本，见 <https://kotlinlang.org/docs/compatibility-guide.html>。
- **影响**：本库用 Kotlin 2.5.0 编译，metadata 即 2.5.0。2026 年绝大多数在产 Android 项目仍在 Kotlin 2.1–2.2，**引入即编译失败**，报错指向宿主配置而不是「这库有门槛」，第一印象即崩。连带：`api(kotlinx-coroutines-core)` 与 kotlin-stdlib 2.5.0 作为传递依赖会抬高宿主的 stdlib 版本。
- **建议**：二选一——① 把本库降到 **Kotlin 2.2.x** 编译（`gradle/libs.versions.toml` 的 `kotlin`，并把 `kotlinx-serialization` 降到与 2.2 兼容的版本），使 metadata 回到 2.2.0，主流消费方直接可用；② 保持 2.5.0，但在 README「环境要求」写死「消费方必须 AGP ≥ 9.6（内建 Kotlin ≥ 2.5）」。**倾向 ①**：一个零依赖小库把消费方的 Kotlin 版本抬到最新，是不合理的转嫁成本。

### P0-2 已发布的 AAR 要求消费方 compileSdk ≥ 37，否则 Gradle 直接报错 ✅

- **严重度**：Blocker
- **证据**：我独立复核：同一 AAR 的 `META-INF/com/android/build/gradle/aar-metadata.properties` → `minCompileSdk=37`。审计员在消费方工程（compileSdk 36）复现：`Dependency 'com.github.x1ao1uo:android-appupdate:0.2.1' requires libraries and applications that depend on it to compile against version 37 or later of the Android APIs.` 📄
- **影响**：SDK 37 是当前最新预览级平台（Android 17）。绝大多数在产项目仍在 compileSdk 34/35/36 —— 等于把使用者锁死在「必须先升到最新预览 SDK」，而这是 README 里唯一写明的硬约束。
- **建议**：把 `appupdate/build.gradle.kts` 的 `compileSdk` 降到 **34**（库实际用到的最高 API 是 34），或显式 `aarMetadata { minCompileSdk = 34 }`；README 改成「消费方 compileSdk ≥ 34」。（审计员称 34 已实测可构建，但仓库里无对应提交可查 📄，落地前需自己验一遍。）

### P0-3 同一 versionCode 的重复下载必然失败（`ERROR_FILE_ALREADY_EXISTS`）✅

- **严重度**：Blocker
- **证据**：
  - 官方原文：**「ERROR_FILE_ALREADY_EXISTS (1009) — the requested destination file already exists (the download manager will not overwrite an existing file)」**。来源：<https://developer.android.com/reference/android/app/DownloadManager>
  - 本库文件名是确定性的 `update-${versionCode}.apk`（`UpdateDownloader.kt:41-54`，`setDestinationInExternalFilesDir`）。
  - 关键链路（审计员补漏 + 我复核代码）：下载完成那一刻 `activeDownloadId` 被清零（`AppUpdate.kt:238`），此后 `cancel()`/`reset()` 再也无法 `remove` 那条系统下载条目；而 `DownloadManager.remove()` 是会连带删文件的（官方：「If there is a downloaded file, partial or complete, it is deleted」），所以**正常路径不漏**；真正漏的是 `UpdateInstaller` 异常路径 `journal.clear()`（`UpdateInstaller.kt:105`）——既没 remove 条目也没删文件 → 文件与条目双双残留 → 同版本再下载必然 `1009`。
- **影响**：「装完再验一次」「灰度重发同版本」「下载失败重试」等常规操作全部走进死循环，且错误被塌缩成 `DOWNLOAD_ERROR`（见 P1-9），宿主看不出真实原因。
- **建议**：① `enqueue` 前先删同名目标文件（一行 `File(...).delete()`，幂等）；② 修 `UpdateInstaller` 异常路径：改用 `journal.clearInstall()` 保留 downloadId，交给上层 `cleanupApkIfNeeded` 决定是否 remove；③ 下载完成后不要丢 `activeDownloadId`（转入 `pendingInstall` 时一并保留），保证后续任何路径都能 remove。

### P0-4 已发布的 tag `0.2.1` 的 CI 是红的，从该 tag 复现构建会失败 ✅

- **严重度**：Blocker（发布可复现性）
- **证据**：`gh run list` → run `50834909107`（tag `0.2.1`）`conclusion=failure`，日志：`One artifact failed verification: aapt2-9.5.3-16666295-linux.jar (com.android.tools.build:aapt2)`；`git show 0.2.1:gradle/verification-metadata.xml` 只有 `aapt2-...-osx.jar`，修复在 tag 之后的 `a4facf4`。
- **影响**：任何人 checkout `0.2.1` 在冷缓存 Linux 机器上跑 CI 命令都会挂在依赖校验上；发布门禁形同虚设（红 CI 也能发版）；下一版若再次触发同类解析，JitPack 侧也会被拦（0.2.0 已经这么栽过一次）。
- **建议**：发 `0.2.2` 把该修复打进 tag，并把「**对应 tag 的 CI 必须全绿**」写成发布前置条件（进 CONTRIBUTING 与发布 checklist）；JitPack 的构建命令加上 `:sample:assembleDebug`，让发布链路覆盖到真正依赖 aapt2 的任务。

---

## 4. P1 — 建议修（14 条）

| # | 问题 | 严重度 | 证据 |
| --- | --- | --- | --- |
| P1-1 | **安装准备期状态不置 `Installing`，且 `install()` 的协程没有 Job 引用** → `reset()`/`cancel()` 取消不掉在跑的安装，状态机出现「reset 后又跳回 Installing」的撕裂 | Major | ✅ `AppUpdate.kt:264-295`、`:334-354`；`installNow` 到 `:290` 才写 `Installing` |
| P1-2 | **`check()` 合并窗口把 `CancellationException` 当成「无更新」广播给所有等待者** → 后来的调用方拿到 null，而状态卡在 `Checking` 无人复位 | Major | ⚠️ `AppUpdate.kt:122-145`（owner 被取消 → `deferred.complete(null)`） |
| P1-3 | **`Installed` 之后 `check()` 永久失效** → 成功升级一次，本进程再也发现不了新版本，宿主必须自己记得调 `reset()` | Major | ✅ `AppUpdate.kt:152`（KDoc 里写了，README 状态机图没写） |
| P1-4 | **`HttpUpdateSource` 吞掉 `CancellationException`，取消不能及时中断**（库里另外三处都单独处理了） | Minor→Major | ⚠️ `UpdateSource.kt:36-37`、`:62-63` |
| P1-5 | **`REQUEST_INSTALL_PACKAGES` 无条件声明 + Play 政策禁止用该权限自更新 + README 零提示** → Play 上架的宿主可能被拒或下架 | Major | ✅ 官方政策原文见 §1.1；`AndroidManifest.xml:6` |
| P1-6 | **真实安装路径零测试覆盖**：74 个 `@Test` 中 `installGateway` 恒为 `FakeInstaller`，`createSession`/`openWrite`/`commit`/`abandonSession` 一行未测；无 `androidTest` source set | Major | ✅ 我复核：`grep UpdateInstaller appupdate/src/test/` 只命中两处「恢复默认 gateway」；`ls appupdate/src/` → 只有 `main`、`test` |
| P1-7 | **唯一分发渠道是 JitPack**，无 Maven Central / 镜像冗余；`publish` 任务因缺 `repositories` 块而空跑（假绿） | Major | ✅ `appupdate/build.gradle.kts:63-98` 无 repositories；JitPack 0.2.0 = `Error` |
| P1-8 | **依赖校验（`<verify-metadata>true</verify-metadata>`）已连续三次打挂自家发布/CI/Dependabot** | Major | ✅ JitPack 0.2.0 build.log（6 个构件）、tag 0.2.1 CI（aapt2 linux）、4 个 Dependabot PR 全部卡住 |
| P1-9 | **下载失败原因码全部塌缩成 `DOWNLOAD_ERROR` + 一段字符串**；`PAUSED` 的原因（等 Wi-Fi / 等网络 / 等待重试）也完全不透出 | Major | ✅ `AppUpdate.kt:219-226`、`UpdateDownloader.kt:62-73` |
| P1-10 | **清单的 `versionCode` 与实际下载到的 APK 的 `versionCode` 没有交叉校验** → 宿主展示的版本号与实际装上的可能不一致，对账用的也是 APK 的版本号 | Minor→Major | ✅ `AppUpdate.kt:164` vs `UpdateInstaller.kt:54-56`、`:88` |
| P1-11 | **README 接入步骤实测走不通**：没有消费方兼容矩阵（Kotlin/AGP/compileSdk），且「快速开始」用了 `lifecycleScope` 却不给依赖 | Major | ✅ 消费方编译失败原文见 P0-1/P0-2 |
| P1-12 | **没有任何 ABI 守护**，而 0.2.1 已经破坏了 data class 的 `copy` 二进制签名（4 参 `copy` 消失，只剩 6 参） | Major | ✅ 我复核发布 AAR：`copy(String,int,boolean,boolean)` 在 0.1.2 存在，0.2.1 只剩 6 参版本；`copy$default` 同步消失 |
| P1-13 | **`main` 无分支保护**，CI 门禁对发布零强制力（tag 红了照样发） | Major | ✅ `gh api .../branches/main/protection` → `404 Branch not protected` |
| P1-14 | **依赖治理通道瘫痪**：4 个 Dependabot PR 全部卡在依赖校验上无法合并 | Major | ✅ `gh pr list` → 4 个 open PR，CI 全部同一原因失败 |

---

## 5. P2 — 可延后（约 23 条，按主题归类）

**状态机 / 并发**
- `cancelDownload()` 在调用线程同步做 `DownloadManager.remove`（Binder IPC）——官方口径是 minor（一处短 IPC + `clearDownload` 用的是 `apply()`，不阻塞写盘），但与库自己 0.1.2「安装路径全部移出主线程」的承诺不一致，建议顺手挪进 IO。⚠️ `AppUpdate.kt:603-612`
- `cancelDownload` 与 `runDownload` 对 `activeDownloadId` 的读-改-写无互斥（volatile 只保证单变量可见性）→ 极端时序下记账本残留一个指向已删条目的 downloadId（下次启动自愈）。⚠️
- `PENDING_USER_ACTION` 的确认页 Intent 只在内存，进程死亡后丢失、无法恢复。⚠️
- `install()` 的重复调用保护有两道口径不一致的防线（`_state.value is Installing` vs `AtomicBoolean` CAS），应留单一权威源。⚠️
- `DownloadManager.enqueue` 返回 -1 未检查，与 `NO_DOWNLOAD` 哨兵值撞语义。✅ `UpdateDownloader.kt:55`
- `check()` / `download()` / `install()` 三个公开方法的失败反馈口径不一致：前两者给 `Failed(NOT_CONFIGURED)`，`install()` 静默 return。✅
- 手动 `install()` 路径在准备期状态仍是 `Available`（`autoInstall` 路径先置 `Verifying` 才没这个问题）。✅
- `configure(context, config)`/`check()` 路径上的记账本 `commit()` 也在调用线程（宿主通常在 Main）。⚠️
- `UpdateInstaller` 的 catch 里 `journal.clear()` 会连带清掉「已装待确认」标记。✅ `UpdateInstaller.kt:105`
- 公开方法「在主线程调用」的约定只写在 KDoc，没有 `@MainThread` 注解强制。✅

**下载 / 安装子系统**
- 签名轮换判定只看 archive 侧 history，漏了 installed 侧（双方都有 history 时可能误判）。✅ `InstallChecks.kt:23-33`
- `PendingIntent` 用 `requestCode = sessionId` + `FLAG_UPDATE_CURRENT` + `FLAG_MUTABLE`；官方 `Session.commit` 文档明确 API 35+ target 用 immutable PendingIntent 会抛 `IllegalArgumentException`，此处加 MUTABLE 是对的，但 requestCode 复用同一 sessionId 时会用后一次 extras 覆盖前一次。✅
- `PAUSED` 无超时、无原因透出，宿主分不清「等 Wi-Fi」和「卡住」。✅
- 清单 `sizeBytes` 声明但从不参与校验（要么校验，要么在 README 写明仅供展示）。✅
- `UpdateInstaller` 抛异常时没人 remove DownloadManager 条目（与 P0-3 同源）。✅
- `UpdateDownloader` 的 query / completedFile / failureReason 路径几乎无测试。✅
- `resumeDownload` 的 SUCCESS 分支重建 `pendingInstall` 后不写 `activeDownloadId`、也不 remove 系统条目 → 恢复路径同样会撞 `ERROR_FILE_ALREADY_EXISTS`。✅

**安全**
- 明文 http 清单/APK 是已声明的取舍（安装安全由签名比对兜底），但 README 缺「传输安全」小节，也没写清 API 28+ 需要宿主自行配 `usesCleartextTraffic` / `network_security_config`。⚠️
- 清单解析比 JSON 规范宽松：`isLenient = true` 接受无引号键、重复键取最后一个；清单来自网络时，宽松解析会造成与其它工具的理解分歧。建议去掉 `isLenient`。✅
- 「已装待确认」标记在状态仍为 `Installing` 时不写入 → 升级完成提示可能永久丢失（静默）。⚠️
- 依赖校验只校验 sha256，不校验构件签名（`<verify-signatures>false</verify-signatures>`）——纵深防御缺口，不是现网漏洞。✅
- APK 落在应用专属外部目录，API 30 及以下其他应用可读（无替换/穿越风险）。✅

**API 与宿主集成**
- `AppUpdateConfig` 的 4 参默认构造被保住了，但 `copy` / `copy$default` 的 4 参签名没有——「JVM 二进制兼容」只保住一半（对 Android 应用无实际影响，对 JVM 消费方与本库自身承诺有影响）。✅
- 提交前拦截（没开「安装未知应用」）不写「待安装」记账 → 每次启动都会自动重试安装并把状态置成 `Failed`。✅
- 公开扩展点 `UpdateSource` 没有输入校验：宿主自造清单时非 http(s) 的 `apkUrl` 会一路走到 `DownloadManager.Request` 抛 `IllegalArgumentException`，最终以 `Failed(FAILURE)` 而非「清单无效」呈现。✅
- `source()` 已弃用但仍在公开面上，`@Deprecated` 未配 `DeprecationLevel`；`setSource` 与 `source` 并存两套命名。✅
- 全局单例：第二次 `configure()` 会静默取消前一次的在途下载与待确认动作；README 未说明「多进程 / secondary user / work profile」下的行为边界（状态机是进程级，SharedPreferences 与 DownloadManager 条目是设备级）。✅
- 每个公开方法都要再传一次 `Context`，而库自己已持有 `applicationContext`；单参 `configure(config)` 路径下库甚至拿不到 Context，公开 API 自洽性断裂。⚠️
- 强制更新只是 `UpdateState.Available` 上的一个布尔量，库不阻止宿主跳过、不校验底线版本一致性，README 只在快速开始出现一次 `showDialog(state.forced)`。✅
- 能力缺口未在文档划边界：强制更新策略、装前磁盘空间预检、Android 13+ update ownership、灰度/差分/回滚、多渠道。⚠️

**工程 / 发布**
- `jitpack.yml` 的 `sdkmanager "platforms;android-37"` 包名无效（实际只有 `android-37.0` / `android-37.2`），且被 `|| true` 吞掉；发布时用 `-x test` 跳过全部单测。✅
- 发布的 Gradle Module Metadata 里 sources 变体指向 `android-appupdate-0.2.1.jar` → 404（真实文件名是 `-sources.jar`）；本地 POM 坐标 `com.github.x1ao1uo.android-appupdate` 与实际发布坐标 `com.github.x1ao1uo:android-appupdate` 不一致，只写在注释里。✅
- `jvmToolchain(21)` 高于 AGP 9.5 官方要求（JDK 17）；其理由（Robolectric 跑 SDK 37）源自自设的 compileSdk 37，与 P0-2 同根。✅
- 缺 `NOTICE`；`docs/superpowers/` 下的实施计划/设计文档留在仓库里，未在 README 说明用途。✅
- `binary-compatibility-validator` 被放弃（插件只认 `kotlin-android` 插件 ID，与 AGP 9 内建 Kotlin 冲突），Ruling 只写在当时的会话账本里，CHANGELOG/CONTRIBUTING 无任何记录；README 的「弃用策略」承诺因此没有机器校验。✅

---

## 6. 分维度详述

### 6.1 路线与标准符合性

见 §1。补充两点：

- **不需要、也不建议为 Play 场景接 Play Core**：那会破坏「零依赖、零 UI」的定位，且与本库不冲突。正确的做法是**在 README 划清边界**（文案已给在 §1.4）。
- **Device Owner / update ownership 不在范围内**：`setRequestUpdateOwnership` 官方文档明写「only be enabled on initial installation. Set this to true on package update is a no-op」，自更新场景本来就不适用。✅

### 6.2 状态机与并发

- 8 个状态用 `sealed interface` + `data object` 穷尽，`Downloading.fraction` 做了 0..1 clamp 与除零保护。✅
- `check()` 用 `CompletableDeferred` 合并并发请求、`install()` 用 `AtomicBoolean` 防重入、`@Volatile` 覆盖跨线程字段——并发意识在本类小库里属于上乘。✅
- 真实缺陷集中在三处：**安装流程没有 Job 生命周期**（P1-1）、**取消被转译成结果**（P1-2）、**`Installed` 是状态机终点但没有出口**（P1-3）。

### 6.3 下载与安装子系统

- 「四道闸」（包名 / 签名 / 降级 / SHA-256）与平台接受更新的条件逐条对齐，且支持签名轮换与多签名；`MessageDigest.isEqual` 做常量时间比较避免时序侧信道——这一点比同类库做得好。✅
- 缺口在**生命周期闭环**：目标文件残留（P0-3）、条目句柄过早丢弃、异常路径不清理、失败原因塌缩（P1-9）。下载/安装的「谁负责清理」没有单一权威源。

### 6.4 安全

- 正面：不动全局 TLS、拒绝 https→http 降级、64KB 响应上限、apkUrl 必须 http(s)、清单解析拒绝非 JSON 对象、receiver `exported=false`、SHA-256 + 签名双校验、依赖校验开启。
- 负面：**Play 政策冲突**（P1-5，本库最大的对外风险）、宽松 JSON 解析、明文 http 的文档缺口、依赖校验只到哈希层。

### 6.5 公开 API 与宿主集成

- 公开面克制：实测已发布 AAR 的 public 面只有 `AppUpdate` / `AppUpdateConfig` / `UpdateState` / `InstallStatus` / `UpdateManifest` / `UpdateSource` / `HttpUpdateSource` 七个类型；`InstallResultReceiver` 已转 `internal`。✅
- 显式 API 模式 + 弃用策略 + 4 参构造兼容，公开面纪律是同类库里少见的。✅
- 缺口：README 接入步骤走不通（P1-11）、多进程边界未划、`UpdateSource` 扩展点无校验、强制更新语义未闭环、`Context` 参数不自洽。

### 6.6 工程、发布、测试、合规

- 正面：explicit API、依赖校验、CI 跑 `check`+`lintRelease`+`publishToMavenLocal`、tag 与 `libVersion` 校验、Dependabot、社区文件齐全（SECURITY/CONTRIBUTING/CoC/SUPPORT/issue+PR 模板）、中英双语 README、Keep a Changelog 格式、18 项状态对照表、topics/homepage。
- 负面：**发布链路自身不可复现**（P0-4）、**没有 ABI 守护**（P1-12）、**安全机制反噬可用性**（P1-8/P1-14）、**发布通道单点**（P1-7）、**真实安装路径零覆盖**（P1-6）。

---

## 7. 做得好的地方（值得保留的设计）

1. **路线选得对**：自分发场景下 `DownloadManager` + `PackageInstaller` 会话 + `exported=false` 静态回执，就是官方终点，且四段分工（谁下载/谁校验/谁安装/结果怎么回）与官方推荐一一对齐。
2. **把「系统回执不可靠」正面解决了**：提交会话前记账本、进程恢复先对账再信回执、丢弃 sessionId 对不上的历史失败回执——覆盖了「用户改点系统下载通知装好 → 在途会话回 `FAILURE_ABORTED` → 成功升级被报成失败」这个只有实操才会踩的真实事故。
3. **失败原因枚举化**：`InstallStatus` 18 项，`PackageInstaller` 全部失败码（含 API 34 的 `STATUS_FAILURE_TIMEOUT`）一一映射，宿主直接 `when` 出人话。
4. **签名校验做得比同类库正确**：支持签名轮换（`signingCertificateHistory`）与多签名完整集合比较，常量时间比较。
5. **BAL 后台限制兜底**：纯前台服务进程（importance 125）被正确识别为「不算前台」，确认页 Intent 保留交宿主 `onResume` 拉起——这个细节大多数库会漏。
6. **依赖面干净且可审计**：零 OkHttp / 零 Compose / 零 UI，只暴露 `StateFlow<UpdateState>`；AAR 自带 consumer rules。
7. **测试架构对**：窄接口（`DownloadGateway`/`InstallGateway`）+ 注入点（`ioDispatcher`/`downloadGateway`/`installGateway`）+ `StandardTestDispatcher`，让全局单例也可测；16 个测试类 74 个用例。
8. **文档密度远高于同类小库**：中英双语、状态对照表、状态机图、Keep a Changelog、社区文件、徽章。
9. **公开面纪律**：explicit API、弃用策略、4 参构造兼容、`InstallResultReceiver` 转 internal。

---

## 8. 整改路线图（建议顺序）

**第 1 步 · 让别人能用起来（P0-1 ~ P0-2，1 天）**
降 Kotlin 到 2.2.x + compileSdk 降到 34 → 重发 `0.2.2` → README 加兼容矩阵。
这一步是采纳率的地基：现在绝大多数项目**引不进来**。

**第 2 步 · 让发布链路自洽（P0-4 + P1-7 + P1-8 + P1-13 + P1-14，1 天）**
`<verify-metadata>` 改 false（只校验构件 sha256，够用且不再被 BOM 解析时机绊倒）→ 干净容器重新生成一次全量 checksum → `publish` 补 `repositories` 让它不再是假绿 → 给 main 开分支保护 → 合并/关掉 4 个 Dependabot PR → 把「tag 的 CI 必须绿」写进发布清单。

**第 3 步 · 补生命周期闭环（P0-3 + P1-1 ~ P1-4 + P1-9 + P1-10，1~2 天）**
enqueue 前删同名目标文件；异常路径不丢 downloadId；安装流程存 Job 并在 reset/cancel 时取消、安装开始即置 `Installing`；`check()` 合并窗口区分取消；失败原因码映射进枚举；`PAUSED` 原因透出；清单 versionCode 与 APK versionCode 交叉校验。

**第 4 步 · 划清定位与补文档（P1-5 + P1-11 + P1-3，0.5 天）**
README 加 §1.4 的分工段落与 Play 政策提示；修正「静默安装」表述；状态机图标出 `Installed → 需 reset()`；修正「整体超时」等与实现不符的表述。

**第 5 步 · 补测试与 ABI 守护（P1-6 + P1-12 + P1-7 的 Central 规划，2~3 天）**
给 `UpdateInstaller` 的会话流程抽接口做单测；`Compat` 的 API 分支加桩测试；加 `androidTest` 跑一次真机闭环；用几十行反射做 ABI 快照测试（替代暂时无法装的 BCV）；规划 Maven Central（Central Portal + GPG）。

**总工作量估计**：P0 全部 + P1 的一半，约 **4~5 个工作日**（不含 Central 上架与真机测试）。

---

## 附录 A：官方标准逐项符合性清单

| 官方要求 | 出处 | 本库 | 判定 |
| --- | --- | --- | --- |
| 自更新须用 `PackageInstaller` 会话 | `PackageInstaller.Session#commit` | `UpdateInstaller.kt:69-121` | ✅ |
| 结果经 `commit(IntentSender)` 回传 | 同上 | `InstallResultReceiver`（`exported=false` 静态注册） | ✅ |
| 声明 `REQUEST_INSTALL_PACKAGES` | `Manifest.permission#REQUEST_INSTALL_PACKAGES` | `AndroidManifest.xml:6` | ✅（Play 政策见 P1-5） |
| API 26+ 才可 `setInstallReason` | `SessionParams#setInstallReason`（API 26） | `UpdateInstaller.kt:77-79` 有守卫 | ✅ |
| API 31+ 才可 `setRequireUserAction` | `SessionParams#setRequireUserAction`（API 31） | `UpdateInstaller.kt:80-83` 有守卫 | ✅ |
| 持该权限的安装器 unspecified 视同 REQUIRED | 同上 | 显式写 `USER_ACTION_REQUIRED` | ✅ |
| API 31+ 需 MUTABLE PendingIntent | `Session#commit` 文档（immutable + target 35+ 会抛 `IllegalArgumentException`） | `UpdateInstaller.kt:116-119` 加 MUTABLE | ✅ |
| 确认页 Intent 用 `EXTRA_INTENT` | 官方安装文档 | `AppUpdate.kt:375-386` | ✅ |
| API 28+ 默认禁明文 | `security-config` | 库不强制 https；宿主需自行配 cleartext | ⚠️ 见 P2 |
| 下载目的地已存在不覆盖 | `DownloadManager#ERROR_FILE_ALREADY_EXISTS` | 未处理 | ❌ P0-3 |
| `enqueue` 失败返回 -1 | `DownloadManager#enqueue` | 未检查 | ⚠️ P2 |
| Play 应用不得用其他方式自更新 | Play 政策 9888379 | 库提供此能力，README 未警示 | ❌ P1-5 |
| `REQUEST_INSTALL_PACKAGES` 限 6 类核心功能 + 需申报表单 | Play 政策 12085295 | 同上 | ❌ P1-5 |
| Play 分发应用的标准是 In-App Updates | `guide/playcore/in-app-updates` | README 未提 | ❌ P1-5 |
| update ownership 仅首次安装可声明 | `SessionParams#setRequestUpdateOwnership` | 未用（自更新本就不适用） | ✅ |
| 签名轮换需比对 `signingCertificateHistory` | `SigningInfo#getSigningCertificateHistory` | `InstallChecks.kt:23-33`（只取 archive 侧） | ⚠️ P2 |

## 附录 B：审计方法与复核状态

- **采集**：6 个方向独立审计（每方向带 file:line 证据要求）→ 2 名对抗核验者（代码类 / 外部标准类）逐条查证并允许改判严重度 → 1 名完整性审查员专门找漏与矛盾。
- **独立复核（本次审计者本人再做一遍）**：已发布 AAR 的 `kotlin.Metadata(mv=[2,5,0])`、AAR `aar-metadata.properties` 的 `minCompileSdk=37`、`DownloadManager` 官方错误码原文、真实安装路径的测试覆盖（`grep UpdateInstaller appupdate/src/test/`）、`0.2.1` tag 的 CI 运行记录、Play 政策原文、关键状态机代码路径。
- **未独立复核 / 单一来源**：消费方工程编译失败的完整复现链、compileSdk 34 可构建、若干并发时序推演（无失败测试固定）、`getExternalFilesDir` 在 API ≤30 的可读性。

## 附录 C：未能在线核实的项（不作为结论依据）

- `developer.android.com/guide/playcore/in-app-updates/seamless`、`/work/managed-updates`、`reference/com/google/android/play/core/install/InAppUpdatesManager`、`.../model/UpdateInfo` 均返回 **404**（Play Core 文档已迁至 `app-updates` 页）。相关表述改用已核实的一手页面（`guide/playcore/in-app-updates`、`guide/playcore/in-app-updates/kotlin-java`、`SessionParams` 参考页、`REQUEST_INSTALL_PACKAGES` 参考页、Play 政策页）。
- 免确认自更新（`UPDATE_PACKAGES_WITHOUT_USER_ACTION`）未在真机验证，本库也未实现该开关，只作文档层面说明。
- Device Owner 的 managed updates 专页未取得，结论按「部署形态而非库能力」处理。
