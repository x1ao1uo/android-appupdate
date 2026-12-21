# Changelog

## 0.1.1 — 2026-12-21

修一个会「把成功的升级报成失败」的问题，并明确不做网络类型限制。

- **新增在途安装记账本**（`UpdateJournal`，SharedPreferences）：提交安装会话前记下目标 `versionCode` 与会话 id
- **新增对账**（`InstallReconciliation` + `AppUpdate.reconcile`）：下次启动时若已装版本号达到目标，直接判定为 `Installed`。系统换包时给在途会话回的 `FAILURE_ABORTED` / `FAILURE_CONFLICT` 不再被当成失败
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
