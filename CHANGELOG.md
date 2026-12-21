# Changelog

## [0.1.2] - 2026-12-21

修掉会让库在真实设备上直接坏掉的缺陷（主线程 ANR、API 24–30 安装必败、`install()` 空操作），并补齐进程被杀后的恢复。

### Fixed

- **主线程 ANR**：安装路径的 SHA-256、APK 解析、会话写流与 fsync 全部移出主线程（`Dispatchers.IO`）；下载进度轮询也改到 IO 线程，间隔 300ms → 500ms
- **API 24–30 安装必败**：`setInstallReason`（API 26）与 `setRequireUserAction`（API 31）按系统版本守卫
- **`install()` 是空操作**：待安装的 APK 与清单改从独立记录取，`autoInstall = false` 与失败后重试两条路径都真正可用；`autoInstall = false` 下载完成后状态回到 `Available`
- **没有取消与防重入**：重复 `download()`、`reset()`、`configure()` 会取消上一轮并移除系统下载条目
- **后台确认页静默卡死**：App 在后台时不再依赖 `startActivity` 抛异常，确认页 Intent 一律保留，宿主 `onResume` 用 `consumePendingUserAction()` 兜底
- **`check()` 并发安全**：并发调用合并为一次请求；下载/安装进行中时忽略；拉清单期间完成安装不再被覆盖
- **下载状态误判**：`STATUS_PAUSED`（等网络/存储恢复）不再当成失败；瞬时断网不再误报 `DOWNLOAD_ERROR`
- **签名比对**：支持签名轮换（API 28+ `signingCertificateHistory`）与多签名完整集合比较
- **清单源加固**：整体超时（`timeoutMs × 4`）、响应体 64KB 上限、拒绝 `https → http` 重定向降级、`apkUrl` 必须是 http(s) 地址
- **记账本落盘**：`beginInstall` / `markInstalled` 改用 `commit()`

### Added

- **进程恢复**：`configure(context, config)` 与 `check()` 会消费「已装待确认」标记、续接在途下载、对账在途安装、清理孤儿 APK
- **已装待确认标记**：安装回执认出的「已装」会持久化，宿主下次进来读到 `Installed` 后被消费
- 测试基建：Robolectric、kotlinx-coroutines-test、MockWebServer；新增状态机、恢复、四道闸、清单源、记账本测试
- README 补环境要求（消费方 compileSdk ≥ 37）、ProGuard 说明、后台确认页处理、安装与重试流程

### Changed

- `UpdateSource.fetch()` 返回 null → `Failed(NETWORK_ERROR)`（与实现一致，此前文档写成「按没有更新处理」）
- `source()` 与 `configure()` 调用顺序无关（`configure` 不再清掉自定义来源）

## 0.1.1 — 2026-12-21

修一个会「把成功的升级报成失败」的问题，并明确不做网络类型限制。

- **新增在途安装记账本**（`UpdateJournal`，SharedPreferences）：提交安装会话前记下目标 `versionCode` 与会话 id
- **新增对账**（`InstallReconciliation`）：下次启动时若已装版本号达到目标，直接判定为 `Installed`。系统换包时给在途会话回的 `FAILURE_ABORTED` / `FAILURE_CONFLICT` 不再被当成失败
- **丢弃历史回执**：没有在途记录、或会话 id 对不上的失败回执一律忽略（成功回执仍然认）
- **`configure(context, config)` 重载**：初始化时立刻对账，完成提示不会再被后续检查顶成 `Idle`
- 下载器显式 `setAllowedOverMetered(true)` + `setAllowedOverRoaming(true)`：移动网络、漫游都直连下载，不引导「等 Wi-Fi」
- 下载失败的 `Failed.detail` 带上 `DownloadManager.COLUMN_REASON` 原因码，便于定位
- 新增 7 个单测覆盖对账规则（含本次真实事故：改点系统下载通知装好后收到 `FAILURE_ABORTED`）

## 0.1.0 — 2026-12-21

首个可用版本。

- `AppUpdate.configure / state / check / download / install / openUnknownSourcesSettings / consumePendingUserAction / reset`
- 清单：`versionCode / versionName / apkUrl / sha256 / sizeBytes / notes / minSupportedVersionCode`，未知字段忽略，坏 JSON 按「无更新」处理
- 下载：系统 `DownloadManager`，进度用 `Flow` 轮询，不引第三方下载框架
- 校验：SHA-256（清单给了才校验）+ `GET_SIGNING_CERTIFICATES` 签名主体比对 + 包名比对 + 降级拦截
- 安装：`PackageInstaller` 会话（`MODE_FULL_INSTALL` + `USER_ACTION_REQUIRED`），写流 → `fsync` → `commit`
- 回执：库清单静态注册 `InstallResultReceiver`（`exported=false`），`EXTRA_STATUS` 映射为 `InstallStatus` 枚举
- 15 个纯 JVM 单测：清单解析、状态码映射、版本比较、SHA-256、进度换算
