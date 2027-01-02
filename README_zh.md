# ChiyoGram

[English](README.md) | **简体中文**

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Telegram Core](https://img.shields.io/badge/Telegram%20Core-13.5.0-26A5E4?logo=telegram&logoColor=white)](https://github.com/DrKLO/Telegram)
[![GitHub Release](https://img.shields.io/github/v/release/ChiyoMeow/ChiyoGram?include_prereleases&label=Release)](https://github.com/ChiyoMeow/ChiyoGram/releases)
[![CI](https://github.com/ChiyoMeow/ChiyoGram/actions/workflows/ci.yml/badge.svg)](https://github.com/ChiyoMeow/ChiyoGram/actions/workflows/ci.yml)
[![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white)](https://github.com/ChiyoMeow/ChiyoGram/releases)

**ChiyoGram** 是一个独立维护、注重隐私保护的开源 Telegram Android 客户端，衍生自已归档的 [NagramX](https://github.com/risin42/NagramX) 项目。

它在完整保留 NagramX 丰富功能的同时，清除了崩溃遥测与上游第三方服务依赖，坚持最小侵入式修改以快速跟进 Telegram 官方上游版本与安全补丁，并提供清晰可落地的 De-Google（去谷歌化）配置方案。

---

## 核心特性

- **紧追 Telegram 官方内核与安全修复** — 尽量减少对官方 Telegram for Android（当前 `13.5.0`）核心代码的侵入式修改，便于在上游发布新版本或安全补丁后第一时间跟进合并。
- **隐私强化与去遥测** — 彻底移除 Firebase Crashlytics 与 Firebase 手机号验证（`firebase-pnv`），关闭 Firebase Analytics 与广告 ID 采集，切断 Google `datatransport`（Firelog）后台上报，移除上游隐藏 Metadata 频道拉取和 `NextAloneBot` 云端设置同步，自动更新默认**关闭**。
- **De-Google（去谷歌）友好** — 既支持常规 Android 设备的开箱即用，也兼容无 Google Play Services 环境（如 GrapheneOS、无 GApps 的 LineageOS、microG）。将推送切换为 **内置 (In-App)** 或 **UnifiedPush** 后会自动关闭 Firebase Messaging 自启，并可搭配 **OSMDroid (OpenStreetMap)** 替代 Google 地图。
- **100% 开源可验证构建与安全更新** — 坚持 GPL-3.0 完整开源分发，不包含任何闭源二进制或插件运行时。基于最小权限 GitHub Actions 公开构建并内置自动化隐私防回归守卫，产出 `SHA256SUMS.txt` 与 `update-metadata.json`。内置 GitHub Releases 更新器在调用 Android 标准安装器前，会依次校验 HTTPS 域名白名单、SHA-256 摘要、包名、防降级 `versionCode` 以及签名证书一致性，不强制更新、不静默安装。
- **完整继承 NagramX 功能性** — 完整继承 NagramX 的全部功能与 `Chiyo-设置` 自定义能力，包括多引擎与 AI 翻译、本地 `.ttf` Emoji 字体管理、离线 JSON 设置导出/导入以及丰富的界面与聊天自定义选项。
- **机器人（Bot）令牌登录与多账号联动** — 支持直接使用 Telegram Bot Token 登录，提供按 Chat ID / `@username` 打开对话、Bot 专属精简界面与用户态 RPC 本地拦截，并在使用普通主账号前台聊天或收到推送唤醒时自动联动拉取机器人消息。

---

## 下载与社区

- **GitHub Releases（推荐官方渠道）**：[ChiyoMeow/ChiyoGram Releases](https://github.com/ChiyoMeow/ChiyoGram/releases)（提供 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 架构包）
- **公告频道**：[@ChiyoGram_Channel](https://t.me/ChiyoGram_Channel)
- **反馈交流群**：[@ChiyoGram_Chat](https://t.me/ChiyoGram_Chat)
- **CI 构建频道**：[@ChiyoGram_CI](https://t.me/ChiyoGram_CI)

---

## 校验官方安装包

安装前建议核验 APK 的完整性与签名指纹：

- **包名 (Application ID)**：`io.github.chiyomeow.ChiyoGram`
- **签名证书 SHA-256**：
  - `4D:4F:15:B6:EE:46:43:5B:15:DB:93:7C:22:36:A3:19:8F:2C:26:00:B2:29:44:B5:94:D7:16:5E:E0:39:E6:93`
  - （`apksigner` 十六进制：`4d4f15b6ee46435b15db937c2236a3198f2c2600b22944b594d7165ee039e693`）

本地校验命令示例：

```bash
# 1. 使用 Release 附带的 SHA256SUMS.txt 校验文件完整性
sha256sum -c SHA256SUMS.txt --ignore-missing

# 2. 使用 Android SDK Build Tools 校验 APK 签名证书指纹
apksigner verify --print-certs ChiyoGram-v*.apk
```

---

## De-Google 推荐设置（3 步）

在带有 Google Play Services 的设备上，ChiyoGram 默认使用 Google FCM 以保证开箱即用的后台推送体验。如果你希望减少 Google 服务交互，或正在使用 GrapheneOS / 无 GApps 的类原生系统，可按以下三步配置：

1. **切换推送服务**：前往 `设置 → Chiyo-设置 → 通用 → 通知 → 推送服务类型`，选择 **内置** 或 **UnifiedPush** 并重启应用。选择非 FCM 推送后，应用会自动关闭 Firebase Messaging 自动初始化。
2. **地图切换为 OpenStreetMap**：前往 `设置 → Chiyo-设置 → 通用 → 地图`，开启 **使用 OSMDroid 地图**。
3. **按需控制在线与本地组件**：保持 `设置 → Chiyo-设置 → 关于 → 更新通道` 为 **禁用**（需要时手动点“检查更新”即可）；如需彻底不调用本地 ML Kit，可在 `设置 → Chiyo-设置 → 翻译 → 选项` 中关闭 **自动识别消息语言**；在线翻译与 AI 翻译仅在主动点击或配置个人 API 时才会发出请求。

---

## 网络与隐私透明披露

ChiyoGram 对“已删除项”和“保留的可选外部服务”保持完全公开透明：

| 组件 / 服务 | ChiyoGram 当前状态 |
| :--- | :--- |
| **Firebase Crashlytics** | **已彻底移除**（Gradle 插件、依赖、Manifest 与初始化代码均已删除） |
| **Firebase 手机号验证 (`firebase-pnv`)** | **已彻底移除**（剥离依赖并通过 `BuildVars.SUPPORTS_FPNV = false` 禁用） |
| **Firebase Analytics 与广告 ID** | **已禁用**（`firebase_analytics_collection_deactivated=true`、`google_analytics_adid_collection_enabled=false`、`firebase_data_collection_default_enabled=false`） |
| **Google Datatransport (Firelog / CCT)** | **已切断**（从 Manifest 移除 `TransportBackendDiscovery`、`JobInfoSchedulerService` 与 `AlarmManagerSchedulerBroadcastReceiver`，阻断 MLKit 与 FCM 向 `firebaselogging.googleapis.com` 队列写入和后台上报） |
| **上游 Telegram Metadata 频道** | **已移除**（Emoji 字体包与链接预览修复规则均改为纯本地运行） |
| **上游云端设置同步 (`NextAloneBot`)** | **已移除**（改为使用本地离线 JSON 备份与导入） |
| **可选 SIM 绑定诊断遥测 (`account.reportSimBindDiagnostics`)** | **默认禁用（仅限本机 `DEVICE_ONLY`）**（即使服务端开启 `sim_bind_diagnostics`，本地也默认阻止生成与上报可选诊断队列、禁止随设置备份导入或导出并清理残留；保留 Telegram 必需的正常 SIM 验证协议，并对本地 SIM 日志脱敏运营商编码、名称、订阅 ID 与 VPN/网络状态） |
| **GitHub Releases 自动更新** | **默认关闭 / 手动触发**（首次启动提供一次可跳过的通道选择，未显式确认前零自动联网请求；仅在主动检查更新或用户开启通道时连接 `api.github.com` 及 GitHub Release 资源域名） |
| **推送服务（FCM / microG / UnifiedPush / 内置）** | **可自由切换**（GMS 设备默认 FCM；切到内置或 UnifiedPush 自动关闭 Firebase 自启；UnifiedPush 网关可自定义） |
| **地图服务（Google Maps / OpenStreetMap）** | **可自由切换**（开启 **使用 OSMDroid 地图** 即可改用 OpenStreetMap） |
| **消息翻译与语音转文字** | **仅主动触发**（仅在用户主动调用时连接所选翻译源或自行配置的 AI API） |
| **Telegram 核心自带的 GMS / MLKit 依赖** | **为贴合上游核心而保留（运行时去谷歌）**（本地离线语种识别默认开启但已切断 Firelog 上报，且可在 `Chiyo-设置 → 翻译 → 选项` 中手动关闭；Chromecast、Google 登录、贴纸抠图等仅在主动点击时按需触发，已移除抠图模型预下载声明） |

---

## 常见问题 (FAQ)

### ChiyoGram 和原版 NagramX 有什么区别？
原 `risin42/NagramX` 已归档。ChiyoGram 使用独立包名（`io.github.chiyomeow.ChiyoGram`）与独立签名密钥继续维护：彻底移除 Crashlytics、上游 Metadata 频道及 `NextAloneBot` 云同步，将更新机制替换为带完整安全校验的 GitHub Releases 更新器，并在非 FCM 推送模式下禁用 Firebase 自动初始化。

### 没有 Google 框架（GrapheneOS / LineageOS / microG）能用吗？
可以。ChiyoGram 提供**配置级 / 运行时去谷歌体验**：无 Google Play Services 时会自动回退至内置推送，完整支持 **UnifiedPush**、**microG** 与 **OpenStreetMap (OSMDroid)**，且已在 Manifest 层切断 Google `datatransport`（Firelog）后台遥测上传。需要坦诚说明的是，为保证最小化侵入、第一时间跟进官方 Telegram 内核与安全修复（并让普通用户开箱即用 FCM），APK 二进制中仍保留了按需调用的 GMS/Firebase 依赖库，因此不同于完全剔除 GMS 代码的 F-Droid 纯 FOSS 分支。

### 内置更新器如何保证下载的 APK 安全？
检查更新时仅允许访问 HTTPS 白名单域名（含重定向每一跳），交叉核对 `update-metadata.json`、`SHA256SUMS.txt` 与 GitHub API 返回的摘要；下载完成后再次校验 APK 文件 SHA-256、包名、防降级 `versionCode` 以及与当前已安装应用一致的签名证书，全部通过后才会拉起 Android 系统安装器交由用户确认。

### 官方构建是逐字节可复现构建（Reproducible Builds）吗？
目前还不是。现阶段官方发布属于**开源可验证构建**——源码、GitHub Actions 构建流程、`SHA256SUMS.txt` 与签名证书指纹均公开可审计，但尚未完成确定性时间戳与 NDK 环境的逐字节复现对齐。确定性可复现构建仍在后续版本的长期规划中。

---

## 从源码构建

### 环境要求
- **JDK 21**
- **Android SDK**（`compileSdk 37` / `targetSdk 36` / `minSdk 27` / Build Tools `36.0.0`）
- **Android NDK** `27.2.12479018` 与 `28.2.13676358`
- **CMake** `3.31.6+`、**Ninja** 与 **NASM**

### 构建步骤

1. 克隆仓库及全部子模块：

   ```bash
   git clone --recursive --shallow-submodules https://github.com/ChiyoMeow/ChiyoGram.git
   cd ChiyoGram
   ```

   如果已克隆但未拉取子模块：

   ```bash
   git submodule update --init --recursive --depth=1
   ```

2. 前往 [Telegram Developer Portal](https://my.telegram.org/auth) 申请独立的 `TELEGRAM_APP_ID` 与 `TELEGRAM_APP_HASH`，并在项目根目录创建 `local.properties`（同样支持通过环境变量传入）：

   ```properties
   sdk.dir=/path/to/Android/Sdk
   TELEGRAM_APP_ID=<your_telegram_app_id>
   TELEGRAM_APP_HASH=<your_telegram_app_hash>

   # 可选：仅需 Google Maps 时配置（OpenStreetMap 无需此项）
   GOOGLE_MAPS_API_KEY=<your_google_maps_api_key>

   # 仅构建 release/staging 需要（debug 构建无需发布密钥）
   KEYSTORE_FILE=/path/to/your-release.p12
   KEYSTORE_PASS=<your_keystore_password>
   ALIAS_NAME=<your_key_alias>
   ALIAS_PASS=<your_key_password>
   ```

3. *（可选，如果你在自己的 Fork 中需要 FCM）* 替换 `TMessagesProj/google-services.json` 为与你包名匹配的 Firebase 客户端配置。

4. 指定目标 ABI（`arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 或 `universal`）开始构建：

   **Linux / macOS：**
   ```bash
   NATIVE_TARGET=arm64-v8a ./gradlew :TMessagesProj:assembleDebug --no-daemon
   ```

   **Windows (PowerShell)：**
   ```powershell
   $env:NATIVE_TARGET = "arm64-v8a"
   .\gradlew.bat :TMessagesProj:assembleDebug --no-daemon
   ```

---

## GitHub Actions 自动化构建

仓库 `.github/workflows/` 下包含两套最小权限工作流：

- **`ci.yml`**：用于 Push 与 PR 检查，仅拥有 `contents: read` 权限且**不接触任何仓库 Secrets**，执行脚本自测、隐私防回归检查与临时签名 Debug 编译。
- **`release.yml`**：仅支持手动 `workflow_dispatch` 触发，并行构建 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`（可选 `universal`）Release APK，校验包名/版本号/签名证书一致性并生成 `SHA256SUMS.txt` 与 `update-metadata.json`，默认仅产出 Artifact，显式勾选后才发布至 GitHub Releases。

`release.yml` 所需的 7 个仓库 Secrets：
- `TELEGRAM_APP_ID`
- `TELEGRAM_APP_HASH`
- `GOOGLE_MAPS_API_KEY`
- `KEYSTORE_BASE64`（发布签名密钥文件的 Base64 编码）
- `KEYSTORE_PASS`
- `ALIAS_NAME`
- `ALIAS_PASS`

---

## 许可证与上游致谢

ChiyoGram 遵循 **GNU General Public License v3.0 (GPL-3.0)** 开源协议，详见 [LICENSE](LICENSE)。

ChiyoGram 基于 [NagramX](https://github.com/risin42/NagramX) 开发，并受益于以下上游开源项目的贡献：

- [Telegram for Android](https://github.com/DrKLO/Telegram)
- [NagramX](https://github.com/risin42/NagramX)
- [Nagram](https://github.com/NextAlone/Nagram)
- [Nekogram](https://github.com/Nekogram/Nekogram)

### 延伸致谢

- [AyuGram](https://github.com/AyuGram/AyuGram4A)
- [Cherrygram](https://github.com/arsLan4k1390/Cherrygram)
- [Dr4iv3rNope](https://github.com/Dr4iv3rNope/NotSoAndroidAyuGram)
- [exteraGram](https://github.com/exteraSquad/exteraGram)
- [Momogram](https://github.com/im030/Momogram) 与 [Nekogram X](https://github.com/NekoX-Dev/NekoX)（机器人登录实现与 Bot 模式 RPC 守卫参考）
- [OctoGram](https://github.com/OctoGramApp/OctoGram)
