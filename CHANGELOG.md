# Changelog

## 0.1.0 — 2026-12-21

首个可用版本。

- `AppUpdate.configure / state / check / download / install / openUnknownSourcesSettings / consumePendingUserAction / reset`
- 清单：`versionCode / versionName / apkUrl / sha256 / sizeBytes / notes / minSupportedVersionCode`，未知字段忽略，坏 JSON 按「无更新」处理
- 下载：系统 `DownloadManager`，进度用 `Flow` 轮询，不引第三方下载框架
- 校验：SHA-256（清单给了才校验）+ `GET_SIGNING_CERTIFICATES` 签名主体比对 + 包名比对 + 降级拦截
- 安装：`PackageInstaller` 会话（`MODE_FULL_INSTALL` + `USER_ACTION_REQUIRED`），写流 → `fsync` → `commit`
- 回执：库清单静态注册 `InstallResultReceiver`（`exported=false`），`EXTRA_STATUS` 映射为 `InstallStatus` 枚举
- 15 个纯 JVM 单测：清单解析、状态码映射、版本比较、SHA-256、进度换算
