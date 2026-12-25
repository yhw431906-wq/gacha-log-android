# Gacha Log Android — 项目规格与开发约定

> 本文件用于向所有在该工作区启动的对话同步项目背景、需求范围、技术方案与本地环境信息。

## 1. 项目定位
- **仓库地址**：`https://github.com/yhw431906-wq/gacha-log-android`（MIT 许可证）
- **目标平台**：纯 Android（轻量小体量、纯本地存储、无自建后端服务器）
- **核心目标**：一款干净、可靠、易维护的安卓本地抽卡记录管理工具，支持应用内直接登录拉取、本地永久增量保存、兼容其他工具导出数据的导入/导出，以及通过 GitHub Releases 实现应用内一键更新。

---

## 2. 支持游戏、区服与登录方式（v0.1）

架构按**“厂商账号体系 → 游戏模块 → 角色 UID → 抽卡记录”**分层，预留未来扩展其他米哈游游戏（如《原神》《绝区零》等）的接口。

### 2.1 鹰角系（Hypergryph）
- **《明日方舟》**：
  - **官服**：鹰角通行证（支持 **账号/手机号 + 密码** 或 **手机号 + 短信验证码**；若触发人机滑块，弹窗加载官方验证页由用户手动完成）。
  - **B服（哔哩哔哩渠道服）**：内嵌 WebView 加载 B 站官方授权登录页，天然支持 **B 站密码登录** 和 **短信验证码登录**；拉取接口区分 B 服渠道参数。
- **《明日方舟：终末地》**：
  - **官服**：与《明日方舟》共用鹰角通行证登录态（`token` → OAuth → `binding_list` → `u8_token` → 分页拉取角色/武器寻访记录）。

### 2.2 米哈游系（miHoYo）
- **《崩坏：星穹铁道》**（及后续扩展的米家游戏）：
  - **官服**：
    - **手机号 + 短信验证码登录**（触发人机滑块时弹窗 WebView 完成官方验证）→ 获取 `stoken`；
    - **米游社 App 扫码登录**（生成登录二维码，支持“一键保存二维码到相册/快捷跳转米游社”以便单机扫码）→ `game_token` 换取 `stoken`；
    - 统一由 `stoken` 调用 `genAuthKey` 换取临时 `authkey` 后分页拉取 `getGachaLog`（请求间隔控制在 `300~500ms` 防止频控）；
    - **兜底入口**：保留“粘贴抽卡记录链接（URL）”直接拉取。
  - *(暂不做星铁 B 服直登，数据库预留 `channel/server` 字段。)*

---

## 3. 核心功能需求

1. **本地持久化与增量去重**
   - 使用 **Room（SQLite）** 存储在应用私有目录；
   - 按 `(game_id, server_channel, uid, record_id / seq_id)` 建立唯一约束，天然实现增量合并、永不重复、超出官方查询期限的历史数据永久保留；
   - 支持多账号 / 多 UID 切换管理；
   - 预留数据库 Schema 版本迁移机制，大版本迁移前自动备份本地数据。
2. **安全存储**
   - 仅在手机本地通过 **EncryptedSharedPreferences / Android Keystore** 加密保存登录 Token/Cookie；
   - **绝不明文保存用户密码**，不向任何第三方服务器上传账号凭证或抽卡数据。
3. **兼容外部工具导入 / 导出**
   - **米家游戏**：原生支持 **UIGF v4.0** JSON 导入与导出（导入时兼容旧版 SRGF / UIGF v2~v3）；
   - **明日方舟 & 终末地**：支持主流开源社区工具的 JSON 导入与导出，并提供 CSV 导出；
   - 手机换机或备份可直接通过导出/导入 JSON 文件完成。
4. **数据可视化与 UI 美术**
   - 使用 **Jetpack Compose + Material 3**，界面简洁现代、注重视觉质感与暗色/浅色主题适配；
   - 分游戏、分卡池展示：总抽数、当前保底水位进度条、出金（6★/5★）平均抽数、小保底歪率、出金历史时间线与明细列表。
5. **自动打包与应用内更新**
   - **CI/CD（GitHub Actions）**：推送版本标签（如 `v0.1.0`）时，GitHub 云端自动编译 Release `.apk` 并发布到 **GitHub Releases**；
   - **统一签名密钥**：使用固定 Release Keystore 签名（密钥通过 GitHub Actions Secrets 注入，**严禁提交进代码仓库**），确保覆盖更新时保留全部本地抽卡数据；
   - **应用内一键更新**：App 启动或用户手动点击“检查更新”时查询 GitHub Releases 最新版本，弹窗展示更新日志，点击“立即更新”自动下载 `.apk` 并调用系统安装器覆盖升级。

---

## 4. 技术栈选型
- **语言与 UI**：Kotlin + Jetpack Compose（Material 3）
- **本地存储**：Room (SQLite) + EncryptedSharedPreferences
- **网络与序列化**：OkHttp + Kotlinx Serialization
- **异步与架构**：Kotlin Coroutines / Flow + MVVM 分层架构

---

## 5. 本地开发环境（已配置完毕）
- **Git**：`D:\04_AI与项目工作区\Git`（已加入系统 `PATH`）
- **Android Studio**：`C:\Program Files\Android\Android Studio`（工作区快捷方式：`D:\04_AI与项目工作区\Android Studio.lnk`）
- **Android SDK**：`D:\Android\Sdk`（已设用户环境变量 `ANDROID_HOME`、`ANDROID_SDK_ROOT`，`platform-tools` 已加入用户 `PATH`）
- **Android 用户/AVD 目录**：`D:\Android\.android`（`ANDROID_USER_HOME`）
- **Gradle 缓存目录**：`D:\Android\.gradle`（`GRADLE_USER_HOME`）
- **本地代理**：Android Studio 已配置 `127.0.0.1:7897`

---

## 6. 协作约定
- 每次完成阶段性开发后，经用户确认再执行 `git add / commit / push` 同步到 GitHub；
- 严禁将任何 Keystore 文件、签名密码、个人 Token/Cookie 提交到 Git 仓库；
- 保持代码模块化、清晰可读，优先跑通编译与核心功能闭环，再逐步打磨 UI 细节。
