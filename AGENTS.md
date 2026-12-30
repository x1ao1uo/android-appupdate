# android-appupdate 协作规则

本文件是本仓协作规则真源；`CLAUDE.md` 仅引用本文件（`@AGENTS.md`）。

真源顺序：源码 > 测试与 CI 校验 > `README.md` / `CONTRIBUTING.md` 现行说明 > `CHANGELOG.md`。

## 定位与边界（最重要）

这是一个**独立发布的纯应用内升级 Android 库**（不是业务 App）：

- 通过 JitPack 对外提供坐标 `com.github.x1ao1uo:android-appupdate:<tag>`（POM 里 `groupId = com.github.x1ao1uo.android-appupdate`、`artifactId = appupdate`、`version = libVersion`，JitPack 折叠成上面的坐标）。
- 核心做法：系统 `DownloadManager` 下载 + `PackageInstaller` 会话安装（静态 receiver 收结果）+ SHA-256 与 APK 签名主体双校验。**不承诺静默安装**（普通签名系统必弹一次确认，这是 Android 设计约束）。
- **消费方**是多个业务 App（六仓里的若干 App 经 JitPack 依赖它，部分 App 还另有一层 `core/appupdate` 包装模块调用它——本仓库是底层库源码，不是那层包装）。

### 红线

1. **本库不是六仓 NIA 骨架成员**：不要在本库引入 Now in Android 子模块、`Nia*` 组件或六仓契约。`core/appupdate` 那层包装才面向宿主 NIA UI，本库只提供纯逻辑与 `StateFlow`。
2. **零 UI / 零 Compose / 零 OkHttp / 零 Hilt**：运行时依赖只有 `coroutines`（`api` 给 `coroutines-core`，`implementation` 给 `android`）和 `kotlinx-serialization-json`（`implementation`）。新加运行时依赖几乎从来都不是答案（见 `CONTRIBUTING.md`），确需新增必须论证并说明对消费方传递依赖的影响。
3. **显式 API 模式**：`appupdate` 开了 `kotlin { explicitApi() }` —— 每个 `public` 声明必须写可见性修饰符和显式返回类型；`api`/`implementation` 作用域按「公开签名是否出现该类型」选择，别把公开签名泄漏的类型只放 `implementation`。
4. **安全与正确性不可退化**（`README.md` 承诺的能力边界）：
   - 不动全局 TLS 配置、不 `trustAllHosts()`，拒绝 `https` → `http` 降级下载；
   - 安装结果必须可枚举（取消 / 被拦 / 冲突 / 不兼容 / 超时 / 包损坏 / 空间不足），不得退化成只报「成功/没成功」；
   - SHA-256 + 包名 + 签名主体（支持签名轮换）+ 防降级校验不能被绕过；下载/重试逻辑注意 `DownloadManager` 同名文件重复写问题（见近期提交 `fix(update): isolate repeated APK downloads`）；
   - 本库不含任何证书与密钥：`.gitignore` 已忽略 `*.jks`/`*.keystore`/`keystore.properties`，禁止提交签名材料或真实口令。
5. **对外承诺同步文档**：改公开 API、默认行为、清单字段或能力边界时，同一次变更更新 `README.md`（**中文与 English 两段都要同步**）和 `CHANGELOG.md` 的 `## [Unreleased]`。公开 KDoc 用中文（house style，IDE 直接展示给用户）。

## 技术栈与构建

- `namespace = io.github.x1ao1uo.appupdate`，`compileSdk = 34`（刻意压低以扩大消费方兼容面，最高用到的 API 34 常量编译期内联；**不要随手抬 compileSdk**，抬高会抬高消费方 `minCompileSdk` 门槛），`minSdk = 24`，Java/Kotlin 目标 JVM 17。
- JDK 21（`jvmToolchain(21)` + `-Xjdk-release=17`，Robolectric SDK 37 测试需要 Java 21）；AGP / Kotlin 版本见 `gradle/libs.versions.toml` 与 `gradle/wrapper`；`jitpack.yml` 指定 openjdk21、`publishToMavenLocal -x test`。
- 依赖校验哈希钉在 `gradle/verification-metadata.xml`：新增或升级依赖后必须执行 `./gradlew --write-verification-metadata sha256 <tasks>` 并**提交更新后的 `verification-metadata.xml`**，否则消费方/CI 构建会校验失败。

## 常用命令与验收门禁

与 `CONTRIBUTING.md` 和 `.github/workflows/ci.yml` 保持一致：

```bash
# 日常自检（单测 + lint + 出包）
./gradlew :appupdate:testDebugUnitTest :appupdate:lintRelease :appupdate:assembleRelease

# CI 全量门禁（含发布任务与 sample 构建验证）
./gradlew check :appupdate:lintRelease :sample:assembleDebug :appupdate:publishToMavenLocal

# 刷新依赖校验哈希（仅在新增/升级依赖时）
./gradlew --write-verification-metadata sha256 check :appupdate:lintRelease
```

- 测试栈：JUnit 4 + Robolectric（SDK 配置在 `src/test/resources/robolectric.properties`）+ `kotlinx-coroutines-test` + MockWebServer；`unitTests.isReturnDefaultValues = true`、`isIncludeAndroidResources = true` 已开启。纯逻辑写纯 JVM 单测。
- PR / 提交标准（`CONTRIBUTING.md`）：新增或更新的测试须做到**改前失败、改后通过**；验收说明里写明动机、测试覆盖点和公开 API 变化（新增/弃用/行为变化），并对照 `README.md` 与 `CHANGELOG.md`。
- 测试失败、跳过、未执行都不算通过；不得用空断言或注释掉的断言凑数。

## 版本与发布（发版需明确授权）

- 版本唯一来源：`gradle.properties` 的 `libVersion`（当前 `0.2.3`）。
- **发布 tag 必须等于 `libVersion`（不带 `v` 前缀）**：CI `ci.yml` 在 tag 构建时逐字比对 `${github.ref_name}` 与 `libVersion`，不一致直接失败（例如版本 `0.2.3` 对应 tag `0.2.3`）。
- 发布只走 GitHub tag 触发 JitPack 构建，不手工改 POM 坐标或往仓里塞发布产物；未获明确授权不执行 `git push`、不打 tag、不发版。
- 安全漏洞按 `SECURITY.md` 私下报告，不开公开 issue 披露细节。
