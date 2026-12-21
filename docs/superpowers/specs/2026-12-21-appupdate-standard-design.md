# android-appupdate「超级标准」设计文档

日期：2026-12-21
状态：待批准（v2，已过 builder check，6 个问题已全部落进本文）

## 1. 意图与 why

android-appupdate 是用户发布的**第一个开源库**（2026-12-21 公开，Apache-2.0，JitPack 分发）。用户要把它做成「超级标准的安卓升级库」：经得起陌生人审视——能发、能用、文档说得清、出了问题有渠道、API 不会意外破坏。

2026-12-21 的全库体检（5 个方向并行 + 逐条对抗核验）结论：70 条原始发现中 65 条核验成立、5 条需修正、0 条被推翻，去重后约 45 条真实差距。其中 2 个 blocker 会让库在真实设备上直接坏掉，必须先修。

## 2. 目标 / 非目标 / 反目标

### 目标

- 修掉所有 blocker 与 major 缺陷，让「下载 → 校验 → 安装 → 回执」链路在 Android 7.0（API 24）到最新版本上都成立，进程被杀后能续上。
- 补齐标准开源库的工程配置：explicit API、二进制兼容检查、CI 门禁、POM 元数据、完整文档、社区文件、GitHub Release。
- 发布仍走 JitPack，不引入新运行时依赖。

### 非目标（本轮不做）

- Maven Central 正式发布（需要用户提供 Sonatype 账号、域名、GPG 密钥，另行立项）。
- 功能增强：下载网络类型可配置、通知标题本地化、断点续传 UI、强制更新 UI、Play In-App Updates、差分更新。
- instrumented test / 真机 CI。
- 多进程支持、Compose sample、UI 组件。

### 反目标（做了就是失败）

- 引入 OkHttp / Compose / Hilt 等新依赖，破坏「零依赖、零 UI」的定位。
- 0.1.2 批次改动公开 API 签名（只修行为，不增删公开符号）。
- 强制 https 清单地址（会伤害企业内网更新场景）。
- 静默安装（普通签名应用平台不允许，README 已声明）。

## 3. 约束

- minSdk 24、compileSdk 37、JVM toolchain 17、Kotlin 2.3.x、AGP 9.x、Gradle 9.x。
- 发布链路不变：git tag → JitPack 按 tag 构建 → `com.github.x1ao1uo:android-appupdate:<tag>`。
- Apache-2.0；LICENSE 版权行已在工作区改好（`Copyright 2026 x1ao1uo`），随批次 1 提交。
- 只支持单进程（README 写明）。
- README 中英文并存；0.2.0 把英文段补到与中文同等信息量。
- 测试只上 Robolectric + JVM 单测，不上 instrumented（用户一贯偏好模拟测试优先）。

## 4. 方案

考虑过两种做法：

- **做法一（用户已选）：状态机一次理顺，分两批发布。** 批次 1（0.1.2）修缺陷，批次 2（0.2.0）补工程标准。理由：5 个 blocker 互相缠绕在 `AppUpdate.kt` 的状态机上，逐条修会返工；分两批每批可独立构建、发布、回滚。
- **做法二：逐条最小修，一次发 0.2.0。** 单个 diff 小，但 install() 的修复必然动 download() 的状态流，取消要动同一批字段，实际互相踩、返工更多，发版风险集中。未选。

用户同时确认的两个决定：

- API 保持 `object AppUpdate` 单例不动，只在内部加可替换的调度器/作用域来做测试。
- 测试只上 Robolectric，不上 instrumented。

## 5. 批次 1（0.1.2）—— 修缺陷

### 5.1 状态机改造（核心，`AppUpdate.kt`）

新增/调整内部字段：

- `private var downloadJob: Job?`：跟踪下载协程，reset()/configure()/重复 download() 时取消。
- `private var pendingInstall: PendingInstall?`（`private data class PendingInstall(val apk: File, val manifest: UpdateManifest)`）：替代 `pendingApk`，install() 从这里取，不再从 `_state.value` 反查。
- `private val checkMutex = Mutex()`：check() 整体加锁，杜绝并发 check 交错写状态。
- 公开字段 `config` / `customSource` / `pendingInstall` / `pendingUserAction` / `journalRef` 加 `@Volatile`；KDoc 约定非 suspend 入口在主线程调用。
- `source()` 与 `configure()` 顺序无关：configure 不再清空 customSource。

**check(context)** 行为契约：

1. 开头消费「已装待确认」标记（见 5.4），命中则置 `Installed` 并返回 null。
2. 状态为 `Downloading`/`Verifying`/`Installing` 或 `downloadJob` 活跃时直接返回 null（KDoc 写明「下载/安装在途时 check 被忽略」），避免覆盖在途状态、造成状态来回跳变。
3. `checkMutex.withLock` 包住整个检查过程。
4. fetch 返回后、写 `Available`/`Idle` 前再判一次 `reconcile()` 或 `Installed`，命中则返回 null（修「拉清单期间完成安装导致提示被吞」）。
5. fetch 返回 null → `Failed(NETWORK_ERROR)`（行为不变），但 KDoc、`UpdateSource.fetch()`、`ManifestJson.parse()`、README 全部统一为「返回 null 会以 `Failed(NETWORK_ERROR)` 呈现」，不再说「按没有更新处理」。

**download(context)** 行为契约：

1. 需先 check() 得到 `Available`，否则忽略（KDoc 写明）。
2. 重复调用：取消上一轮（含移除其 DownloadManager 条目），重新开始；入口处同步占位防重入窗口。
3. `reset()` / `configure()`：取消在途下载——取消协程、`DownloadManager.remove(id)`、清 journal 下载记录，状态回 Idle。
4. 进度流改 `flowOn(Dispatchers.IO)`，轮询间隔 300ms → 500ms。
5. 下载完成（SUCCESSFUL）→ `Verifying` → 校验+安装；`autoInstall=false` 时下载完成后状态回 `Available`（manifest 仍在），宿主调 `install()` 开始安装。
6. 失败分类：`STATUS_FAILED` → `Failed(DOWNLOAD_ERROR, detail=reason)`；`STATUS_PAUSED` 不再当终态，继续等（修「瞬时断网误报失败」）。
7. catch 前先 `if (t is CancellationException) throw t`。

**install(context)** 行为契约：

1. 从 `pendingInstall` 取 apk+manifest；为 null 则忽略（KDoc 写明需先 download() 完成）。
2. 整个安装过程在 `withContext(Dispatchers.IO)` 里跑，不阻塞调用线程。
3. 修好后 `autoInstall=false` 与 `Failed` 后重试两条路径真正可用。

**安装路径线程（blocker 修复）**：

- `installNow` 的阻塞部分（SHA-256、APK 解析、会话写流、fsync）整体在 IO 线程。
- `check()` 里的 `reconcile`/`currentVersionCode` 保持同步（SharedPreferences 内存读 + PackageManager 查询是毫秒级，不是 ANR 来源）。
- `StateFlow` 写入不要求主线程（线程安全）。

### 5.2 `UpdateInstaller.kt` 修复

- API 守卫：`setInstallReason` 仅 API 26+；`setRequireUserAction` 仅 API 31+（低版本不调用，平台默认即需要用户确认）。
- catch 返回 `FAILURE` 时把异常 message 写进 `Failed.detail`（经 installNow 透传），并加 `Log.w`。
- catch 前先 rethrow `CancellationException`。
- 签名比对改为完整集合比较：API 28+ 用 `SigningInfo`，待装包 `signingCertificateHistory` 包含已装包当前签名则通过（签名轮换场景不再被误拦）；API <28 用 `GET_SIGNATURES` 全部签名排序后 `MessageDigest.isEqual`。
- 把「四道闸判定」（包名 / versionCode / 签名 / sha256）拆成 `internal` 纯逻辑函数，供 JVM 单测直接覆盖（见 5.7）。

### 5.3 `UpdateDownloader.kt` / `UpdateJournal.kt` 修复

- `progress()` 终止条件改为 `status == SUCCESSFUL || status == FAILED`（PAUSED 继续等）。
- 下载完成/失败/放弃后：删除 APK 文件 + `DownloadManager.remove(id)`。
- APK 清理规则：`SUCCESS`、`DOWNLOAD_ERROR`、`CHECKSUM_MISMATCH`、`SIGNATURE_MISMATCH`、`PACKAGE_MISMATCH`、`DOWNGRADE`、`INVALID` 时清理；`ABORTED`/`BLOCKED`/`CONFLICT`/`PERMISSION_REQUIRED`/`STORAGE` 保留供重试。
- `UpdateJournal` 扩展字段：`downloadId`、`manifestJson`（整个 UpdateManifest 序列化）、`installedVersionCode`（已装待确认标记）。`begin()` 改用 `commit()`（已在 IO 线程，不阻塞主线程）。

### 5.4 进程被杀恢复

恢复入口有两个：`configure(context, config)`（更早）和 `check(context)`（必经路径）。`check` 一定有 context，保证按 README 旧接法 `configure(config)` 的宿主在首次 check 时也能恢复；`configure(config)` 的 KDoc 注明「进程恢复在首次 check 时进行」。README 快速开始改用 `configure(context, config)`。

**`installedVersionCode` 标记规则**（防「升级成功」提示重复弹或丢失）：

- **写入**：任何路径判定「已装」（reconcile 命中、onInstallResult SUCCESS 分支）且当前 `_state.value !is UpdateState.Installed` 时写入；状态已是 Installed（同一安装的重复确认）不重复写。背景：安装成功必然杀进程，新进程 configure 里 reconcile 先清账置 Installed，随后 SUCCESS 回执才到——若 SUCCESS 分支无条件再写标记，用户下次冷启动会再弹一次「升级成功」。
- **消费**：configure(context, config) 与 check(context) 开头调用，命中则置 `Installed(code)`、清标记（check 命中后 return null）。

**恢复顺序**：

1. **已装待确认**：消费 `installedVersionCode` 标记（见上）。
2. **在途下载续接**：journal 有 `downloadId` → 查 DownloadManager 实际状态：
   - 进行中 → 重新订阅进度；
   - 已成功 → 从 `manifestJson` 反序列化 manifest、`completedFile` 拿 APK，重建 `pendingInstall`；`autoInstall=true` 续走校验+安装，`autoInstall=false` 置 `Available`（宿主调 `install()`）——恢复必须遵守宿主的 autoInstall 配置；
   - 已失败 → 清记录并置 `Failed(DOWNLOAD_ERROR)`。
3. **在途安装对账**（现有 reconcile 逻辑不变）。

### 5.5 后台确认页（`onInstallResult` PENDING_USER_ACTION）

- 收到 `PENDING_USER_ACTION`：总是先把 confirm Intent 存入 `pendingUserAction`。
- 前台（`ActivityManager` importance ≤ `IMPORTANCE_VISIBLE`）→ 尝试 `startActivity` 拉起，成功则清除 `pendingUserAction`；失败保留。
- 后台 → 不拉起，保留 `pendingUserAction`，状态置 `Installing`；README 教宿主在 `onResume` 调 `consumePendingUserAction()?.let { startActivity(it.addFlags(NEW_TASK)) }`。
- importance 判断抽成 `internal fun isForeground(context): Boolean`，测试可 shadow。
- 备选方案（builder 可挑战）：总是存 + 总是尝试拉起 + 收到任何后续回执时清除。推荐前台判断方案，因它不依赖宿主配合。

### 5.6 `HttpUpdateSource` / `UpdateManifest` 加固

- 整个 fetch 包 `withTimeout(timeoutMs * 4)`，杜绝慢速 drip 服务器让 check() 永久卡在 Checking。
- 响应体读取上限 64KB，超限按失败处理。
- 重定向拒绝 https→http 降级（scheme 降级即拒绝）。
- `ManifestJson.parse` 校验 `apkUrl` 非空且以 `http://`/`https://` 开头，否则返回 null。
- 清单 JSON 解析失败仍返回 null（由 check() 统一映射为 `Failed(NETWORK_ERROR)`）。

### 5.7 测试（批次 1 必须带上）

新增测试依赖：`robolectric`、`kotlinx-coroutines-test`、`mockwebserver`（仅 testImplementation，不影响发布物）。Robolectric 选最新 stable（撰写时 4.19 仍是 beta）；已核实 `android-all` 仓库已有 SDK 37（Android 17）产物，compileSdk 37 可覆盖；若默认 SDK 超出支持范围，用 `@Config(sdk=[...])` 钉到受支持版本。

- `AppUpdate` 编排：注入 internal 可替换 scope/dispatcher + Fake `UpdateSource`，覆盖 check 并发、download 重入取消、autoInstall=false → Available、reset 取消、onInstallResult 各分支（含前后台两个分支）。
- `UpdateInstaller` 四道闸：用 5.2 拆出的纯逻辑函数做 JVM 单测（CHECKSUM/PACKAGE/DOWNGRADE/SIGNATURE 全覆盖，含签名轮换用例）。
- `HttpUpdateSource`：mockwebserver 覆盖 200、重定向、https→http 拒绝、超大响应、超时、坏 JSON、apkUrl 非法。
- `UpdateJournal`：Robolectric SharedPreferences 覆盖新字段读写与清理。
- `UpdateDownloader`：`isFinished` 纯逻辑（PAUSED 不终止）单测。
- 现有 5 个测试文件保留，`Sha256Test` 改为对 `ofFile` 断言已知摘要常量（删 `ofBytes` 后）。

### 5.8 死代码与风格清理

- 删 `FixedUpdateSource`（无人使用的 internal 死代码）、`Sha256.ofBytes`、`HttpUpdateSource` 空 if。
- `signatureFlags()` 移到 `Compat.kt`，与 `signaturesCompat()` 放一起。
- 测试方法名统一英文（`InstallReconciliationTest` 的中文方法名改英文）。

### 5.9 文档同步（批次 1）

- README：null 语义、install() 用法、autoInstall=false 流程、后台确认页处理、环境要求（消费方 compileSdk ≥ 37）、ProGuard 说明、坐标版本号更新为 0.1.2、状态机图补 Failed 边、快速开始与 API 表改用 `configure(context, config)`。
- CHANGELOG：新增 0.1.2 条目（Keep a Changelog 分组：Fixed/Changed）；修正 0.1.1 条目里 internal `AppUpdate.reconcile` 的表述。
- LICENSE 版权行提交。
- sample：README 描述从「一个按钮」改为三个按钮，并注明 `MANIFEST_URL` 需自建清单服务。

## 6. 批次 2（0.2.0）—— 工程标准

1. **explicit API**：`appupdate` 模块开 `explicitApi()`，补齐 public 声明。
2. **二进制兼容**：应用 `binary-compatibility-validator`，提交 `api/` dump，CI 加 `apiCheck`；README 写一句弃用策略（0.x 小版本内不删符号，只加 `@Deprecated`）。
3. **Java toolchain**：两个模块 `jvmToolchain(17)`。
4. **依赖修正**：`kotlinx-coroutines-core` 改 `api`、`kotlinx-coroutines-android` 改 `implementation`（catalog 补 core 条目）；版本目录升级到当前稳定版（builder 实现时查 Maven Central）。
5. **POM 元数据**：`name` / `description` / `url` / `licenses` / `developers` / `scm` 补齐。
6. **CI 门禁**：触发器加 `push: [main]` + `pull_request`；步骤改为 `./gradlew check` + `:appupdate:lintRelease` + `:appupdate:publishToMavenLocal`（验证 JitPack 实际发布命令）+ wrapper-validation。
7. **dependabot.yml**：`gradle`（weekly，目录 `/`）+ `github-actions`（weekly，目录 `/`）。
8. **依赖校验**：`./gradlew --write-verification-metadata sha256` 生成 `verification-metadata.xml`。
9. **版本单一来源**：CI 步骤校验 git tag == `libVersion`；tag 统一为 annotated。
10. **API 清理（0.2.0 允许加不允许改）**：
    - `InstallResultReceiver` 与两个 intent 常量改 `internal`。
    - `AppUpdate.source()` 标记 `@Deprecated`，新增 `setSource()`（动词命名）。
    - `InstallStatus` 新增 `TIMEOUT`（映射 `STATUS_FAILURE_TIMEOUT`），补单测。
    - `AppUpdateConfig` 新增 `allowedOverMetered` / `allowedOverRoaming`（默认 true，保持现状行为）。
    - 新增公开 `AppUpdate.cancel()`（取消在途下载，内部复用 5.1 的取消逻辑）。
11. **文档补全**：
    - README 英文段补到与中文同等信息量（接入坐标、清单 JSON、API 表、状态机、对账语义、环境要求）。
    - README 加 InstallStatus 17+1 项对照表（含义/出现阶段/建议动作）。
    - README 顶部加 JitPack 版本徽章 + Apache-2.0 徽章，正文加 CHANGELOG 链接。
    - CHANGELOG 改 Keep a Changelog 格式（`## [x.y.z] - YYYY-MM-DD` + Unreleased 段 + compare 链接）。
    - sample：补 `sample/README.md`（修改 MANIFEST_URL、自建清单、真机运行步骤）；可选加 launcher icon。
12. **社区文件**：`SECURITY.md`（支持版本 0.1.x+，GitHub 私密漏洞报告）、`CONTRIBUTING.md`（构建/测试命令、风格、PR 要求）、`CODE_OF_CONDUCT.md`（Contributor Covenant）、`SUPPORT.md`（指向 Issues）、`.github/ISSUE_TEMPLATE/bug_report.yml` + `feature_request.yml`、`.github/PULL_REQUEST_TEMPLATE.md`。
13. **仓库门面**：topics（android、kotlin、in-app-update、packageinstaller、downloadmanager、apk-update、library）、homepage（JitPack 页面）、关闭 wiki。
14. **GitHub Release**：补建 0.1.0 / 0.1.1 Release（正文取 CHANGELOG），0.1.2 / 0.2.0 随发版创建，最新一版设为 Latest。

## 7. Backlog（明确不做，记录在案）

- Maven Central 发布（需 Sonatype 账号 + 域名验证 + GPG）。
- instrumented test / 真机 CI。
- 通知标题本地化 / `notificationTitle` 配置项。
- 差分更新、Play In-App Updates、强制更新 UI、多进程支持、Compose sample。
- 后台确认页的通知拉起方案（0.1.2 用前台判断 + 宿主 onResume 兜底，若仍有问题再升级）。

## 8. 测试策略

- 批次 1：Robolectric + coroutines-test + mockwebserver，覆盖 5.7 列出的全部用例；现有 JVM 单测保留并扩展。
- 批次 2：`apiCheck` 进 CI；lint 进 CI；不加新测试类型。
- 每批发版前本地跑 `./gradlew :appupdate:testDebugUnitTest :appupdate:lintRelease :appupdate:assembleRelease :sample:assembleDebug` 全绿才打 tag。

## 9. 发布流程

1. 批次 1 完成 → 全绿 → 发布 commit 先把 `gradle.properties` 的 `libVersion` 改成 `0.1.2` → commit → tag `0.1.2`（annotated）→ push → JitPack 构建 → 确认坐标 `com.github.x1ao1uo:android-appupdate:0.1.2` 可拉取 → 创建 GitHub Release 0.1.2。
2. 批次 2 完成 → 全绿（含 apiCheck）→ 发布 commit 先 bump `libVersion` 为 `0.2.0` → commit → tag `0.2.0` → 同上。
3. LICENSE 版权行随批次 1 第一个 commit 提交。

## 10. 留给 builder 的决定（已明确可自行决定）

- journal 字段命名与序列化格式（SharedPreferences 键名）。
- `isForeground` 的 importance 阈值与 API 差异处理。
- `PendingInstall` 的具体形态（data class 或两个字段）。
- Robolectric 对 DownloadManager/PackageInstaller 的 shadow 覆盖度不足时，抽窄接口的具体形状。
- 测试用例的具体命名与断言粒度。
- README 英文段的具体措辞（信息量须与中文对齐）。

## 11. 我的 calls（用户可在批准时推翻）

1. 0.1.2 不改公开 API 签名；`source()` 改名、枚举加值、internal 化全部放 0.2.0。
2. 后台确认页推荐「前台判断 + 宿主 onResume 兜底」，不引入通知拉起。
3. 签名比对 0.1.2 就修（含签名轮换兼容），因为轮换用户会被永久拦住。
4. 下载续传（进程被杀后接续）放 0.1.2，因为这是「进程被杀继续」卖点的兑现。
5. `autoInstall=false` 下载完成后状态回 `Available`（不新增状态分支，避免破坏宿主 when 穷尽性）。
6. 不强制 https，保留内网 http 场景；只拒绝 https→http 降级。
