# Mika · Personal-Lite（个人精简版）

Mika 原项目：[wangzan101/Mika](https://github.com/wangzan101/Mika)。本仓库是面向 **一台手机 + 一台平板（免 Root）** 的个人精简分支（`feat/personal-lite`），在保留原项目许可与版权声明的前提下，把「什么都能干」收敛为 **纯聊天 + 干事区 + 定时提醒 + 只读日历 + 手机操作 + 加密隐私对话**，删去语音/电话、消息渠道、浏览器/网页抓取、Linux 沙箱、小程序、插件、MCP/远程、Root/Shizuku、内容更新等重模块与大部分非必要资产。

> 2026 年上游版权与许可：**Copyright 2026 wangzan101**，代码按 **Apache License 2.0** 授权；根目录 `LICENSE` 与 `NOTICE` 原样保留。第三方依赖与许可原文见 `licenses/THIRD_PARTY_NOTICES.md` 与 `app/src/main/assets/licenses/`。改造方案与逐文件取舍见 `REFACTOR_PLAN.md`。

## 当前功能边界

### 保留

- **对话 / 干事双区**：手机底部双 Tab、平板/折叠屏侧栏与双栏；Chat 区是纯聊天（不装配前台派单、工具为空），需要办事时只能由用户点「交给干事」显式发起，再经确认面板进入干事区；Work 区保留前台自动派单、任务列表/详情、线程上下文与「问 Mika」回退。
- **定时提醒**：固定提醒与任务计划；独立 occurrence 账本（送达/推迟/完成/失败、generation 防旧令牌）；通知三个动作（去做 / 推迟 15 分钟 / 已完成）；专用提醒频道；精确闹钟与降级、重启/时间/时区恢复；1 分钟测试提醒；就绪度与 OEM 手动指引；诊断只记状态不记正文。
- **只读日历**：仅申请 `READ_CALENDAR`；查 `CalendarContract.Instances`、可见日历过滤、去重、31 天上限、脱敏与截断；对话工具 `calendar_read`、干事「今天」卡片、提醒上下文共用同一 reader；不写日历、不落盘、不写记忆/日志。
- **手机操作**：无障碍 + 虚拟屏 + 内置无线调试/ADB 助手（免 Root、无 Shizuku）；设备/应用/使用时长/系统设置/剪贴板等只读数据；可选单帧屏幕共享兜底（MediaProjection，用户前台同意、单帧即停）。
- **隐私对话**：独立 `PrivacyChatActivity`（不导出、不进最近任务、`FLAG_SECURE`），加密锁状态（Tink + Android Keystore + 加密 DataStore）与 SQLCipher 加密数据库，PBKDF2-HMAC-SHA256 + 连错冷却；默认本地局域网 Ollama，云端（含 OpenKodo）需显式确认并提示中转；不进入全局对话/搜索/记忆/任务/提醒/通知/备份/日志。
- **文件与附件**：工作区文件层、附件导入/查看/分享；只保留文件操作，不含 Linux 沙箱运行时与命令执行。
- **模型与设置**：OpenKodo 双预设（`api.openkodo.ai`）、MiniMax 思考守卫、推理档位、模型组/备援、Key 池、用量统计；备份（最小数据，排除隐私与提醒本地账本）、关于/许可/诊断/自检、语言（英文 / 简体中文 / 繁體中文）。
- **双区与隐私适配**：`WorkTodayCard`、`WorkScreen`/`WorkSidebar`/`CalendarScreen`/`HandoverSheet`，以及 `ScreenCaptureSource`（T0 树 → T1 虚拟屏帧/主屏截图 → T2 单帧 MediaProjection → T3 可选 shell，默认关；隐私对话期间禁止抓屏）、本地 `OcrLocator`、ColorOS/OriginOS 保活与配对引导。

### 已移除

AI 电话与语音通话、语音输入/TTS/ASR（含 sherpa/onnx 离线模型）、Skydive/WebRTC、小程序、内置浏览器/网页搜索抓取、消息渠道（微信 / Telegram / Discord / Slack / Feishu）、MCP/远程网关/Tailscale、悬浮胶囊、教学、通知主动学习、插件、Root/Shizuku、Linux 沙箱运行时（rootfs/PRoot/mikarun/终端）、短信/通话记录/联系人/健康/位置/媒体/通知/系统音频等广义手机数据、阿拉伯文/维吾尔文 OCR 与 Tesseract、图片/视频/TTS 生成、导出、应用内更新/求 Star/QR、评测与 companions/plugins/openspec、12 个非保留语言、大部分文档与测试。

## 隐私与备份（请先读）

- **隐私对话不备份、不导出、换机不恢复**；数据在 `noBackupFilesDir/privacy/`，系统云备份、设备迁移与应用内备份都已排除（`res/xml/backup_rules.xml`、`res/xml/data_extraction_rules.xml`、`BackupEngine` 三处排除）。
- **忘记隐私密码无法找回**：锁状态与数据库密钥由密码经 PBKDF2 派生并用 Android Keystore 包裹；只能通过「重置隐私空间」清空（先销毁密钥再删文件，crypto-shredding）。重置不可撤销。
- 隐私对话**不是端到端加密**；云端模式内容会发送给所选服务商/中转，必须在隐私设置里勾选确认，地址/模型/协议变化后需重新确认。默认使用局域网内的 Ollama，仅允许私网地址。
- 锁屏/通知：提醒通知为 `VISIBILITY_PRIVATE`，公开版本只显示通用标题；提醒与任务诊断不记录提醒正文或日历内容。隐私对话期间全局浮层/无障碍读屏/截屏被隐藏或跳过。
- 提醒的 occurrence 账本与诊断时间戳只属于本机，不随备份迁移；恢复旧备份后会清理孤儿推迟并重新排闹钟。

## 构建与安装

本仓库面向 GitHub Actions 云端构建（本机无需 JDK/Android SDK）：

- 推送 `feat/personal-lite` 会自动触发 `.github/workflows/build-apk.yml`，默认同时执行 `:app:testDebugUnitTest` 与 `:core:test`、`assembleDebug`，并做 **16 KB 页对齐硬门禁**（`zipalign -c -P 16 -v 4` + `tools/ci/check_16kb.py`）。
- 产物在 Actions 的 `Mika-PersonalLite-<sha>` artifact 里；默认 `-PdevInstall` 生成并行安装的 `com.wangzan101.mika.dev`（`Mika Dev`），可与正式包共存，但需要单独配置模型与权限；手动触发可关闭 `dev_install`。
- 可选把固定调试签名 keystore 的 base64 放进仓库 Secret `MIKA_DEBUG_KEYSTORE_B64`，让云端调试包可覆盖安装。
- 本地检查（需 JDK 17 与 Android SDK）：`tools/check.sh`（`core` / `app` 两段）；`.github/workflows/ci.yml` 走同一份脚本。

工具链：Gradle 8.11.1 / AGP 8.7.3 / Kotlin 2.1.20 / compileSdk 36 / targetSdk 35 / minSdk 29 / JDK 17；设备为 OPPO Find X8 Ultra（ColorOS）与 iQOO Pad2（OriginOS，Android 16）。

## 已知限制

- 本分支没有本地 JDK/Android SDK 时只做静态核对；**编译、单测与真机验证一律以 GitHub Actions 与目标设备为准**。
- 部分测试金样（提示词表面、循环快照）在本机无法重新生成；测试在首次运行时会写入新金样并打印 `[golden-updated]`（见 `PromptSurface.kt` / `LoopSnapshot.kt`），请在 CI 通过后把更新的金样提交回来。
- 屏幕共享兜底、OEM 保活路径、隐私加密库（SQLCipher/Tink/DataStore 版本组合）与 16 KB 对齐需要在真机与 CI 上复核；详见 `docs/dev/coloros-originos.md`、`docs/dev/architecture.md`、`docs/dev/ui.md`。

## 贡献与安全

- 这是个人分支；如需与上游协作，请先看上游的贡献说明。不要提交 API Key、keystore、备份或任何隐私数据。
- 安全问题与隐私边界问题请优先按 `REFACTOR_PLAN.md` 中的隔离矩阵与许可红线处理。

## 致谢

感谢 [wangzan101/Mika](https://github.com/wangzan101/Mika) 的原项目与所有上游贡献者；本分支沿用其 Apache-2.0 许可与版权声明，并保留第三方组件署名与许可文本。
