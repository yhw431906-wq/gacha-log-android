# GachaLog（抽卡录）

轻量、纯本地存储、零自建后端的 Android 原生抽卡记录管理应用（Kotlin + Jetpack Compose + Material 3）。

## 支持游戏（v0.1）

| 厂商通行证 | 支持游戏 | 区服 / 登录方式 |
| --- | --- | --- |
| 鹰角网络 | 《明日方舟》 | 官服（密码 / 短信验证码 + 官方极验滑块）、B服（内嵌 B 站官方网页密码/短信授权） |
| 鹰角网络 | 《明日方舟：终末地》 | 官服（与《明日方舟》共用同一鹰角通行证一键同步，另支持抽卡链接兜底） |
| 米哈游 | 《崩坏：星穹铁道》 | 官服（米游社扫码 + 一键存图跳转、短信验证码 + 官方极验滑块、粘贴抽卡链接兜底） |

> 架构已预留《原神》《绝区零》等米家游戏扩展注册位。

## 核心特性

- **纯本地永久保存与增量去重**：基于 Room（SQLite）按 `(game_id, server_channel, uid, record_id)` 唯一约束幂等合并，超出官方查询期限的历史抽卡记录永久保留在手机本地。
- **高隐私安全设计**：绝不保存任何明文密码，登录 Token / Cookie 仅通过 `EncryptedSharedPreferences`（Android Keystore AES-256）加密存放于本机，不上传任何第三方服务器。
- **精细分池与真实保底规则**：不共享保底的卡池严格独立统计（如星铁常规池 vs 联动池、方舟限定/联动/特殊池结束水位清零 vs 标准/中坚跨期继承、终末地 80 小保底 / 120 当期 UP / 240 信物 / 免费加急十连隔离 / 武库申领独立保底）。
- **浅色纸感 / 暗黑高对比双主题**：综合欧气评级、三栏汇总卡、按历史卡池分组卡片与伴生高星头像排，角色头像与卡池元数据支持社区 CDN 热更新。
- **开放导入与导出**：米家原生支持 **UIGF v4.0** 导出及 UIGF v2~v4 / SRGF 导入；方舟与终末地支持社区 JSON 与 UTF-8 BOM Excel CSV 导入导出。
- **AI 视觉截图识别导入（BYOK）**：支持自带 API Key 直连 **DeepSeek（`deepseek-flash`）**、通义千问 Qwen-VL、智谱 GLM-4V、OpenAI 及任意 OpenAI 兼容多模态接口，自动切片识别超长截图，强制经由人工校对预览与重叠时间段防重预警后再入库。
- **应用内一键更新与自动清理安装包**：支持检测 GitHub Releases、展示更新日志并流式下载 APK 覆盖升级（保留全部本地抽卡数据），升级后自动清理无用 `.apk` 安装包与临时缓存。

---

## 本地构建与测试

环境要求：JDK 17+（推荐 JDK 21/25）、Android SDK（`compileSdk 37` / `build-tools 36.0.0`）。

```bash
./gradlew testDebugUnitTest assembleDebug
```

---

## GitHub Actions 自动签名打包配置

仓库内 [.github/workflows/build.yml](.github/workflows/build.yml) 支持：
- 推送或 PR 到 `main`：自动运行全部单元测试并构建 Debug APK Artifact；
- 推送版本标签（例如 `git tag v0.1.0 && git push origin v0.1.0`）：自动使用固定 Release Keystore 编译正式签名 APK 并发布到 **GitHub Releases**，供 App 内一键覆盖升级且保留全部本地数据。

### 首次配置固定签名密钥（仅需操作一次）

1. 在本地安全目录生成 Release Keystore（**切勿提交到 Git 仓库**）：
   ```bash
   keytool -genkey -v -keystore gachalog-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias gachalog
   ```
2. 将 Keystore 转为 Base64 字符串：
   - **Windows PowerShell**：`[Convert]::ToBase64String([IO.File]::ReadAllBytes("gachalog-release.jks")) | Set-Clipboard`
   - **macOS / Linux**：`base64 -i gachalog-release.jks | tr -d '\n'`
3. 打开 GitHub 仓库 → **Settings → Secrets and variables → Actions → New repository secret**，依次添加以下 4 个 Secrets：
   - `RELEASE_KEYSTORE_BASE64`：上一步生成的 Base64 文本
   - `RELEASE_STORE_PASSWORD`：Keystore 密码
   - `RELEASE_KEY_ALIAS`：密钥别名（如 `gachalog`）
   - `RELEASE_KEY_PASSWORD`：密钥密码

## 许可证

本项目基于 [MIT License](LICENSE) 开源。
