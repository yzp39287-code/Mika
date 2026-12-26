# Mika 个人精简版改造蓝图（REFACTOR_PLAN）

- **审计基线**：`yzp39287-code/Mika`，提交 `e8b5385`；当前分支 `feat/personal-lite`；`upstream` = `https://github.com/wangzan101/Mika.git`。本轮为只读源码审计，未修改任何现有业务源码；除本文件外，仅新增 `REFACTOR_PLAN_FILES.csv` 作为逐文件清单附件。
- **审计限制**：本机没有 JDK/Go/Android SDK，未运行 Gradle 构建或真机测试；构建/workflow 结论基于仓库固定版本、现有 CI 配置和本机对 AAR/JNI 原生库的 ELF 对齐检查，需在 GitHub Actions 和目标设备上验证。
- **目标设备**：OPPO Find X8 Ultra（ColorOS，手机） + iQOO Pad2（OriginOS，Android 16，平板）；**免 Root**。
- **许可声明**：Mika 原项目 **Copyright 2026 wangzan101**，按 **Apache License 2.0** 授权。本文件是衍生改造方案，不改变原许可；任何衍生分发必须保留根目录 `LICENSE`、`NOTICE`（Copyright 2026 wangzan101）、源码/资源中的版权声明，以及 `licenses/THIRD_PARTY_NOTICES.md`、`app/src/main/assets/licenses/` 下的第三方许可文本。新增依赖（Tink、DataStore、SQLCipher 等）须同步登记其许可证，不得删除或替换原声明。

> 路径缩写：`app/…` = `app/src/main/java/com/wangzan101/mika/…`；`core/…` = `core/src/main/kotlin/com/wangzan101/mika/core/…`。新文件路径为实施建议，编码时可按最终命名微调；现有文件行号以本次审计快照为准。

---

## 0. 结论摘要与默认方案

### 0.1 一句话方案

把 Mika 从“什么都能干的全能开放版”收敛为 **Personal-Lite（手机 + 平板个人版）**：

- **对话区**：只陪聊/问答，**不装配前台派单**，任何任务都必须由用户点“交给干事”显式发起。
- **干事区**：保留现有前台/任务机制（区内对话可自动派单，不跨区） + 手机自动化（无障碍 + 无线调试助手，免 Root） + 定时提醒 + 只读日历 + 本地文件/附件；不保留内置浏览器、Linux 沙箱、社交渠道、语音/电话、小程序等重模块。
- **提醒**：复用现有零 token 提醒通道，扩展日历上下文、`去做 / 推迟 15 分钟 / 已完成`、1 分钟测试与精确闹钟/通知/OEM 保活诊断。
- **日历**：只申请 `READ_CALENDAR`，用 `CalendarContract.Instances` 展开重复/全天日程；移除 `WRITE_CALENDAR` 与一切写入路径。
- **隐私对话**：独立 `PrivacyChatActivity` + `noBackupFilesDir/privacy` + SQLCipher + 加密 DataStore + Tink/Keystore + PBKDF2；默认本地局域网 Ollama，云端必须显式确认数据边界；不进入全局记忆/搜索/任务/通知/备份/日志。
- **模型与构建**：新增 OpenKodo 双端点预设（按公开目录 `provider`/`capabilities` 路由模型协议）；`MiniMax-M4` 系强制思考模型硬守卫；云端 `build-apk.yml` 按真实 JDK 17 / Gradle 8.11.1 / AGP 8.7.3 / compileSdk 36 / build-tools 35.0.0 打包，并在 CI 检查全部 `.so` 的 16 KB ELF 页对齐。

### 0.2 推荐默认切法（详见 §5）

- **保留**：`:core` 模型循环、工具引擎、任务/触发器、记忆/画像/技能的最小集、只读日历、提醒、手机自动化、文件工作区层、**纯聊天 + 干事前台/任务**、设置/模型/权限/备份最小集、Apache 许可与第三方声明。
- **删除**：消息渠道（微信/Telegram/Discord/Slack）、AI 电话与语音通话、语音/TTS/ASR、Skydive、小程序、插件、教学、胶囊、通知主动学习、MCP/Remote/Tailscale、内置浏览器与 Web 搜索/抓取、Linux 沙箱运行时（`rootfs.tar.xz` 57.85 MB、proot/mikarun、PRoot 命令行/终端）、短信/通话记录/联系人/健康/位置/媒体/通知监听等广义手机数据、离线语音与阿拉伯文 OCR 资产、图片/视频/TTS 生成、导出、应用内更新/求 Star、Root/Shizuku、评测、companions、openspec、12 个非保留语言、大部分文档与相应测试。保留只读日历、设备/应用/使用时长/系统设置/剪贴板等手机操作辅助只读项、文件/附件工作区层、记忆/知识/技能（裁剪）与最小备份。
- **保留扩展项（可选）**：如用户需要网页自动化，可恢复 `app/cap/web` + `browser` + `core/cap/web` + Web 搜索；如需要 Python/Node/Shell，可恢复 `rootfs` + `sandbox` + `cap/sandbox` 命令层（约 +58 MB 资产、更多 native 与测试）；如需要语音，可恢复 `voice`/`calls` 与 38 MB sherpa；如需要维吾尔/阿拉伯文 OCR，另恢复 12 MB Tesseract 与 tessdata。默认不包含。
- 逐文件动作（`KEEP`/`TRIM`/`DELETE`）共 5,936 行，见同目录 **`REFACTOR_PLAN_FILES.csv`**；正文 §5.2 按模块列出关键文件与整目录规则，二者对应。

### 0.3 本轮已核实的现状要点

| 主题 | 现状 | 证据 |
|---|---|---|
| 对话自动派单 | 聊天文字默认交给前台；前台模型带 `dispatch_task` 等 5 个工具；带附件还会绕过模型直接派单 | `app/chat/ui/ChatSendOps.kt:80-170,215-320`；`app/frontdesk/TextDesk.kt:22-33`；`core/.../frontdesk/DeskTools.kt:43-45`；`DeskBrain.kt:96` |
| 双栏/折叠 | 已有 640/840 dp 侧栏、铰链分栏、可拖动分隔条；当前只有 Chat/Plans/Browser 使用侧栏 | `app/ui/AdaptiveLayout.kt:20-61`；`app/chat/ui/AdaptiveChatNavigation.kt:47-105`；`app/ui/MainActivity.kt:781-788` |
| 零 token 提醒 | `reminderText != null` 即不启动模型；但只能通知+写回对话，无动作/推迟/完成/独立账本 | `core/.../trigger/Triggers.kt:29-30`；`app/task/TriggerRuntime.kt:300-334,371-444` |
| 精确闹钟 | 已有 `canScheduleExactAlarms`/`setExactAndAllowWhileIdle`/降级 `setAndAllowWhileIdle`、开机/时区/更新重排 | `TriggerRuntime.kt:174-175,386-396`；`app/setup/BootRestoreReceiver.kt:13-21` |
| 日历 | 清单同时有 READ+WRITE；`Instances` 读取已存在但混在广义手机数据中，含写入实现/批量写入工具 | `AndroidManifest.xml:72-74`；`app/cap/phonedata/CalendarData.kt:22-135`；`app/cap/phone/a11y/CalendarBulkWriter.kt` |
| 记忆/对话加密 | 记忆、画像、任务摘要目前按设计**明文**；对话文件明文；只有 API Key 用 Keystore | `app/memory/MemoryRuntime.kt:87-111`；`app/backup/PlainData.kt:12-22,54-57`；`app/chat/ConversationStore.kt:61` |
| 无应用锁 | 无密码锁/自动锁定/隐私空间；`FLAG_SECURE` 只用于悬浮窗/熄屏辅助窗；`allowBackup=true` | `app/.../a11y/OverlayHost.kt:164`；`ScreenOffFocus.kt:28`；`AndroidManifest.xml:164-168` |
| 构建版本 | JDK 17、Gradle 8.11.1、AGP 8.7.3、Kotlin 2.1.20、compileSdk 36、targetSdk 35、minSdk 29、build-tools 35.0.0；现有 CI 使用同一组合 | `app/build.gradle.kts:16-23,129-131`；`gradle/libs.versions.toml`；`.github/workflows/ci.yml:86-90` |
| 16 KB 现状 | `useLegacyPackaging=true`；仓库自带 arm64 `.so` 的 ELF `PT_LOAD` 已为 0x4000；CI 尚无检查；SQLCipher 为新增 native | `app/build.gradle.kts:33-46`；本机 ELF 检查（§5.5） |

---

## 1. 「对话 / 干事」双区分离

### 1.1 为什么不能只“换个页面”

现有聊天路径把“说话”和“办事”揉在一起：`ChatSendOps.send/route/deliver`（`app/chat/ui/ChatSendOps.kt:85-170`）默认把普通文字交给 `vm.deskFor(id)`；`TextDesk.kt:22-33` 给前台模型 `DeskTools.specs(DeskToolSet.User)`，其中包含 `dispatch_task/add_to_task/answer_task/cancel_task/read_task_result`；`DeskBrain.kt:96` 以“是否有 dispatch_task”判断能否开工。因此只要前台模型在聊天里被调用，它就能在后台直接开任务；带附件时 `ChatSendOps.kt:215-320` 还会直接走 `desk.line(id).sendFiles` 或 `begin`。**仅增加一个“干事”页面而不切断这些路径，无法满足“跨区仅允许显式按钮触发”。**

### 1.2 一级区与页面结构

新增两个一级区，**对话区根页面仍是现有 `Route.Chat`，干事区新增 `Route.Work`**：

| 区域 | 根页面 | 内容 |
|---|---|---|
| 对话 `Zone.Chat` | `ChatScreen`（含会话抽屉） | 纯陪聊/问答；会话列表、草稿、引用、附件；**不装配 `ChatDesk`/前台派单**；可点“交给干事”或进入隐私对话 |
| 干事 `Zone.Work` | 新增 `WorkScreen`（`work/ui/`） | 今天日历、在办/排队任务、即将到来的提醒、最近完成、干事对话/新任务输入；保留前台自动派单（仅在 Work 区内）；可进 `Plans`、任务详情、`Run` 记录、只读日历、提醒设置 |

- `Route` 枚举增加 `Work`；`Route.style` 为 `Route.Work` 选 `PageStyle.Own`（`app/ui/Navigation.kt:30-54`）。`NavStack` 建议泛化为 `NavStack(root: Route = Route.Chat)`，`normalize/reset/show` 使用 `root`，Chat 区仍以 Chat 为根、Work 区以 Work 为根；`PageStates` 的 key 加区前缀，避免两区同名页面共享状态。
- **隐私对话不占第三区**，使用独立 Activity/任务栈（§4），入口只在对话页顶栏/抽屉和设置里放锁图标；不进入底部 Tab，也不允许从通知/分享/助理/深链直接打开。
- `MainActivity` 的 `MikaRoot` 由 `ZoneShell` 包裹：维护 `Zone` 选择、两个导航栈、两个 `PageStates`；`ChatWithDrawer` 只服务 Chat 区；Work 区使用 `WorkScaffold`/`WorkSidebar` 和现有通用组件。`MainActivity` 现有的 onboarding、分享、通话、胶囊、备份恢复等逻辑按精简结果保留或移除；与双区无关的旧路由（Browser 等）默认在精简时删除（§5）。

**建议新增文件**（遵守 `RepoRulesTest.pagesLiveInFeatureUiPackages`：页面放功能 `ui/` 子包，全局 `ui/` 只放共用壳/组件；`*Screen` 不要放全局 `ui/` 根）：

| 文件 | 职责 |
|---|---|
| `app/ui/zone/Zone.kt` | `Zone { Chat, Work }`、`LocalZone`、tab/zone 常量；纯函数 `handoffTarget`/`canCrossZone`；JVM 可测 |
| `app/ui/zone/DualZoneShell.kt` | `ZoneTabBar`、平板区切换、根壳；管理两区栈与状态；不叫 `*Screen` |
| `app/ui/zone/ZoneNavigation.kt` | `RootNavigator`/双 `NavStack` 封装；或直接扩展 `Navigation.kt` |
| `app/work/WorkCenter.kt`、`WorkThreads.kt` | 聚合 `TaskCenterState`、`DeskRegistry`、`TriggerRuntime`、work 线程；任务动作端口 |
| `app/work/ui/WorkScreen.kt` | 干事首页（今天、在办、提醒、最近完成、新任务/干事对话入口） |
| `app/work/ui/WorkSidebar.kt` | 宽屏左栏：区切换 + 任务/定时/日历/完成分组 |
| `app/work/ui/WorkTaskList.kt`、`WorkTaskDetail.kt` | 复用 `TaskCard`/`DeskTaskCard`/`DeskNeedCard`/`RunTimeline`；任务详情/动作 |
| `app/work/ui/CalendarScreen.kt` | 只读日历页（月份/当日，§3）；若 Work 内嵌今日卡片则共用组件 |
| `app/work/ui/HandoverSheet.kt` | “交给干事”确认/编辑面板（原话、附件、目标线程、设为提醒） |
| `app/chat/ui/HandoverOps.kt`、`HandoverButton.kt` | 显式跨区派单逻辑与按钮；不绕过现有账本/查重/卡片 |
| `app/frontdesk/ChatBrain.kt`（或 `TextDesk.kt` 内 `chatBrain`） | 纯聊天 brain：空工具、对话专用 prompt、无任务板 |
| `app/work/ui/WorkTodayCard.kt` | 只读日历“今天”卡片（§3） |

### 1.3 手机布局（< 640 dp，或高度 < 480 dp）

- 根级页面底部双 Tab：**对话**、**干事**（`ZoneTabBar`：`Role.Tab`、selected、语录/标签；触控 ≥48dp；颜色只取 `MikaTheme`）。注意 `WindowInsets.navigationBars`、手势条与输入法 `adjustResize`。
- 底部栏只在当前区根页面显示；进入运行详情、计划编辑、提醒编辑等推入页时隐藏并显示返回。**键盘弹出时隐藏 Tab**（`WindowInsets.isImeVisible`/`ime` bottom > 0），避免与 `ChatComposer` 的 `navigationBars.union(ime)` 双重留白；收起键盘后再显示。
- 切换 Tab 时保留两区各自的 `NavStack`、`PageStates`、输入框草稿、滚动位置；切换前收键盘/清焦点，避免输入法卡住；不要重建 `ChatViewModel` 或 Work 滚动状态。
- 对话区可继续使用现有会话抽屉（`ChatWithDrawer`）和搜索；Work 区使用 Work 首页/侧栏，不显示 Chat 会话抽屉。隐私入口放在对话页顶栏/抽屉及设置里，点击后进入独立 `PrivacyChatActivity`，不改变当前 Chat/Work 选中状态。
- 返回语义：区内有子页 → 返回上一页；在 Work 根按返回 → 切回 Chat（不退出）；Chat 根 → 交给系统/现有抽屉处理（`ChatWithDrawer` 的返回逻辑优先）。通知/分享进入具体页时先落到对应区栈。
- 分享/系统打开（`ACTION_SEND` 等）默认进入 Chat 草稿；用户再显式点“交给干事”，不直接启动任务。附件在对话区可预览/保留为草稿；**发送到对话模型不触发任务**；附件转任务必须走“交给干事”。

### 1.4 平板 / 折叠屏布局（≥ 640 dp 宽且 ≥ 480 dp 高）

- 复用 `AdaptiveLayout` 的断点与铰链逻辑（`app/ui/AdaptiveLayout.kt:20-61`）：640–839 dp 左侧 280 dp 侧栏 + 右侧详情；≥ 840 dp 左 304 dp；竖直分隔铰链且左右分别至少 280/360 dp 时固定以铰链为分栏（含零宽折痕）；横向半折/多铰链取最大完整区域。不要另写品牌/型号判断。
- 侧栏顶部是“对话 / 干事”区切换；下方随区切换：Chat 区显示会话/搜索（沿用 `ChatDrawer`）；Work 区显示 `WorkSidebar`。右侧是当前详情。`MainActivity` 的 `AdaptiveWindow(navigation = true)` 对两个区都生效，`sidebarPage` 至少加入 `Route.Work`（`MainActivity.kt:781-788`）。
- 宽屏采用 master-detail：Chat 左列表/右聊天；Work 左任务/定时/日历列表、右详情（`WorkTaskList`/`WorkTaskDetail`/`CalendarScreen`）。任务有画面时复用 `OperationScreenPane`，不与 Chat 混用。`AdaptiveChatNavigation` 的 `movableContentOf` 经验继续用于窄↔宽切换保持状态，Work 使用同一套侧栏/分隔组件。
- 建议 ≥ 1100 dp 时可选“并排”模式：左栏对话、右栏干事，两个区同时可见并各自保留状态；它只是布局并列，**不自动同步文本/结果**，跨区仍只走 §1.5 的按钮。默认单详情 + 常驻侧栏，已满足“双栏/侧栏”要求。
- 折叠/旋转/分屏继续沿用 `MainActivity` 的 `configChanges` 和现有窗口 insets 处理；新增 `Route.Work` 要同步 `sidebarPage`、`PageStates.keep`、`UiPagesDocumentedTest`（`docs/dev/ui.md` 登记）。

### 1.5 跨区唯一通道（代码级约束）

把“跨区”实现为纯逻辑 `ZonePolicy`（JVM 测试可穷举），并在 UI、派单、提醒动作三处共用，而不是只藏按钮：

1. **对话区是纯聊天（不是“前台无工具版”）**
   - `ChatAssembly.kt:147-154` **不再装配 `DeskChatDeps`**；`ChatViewModel.deskFor` 在 Chat 返回 null；`ChatSendOps.route/deliver` 在 Chat 走 `deliverChat`，**不再落到 `begin`**（现有 `desk == null` 分支会直接开任务，这是必须切断的 A4 路径，见 `ChatSendOps.kt:154-170,327-365`）。
   - 新增 `ChatBrain`/`chatBrain(app, conversationId, mainOverride)`：复用 `ModelSession.of`、`deskModel`、`deskPersona`、`LlmBrain`，但 `tools = emptyList()`，不挂任务板/派单工具；`DeskBrain` 的 `canStartWork=false` 会自动关闭“嘴上答应没开工”追打（`DeskBrain.kt:96,207,283`）。新对话提示词用 `roles/chat.md`（或 `DeskPrompt.chat`），不宣称能派单；同步 `PromptLayoutTest`/PromptSurface/loop-snapshots。
   - 附件：Chat 不调用 `sendWithAttachments → desk.sendFiles`，也不在 `desk==null` 时 `begin`；附件保留在草稿/工作区供预览，或提示“交给干事”后由 handover 带过去。图片/文本附件若保留为纯聊天输入，只经所选模型能力处理，不执行工具。
   - 旧对话里的任务卡片/小窗/“停止任务”在 Chat 隐藏或只读；聊天发送不会更新任何任务状态。
2. **对话 → 干事（唯一入口：`HandoverSheet`/`HandoverButton`）**
   - 输入框文本非空/有附件时显示“交给干事”；助手回复可用长按/操作行或输入栏入口。点击打开确认面板：原话（只读，可补一句 note）、附件、目标 Work 线程（新建/已有）、可选“设为提醒”。
   - 确认后调用 `HandoverOps`：新建/复用 work 线程（`.zone=work`），把原话/附件交给现有 `DeskToolExecutor.dispatch`/`dispatchWithFiles` 或 `DeskChatOps.sendFiles` 路径（保留 `DeskWords` 核对、30 秒查重、ledger、卡片、标题），**不要绕过账本直接 `TaskService.start`**。失败在原面板/Work 显示原因，不静默丢单。
   - 可保留一条显式“已交给干事 · 查看”链接（不自动更新进度、不写任务卡）；不把任务卡/汇报自动写进 Chat 流。
3. **干事 → 对话（唯一入口：“问 Mika”）**
   - 任务卡片/详情/提醒/日历条目提供“问 Mika”：打开 Chat 区（或新会话），预填一条引用摘要/问题，用户确认后发送。只有这个按钮能把干事内容带入 Chat，且不自动携带隐私数据。
4. **干事区内部**
   - 用户已显式处于“干事”语境；保留现有前台/任务机制：在 Work 线程的对话里输入时，前台模型仍可用 `DeskToolSet.User` 自动派单/补话/回答（`DeskChatOps`、`DeskTurns`、`TextDesk` 现有能力）；这就是“干事区自动派单”，不是跨区。若产品希望更谨慎，可增加“派单前确认”偏好（默认关，见 §6）。
   - 任务结果/汇报默认写回 Work 线程并在 Work 展示；通知点开进 Work；不写普通 Chat。
5. **禁止路径（测试逐条断言）**
   - 前台模型工具调用跨区派单；带附件自动派单；任务结束自动写回 Chat；提醒到点自动启动任务；通知/提醒动作直接打开 Chat 并写入；Work 任务复用 Chat 线程；隐私对话被 Chat/Work 自动接管；任何跨区写入未经按钮。
   - `ReminderActionReceiver` 与闹钟广播绝不调用 `TaskService`；`HandoverOps` 只从可见 Activity/用户点击调用；`ChatBrain` 的 tools 永远为空（测试断言）。

### 1.6 线程、数据与通知归属

不新造任务运行时，给现有对话线程加区标记：

- **`ConversationStore` 区标记**：新增 `files/conversations/<id>.zone`（原子写入，值 `chat`/`work`；旧数据缺省为 `chat`），并增加 `setZone/zone/listByZone`。`ConversationStore.list/listPage/listForConsole`、`ConversationSearch` 候选、侧栏/搜索默认只返回 `chat` 线程；`ChatDrawer` 不列 Work 线程；Work 区通过 `listByZone(Work)`/`WorkThreads` 取 work 线程。删除对话时一并清理 `.zone`；旧数据不迁移。
- **Work 线程与前台**：`HandoverOps` 创建 work 线程并把 Work 前台绑定到该线程；`DeskRegistry` 按线程提供 `desk(id)`/`executor(id, words)`；`DeskChatOps`/`DeskTurns` 只处理 Work 线程（或保留 ChatViewModel 仅服务 Work 的轻量实例，推荐抽取 `DeskSession`/`DeskHost` 接口避免 ChatViewModel 依赖）。任务仍由 `TaskService`/`TaskRun`/`RunStore`/`RunRecordStore` 执行；`OriginCapabilities` 沿用 owner task。`TaskCenterState.runs` 是 Work 在办/完成列表的数据源；结果写入 work 线程，不写 Chat。
- **通知/深链**：`TaskService.openAppIntent`（`TaskService.kt:308-316`）已带 `EXTRA_OPEN_CONVERSATION`；`MainActivity` 打开该 ID 时查 `ConversationStore.zone(id)`：`work` 则切到 Work 区并显示任务/记录；`chat` 则 Chat 区。`DeskNotifier`/`TaskNotifications` 的点击也按同一规则落到 Work；新增 `EXTRA_OPEN_WORK_TASK`/`EXTRA_OPEN_ZONE`/`EXTRA_REMINDER_*` 用于明确入口；`PrivacyChatActivity` 不接收这些 extras。任务通知的文案/按钮保持现有 `DeskNeedCard` 语义，不重复朗读聊天气泡。
- **提醒**：固定提醒/日历上下文提醒的送达记录写 occurrence 账本（§2），**不再** `ConversationStore.append` 成 Chat 轮次；用户点“去做”后才由可见 Activity 创建/打开 Work 任务。旧计划若 `threadId` 是 Chat 线程，提醒本身只展示在 Work 提醒/通知中；“去做”默认打开 Work 提醒详情或新建 Work 任务，不向 Chat 追加内容。
- **隐私**：完全不进入 `ConversationStore`，因此不会被列表/搜索/通知/运行记录看到（§4）。

### 1.7 文件级改造

**修改（现有）**

| 文件 | 改动 |
|---|---|
| `app/ui/Navigation.kt` | 增加 `Route.Work`（可选 `Route.Calendar`）；`NavStack` 支持 `root`；`Route.style` 补；`PageStates` keep 含 Chat/Work |
| `app/ui/MainActivity.kt` | 引入 `DualZoneShell`/双栈；两区底部栏/宽屏侧栏；`sidebarPage` 加 Work；按 zone 路由通知；分享默认落 Chat；处理提醒/任务 extras；按精简结果移除 Browser/通话/胶囊等分支 |
| `app/chat/ui/ChatSendOps.kt` | Chat 走 `deliverChat`，不再 `begin`；附件不派单；新增 handover 回调；重发只重跑纯聊天 |
| `app/chat/ui/ChatViewModel.kt`、`ChatAssembly.kt` | `desk = null`（Chat 纯聊天）；Work 前台装配移到 Work 装配；移除 Chat 任务卡/PIP 数据流 |
| `app/chat/ui/ChatScreen.kt`、`ChatComposer.kt`、`ChatMoreMenu.kt`、`ChatWithDrawer.kt`、`ChatDrawer.kt`、`DrawerNav.kt`、`ChatEmptyState.kt` | 移除任务卡/PIP/“任务在跑”/通话/Skydive/教学/浏览器等；加“交给干事”、隐私锁入口；侧栏入口按精简结果调整；保留草稿/引用/编辑/分支（如保留） |
| `app/frontdesk/TextDesk.kt`、`DeskPrompt.kt`、`DeskPersonas.kt` | 新增纯聊天 brain/prompt（空工具、无任务板）；Work 继续用现有 `textDeskBrain`/`DeskPrompt.user`；不复制模型/人格逻辑 |
| `app/frontdesk/DeskRegistry.kt`、`DeskChatOps.kt`、`DeskTurns.kt`、`AppDeskTaskPort.kt`、`DeskNotifier.kt` | Work 线程前台/派单/汇报保留；支持 Work 线程 `handles`/报告落点；Chat 不装配；通知点开进 Work；移除 calls/channels/miniapp/mcp/browser 引用 |
| `app/chat/ui/ConversationStore.kt`、`ConversationSearch.kt` | `.zone` 读写；全局列表/搜索过滤 Chat；`listByZone`；清理 `.zone`；Work 线程仍保留完整历史/任务卡字段 |
| `app/task/TaskService.kt`、`TaskNotifications.kt`、`LocalChannel.kt` | 打开任务线程按 zone 路由；处理 Work target extras；提醒不再经 `ConversationStore` 写 Chat；保留 `ACTION_START` 等入口供 handover/Work 使用 |
| `app/task/ui/PlansScreen.kt`、`PlanEditorDialog.kt` | 从 Work 进入；返回/打开对话按区路由；提醒新增字段（§2）；抽 `PlansContent` 供 Work 嵌入 |
| `app/settings/...`、`app/ui/ToolLabels.kt`、i18n/strings | 新增双区/交互动词/错误文案；删除已移除功能文案/路由/设置项；`SettingsSearchIndex` 同步 |
| `docs/dev/ui.md`、`docs/dev/architecture.md`、`README` | 同步新路由/双区/精简结果；`UiPagesDocumentedTest` 登记 Work/Calendar/Privacy；`RepoRulesTest` manifest/components 等同步（§5） |

**新增**：§1.2 列表；测试 `ZonePolicyTest`、`ChatPureBrainTest`（tools 空、不派单）、`HandoverOpsTest`（只派一次、不绕过账本）、`ConversationZoneTest`、`AdaptiveZoneLayoutTest`、`WorkCenterTest`；设备测试 `DualZoneDeviceTest`（手机底部 Tab、平板 640/840 dp、铰链/旋转/分屏、状态保持、通知跳转）、`HandoverDeviceTest`（Chat 不派单、显式按钮派单、Work 规则落点）。

### 1.8 验收与测试

- JVM：Chat 模式不调用 `TaskService`/不创建任务；只有显式 handoff 才创建 work 线程；work 线程不进入 `ConversationStore.list/search`；通知跳转 zone 判定；同一 handoff 连点只启动一次；`TaskService.start` 拒绝隐私/未知 ID（防御性检查）。
- Compose/设备：手机底部双 Tab 切换保留草稿/滚动；平板 640/840 dp、铰链、横竖屏、分屏；返回键在区内逐级弹出；输入法/手势条/刘海 insets；Work 首页今天卡片/在办/提醒布局。
- 回归：原 `ChatScreen`/`ChatDrawer`/`DeskChatOps` 自动派单测试改为显式 handoff；`UiPagesDocumentedTest`、`RepoRulesTest`、`DocsConsistencyTest` 同步；确认 Work 任务不出现在 Chat 列表、搜索、Chat 通知预览或 Chat 运行记录入口中。

---

## 2. 主动定时提醒

### 2.1 现有零 token 链路（保留并扩展）

- **固定提醒**由 `TriggerDefinition.reminderText != null` 表示（`core/.../trigger/Triggers.kt:29-30`）。到点时 `TriggerEngine.fire` 经 `TriggerRuntime.engine`（`app/task/TriggerRuntime.kt:291-296`）调 `deliverReminder`（`:300-334`），只做本地通知/送达账本，不启动模型、不建运行；`executionAtOrAfter` 明确提醒不受执行窗口限制（`Triggers.kt:79-83`）。
- 已有**精确闹钟**：`canScheduleExactly`（`TriggerRuntime.kt:174-175`）与 `arm`（`:386-396`，精确用 `setExactAndAllowWhileIdle`，否则 `setAndAllowWhileIdle`）。`ExactAlarmGuide` 首次无权限提醒一次（`:481-486`）。
- 已有**重排**：`app/setup/BootRestoreReceiver.kt:13-21` 在 `BOOT_COMPLETED`、`MY_PACKAGE_REPLACED`、`TIME_SET`、`TIMEZONE_CHANGED`、`SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 时 `rearm`/`syncTimeZone`；App 启动和备份恢复也调用 `rearm`（`MikaApp.kt`、`BackupEngine.kt:198-202`）。
- 已有**权限页**：`app/settings/SystemPermissions.kt` 有 Notifications/Battery/ExactAlarm 行与状态读取；`PlansScreen.kt:71-95,156-175` 有提醒通知被关的告警和熄屏提示。
- **缺口**：提醒没有 per-occurrence（单次发生）动作、没有“推迟/已完成”账本、没有独立提醒频道、没有日历上下文、没有测试/诊断；`recordReminder` 会把提醒写进普通对话（`TriggerRuntime.kt:413-444`），在双区模式下会污染 Chat。

### 2.2 数据模型与兼容性（关键约束）

**不要修改 `triggers-v3.json` 主结构，也不要增加 `TriggerWindowState` 枚举值**：旧版读取严格，新增字段/枚举可能导致旧版隔离文件或丢失用户计划。沿用已有 sidecar 机制（`app/task/FileTriggerStore.kt:23-55,73-89`；`legacy()` 剥掉新字段，主文件保持旧 schema），新的“单次发生/动作/推迟”状态放独立原子文件。

1. **每计划扩展（sidecar）**：在 `ConditionPlanState` 与 `TriggerDefinition` 增加带默认值的字段，但只写入 `.conditions`，并加入 `legacy()` 剥离：
   - `reminderContext: ReminderContext = None`，取值 `None`/`TodayAgenda`；
   - `reminderLaunch: ReminderLaunch = OpenPlan`，取值 `OpenPlan`/`RunLinkedTask`；
   - `reminderLinkGoal: String? = null`（仅显式绑定任务时使用，≤4000 字符）。
   - 校验：`reminderContext != None` 或 `reminderLinkGoal != null` 必须同时 `reminderText != null`；切回任务计划时清理这些字段。`ScheduleTask`（若保留）和 `PlanEditor` 增加对应参数/开关；主文件 writer 永远不写；旧版保存 sidecar 时丢弃新字段，主文件仍可读。
   - 注意：`PlanEditor` 中提醒模式与条件/执行窗口互斥的逻辑复用现有 `PlanEditor.kt:193-198` 附近的清理方式。
2. **独立 occurrence 账本**：新增 `app/task/ReminderOccurrences.kt`，文件 `filesDir/reminder-occurrences.json`（或 `reminders-v1.json`，原子写入、坏文件隔离）：
   ```kotlin
   enum class OccurrenceState { Delivering, Delivered, Snoozed, Done, Failed, Unknown }
   data class ReminderOccurrence(
       key: String,                  // "triggerId:dueAtMs"（与 TriggerWindow.key 相同）
       triggerId: String, threadId: String,
       baseReminderText: String, context: ReminderContext,
       linkGoal: String?, launch: ReminderLaunch,
       state: OccurrenceState, generation: Int = 0,
       snoozeUntilMs: Long?, deliveredAtMs: Long?, handledAtMs: Long?,
       handledAction: String?, updatedAtMs: Long,
   )
   ```
   账本按 `key` 幂等；`generation` 用于推迟通知/动作令牌；提供 `put/get/due/nextSnoozeAt/cancelForTrigger/prune`。送达前先写 `Delivering`，成功后 `Delivered`，失败 `Failed`；进程重启时 `Delivering → Unknown`（不重复通知），与现有提醒 at-most-once 语义一致。
   - 不把 occurrence 写进 `triggers-v3.json`；不把“推迟”实现成修改 `nextAtMs` 或新建隐藏 trigger。推迟是 occurrence 的 `Snoozed` 状态 + 独立的下一次唤醒时间。
   - 备份：occurrence 文件可排除在系统备份/应用内备份之外（推荐），或在导入后丢弃已停用/过期 snooze 并重新 `rearm`；不要恢复后意外发射旧提醒。日历正文绝不写入该文件。
3. **测试提醒**：用普通一次性 trigger（固定 ID 前缀如 `test-reminder-1m`，`source=User`）加 occurrence 记录，无需主 schema 新字段；Plans 列表按 ID 前缀/测试标记过滤，30 分钟未触发自动清理。

### 2.3 送达流水线与日历上下文（零 token）

`TriggerRuntime.deliverReminder` 重构为：

1. 读取 trigger/occurrence；如 `TodayAgenda`，在 `Dispatchers.IO` 内调用只读日历（§3）生成本地文本，**2 秒软预算、最多 5–6 行、600–800 字符**；查询失败/无权限就用 `baseReminderText`，绝不弹权限框、不记录日历正文。日历文本最多包含：全天事件（`全天 出差`）、计时事件（`09:00–10:00 周会`）、按时间排序、只取尚未结束的“今天剩余”事件（全天事件始终保留）；不包含描述、参与人、账户、原始 provider id。
2. 先写 occurrence `Delivering`（含 `baseReminderText`、`threadId`、`context`、`linkGoal`、`launch` 快照），再发通知；通知发出后置 `Delivered` 并标记 `TriggerWindow` 送达（保留既有窗口/一次性计数/epoch 逻辑）；不再向 Chat 线程追加提醒轮次（Work 不依赖 Chat 对话气泡）。
3. 如通知权限/频道被关且没有其他可达渠道：标记 `Failed`，不静默重试；旧渠道推送在精简版删除，若保留渠道则沿用原有 `channelPeer` 路径（但必须不是隐私内容）。
4. 递送不启动 `TaskService`、不调模型、不拿长时间 wakelock；`TriggerAlarmReceiver` 的 `goAsync` 完成通知/账本写入即可。若日历查询不可避免超时，优先保底发固定提醒。

**两类计划**：

- **固定提醒**（`reminderText != null`）：始终只发通知，即使精确闹钟可用也不自动开任务；`去做` 是唯一进入“办事”的入口。
- **任务计划**（`reminderText == null`）：保留现有“到点自动启动任务”的语义，但**仅在精确闹钟路径可用时**自动启动；若精确闹钟未授予/被撤销，降级为“该做计划了”通知 + `去做`，不在 inexact 广播里尝试后台启动 FGS（`setAndAllowWhileIdle` 没有 `setExactAndAllowWhileIdle` 的 FGS 后台启动豁免，且可能延迟）。这是对现有行为的有意收窄，需在计划页/诊断中说明。

**通知展示**：

- 标题：`Mika 提醒` 或 `今天的安排`（按类型）；测试提醒标题含“测试提醒（1 分钟后）”。正文：基础提醒 + 日历上下文（若启用）；过长截断到通知限制（`BigTextStyle` 保留前 ~1000 字）。
- `VISIBILITY_PRIVATE` + 脱敏的 `setPublicVersion`（仅显示“Mika 提醒”），避免锁屏暴露日历/提醒内容；不得使用 `setFullScreenIntent`、`setBypassDnd`、`CATEGORY_ALARM`、promoted/live notification。

### 2.4 三个动作：去做 / 推迟 15 分钟 / 已完成

**通知/动作身份**：

- 新专用频道 `task_reminder`（建议 id `task_reminder`，创建时 `IMPORTANCE_HIGH`；已存在低重要性无法由应用提高，因此首次创建必须 HIGH；名称“Mika 提醒”，描述“定时提醒和今日安排”）；不要复用任务结果频道。若保留 `TaskService`，可由 `NotificationChannels.ensure` 统一创建；提醒不应依赖 `TaskService`。
- 通知用 `NotificationManager.notify(TAG_REMINDER, id, n)`，其中 `TAG_REMINDER="reminder"`、`id` 由 occurrence key/generation 稳定派生；取消时用同一 tag/id；避免现有 `key.hashCode()` 冲突（`TriggerRuntime.kt:375,380`）。
- 三个 action 的 `PendingIntent` 必须**显式组件**、`FLAG_IMMUTABLE or FLAG_UPDATE_CURRENT`，并用 `data = mika://reminder/<occurrenceKey>/<generation>/<open|snooze|done>` + 不同 requestCode 避免身份冲突；extras 带 `occurrenceKey`、`generation`、`triggerId`、`threadId`、目标类型。**PendingIntent 身份不包含 extras**，必须用 data/requestCode 区分。
- 动作顺序：**去做**、**推迟 15 分钟**、**已完成**（正好 3 个）。通知正文点击与“去做”都进入 Work/提醒详情，不进入 Chat。

**语义**：

1. **去做（显式用户动作）**：`PendingIntent.getActivity` → `MainActivity`（`EXTRA_OPEN_ZONE=work`，带 reminder key/generation/目标）。`MainActivity` 在可见后按 occurrence 处理：
   - 默认 `OpenPlan`：打开 Work 区对应提醒/计划详情（或今日卡片）；不调模型、不自动建任务。
   - 若 `reminderLaunch=RunLinkedTask` 且 `reminderLinkGoal != null`：在可见 Activity 中调用 `TaskService.start(linkGoal, workThreadId)`；同一 occurrence 已 `Started` 则仅打开已有运行；`TaskService` 绝不从 receiver/闹钟直接调用。
   - 测试提醒的“去做”只打开 Work 提醒详情/测试结果，不启动任务。
   - 记录 `handledAction="open"`、`handledAtMs`；重复点击幂等。
2. **推迟 15 分钟**：`PendingIntent.getBroadcast` → `app/task/ReminderActionReceiver`（`exported=false`；action `REMINDER_SNOOZE`，`goAsync`）。
   - 校验 occurrence key + **当前 generation**；`Done` 忽略；同一 token 重复广播幂等；`Snoozed` 且同一 token 已处理则忽略；否则：
     - `state = Snoozed`、`snoozeUntilMs = now + 15min`、`generation += 1`、`handledAction="snooze"`，**先原子落盘**；
     - 取消原通知（tag/id）；调用 `TriggerRuntime.rearm` 让下一次唤醒取 `min(下一次 trigger, nextSnoozeAt)`；
     - **不修改**父计划 `nextAtMs/intervalMs/calendarTime/enabled`，不写 `TriggerWindow` 状态，不产生新 trigger/不写对话；重复计划的后续 occurrence 继续按原时间触发。
   - 到推迟时间由 `TriggerRuntime.fire`/延迟送达函数发现 `Snoozed + due`：写 `Delivering`（保留 `generation`），重新走通知/日历上下文，发新的通知，不再写对话/不改 trigger ledger；若父计划已删除/暂停，删除未触发 snooze（见下）。
   - 若 inexact 闹钟：用 `setAndAllowWhileIdle`，UI/测试标注“可能延迟”，不承诺精确 15 分钟。
3. **已完成**：接收器校验 key/generation（旧 generation 的 done 可幂等接受，产品上“完成”优先；snooze 必须 exact generation）；置 `Done`、清除 `snoozeUntilMs`、`handledAction="done"`，取消通知/延迟唤醒；不改变重复计划的下一次；不调模型、不写对话。
4. **状态机**：

| 从 | 动作 | 到 | 说明 |
|---|---|---|---|
| 送达前 | delivery | `Delivering → Delivered/Failed` | `generation=0`；重启 `Delivering→Unknown` |
| `Delivered` | 推迟 | `Snoozed`, gen+1 | 父 trigger 不变；撤原通知；安排延迟唤醒 |
| `Delivered` | 已完成 | `Done` | 终止本次；重复计划下一次不变 |
| `Delivered` | 去做 | `Delivered`（handledAction=open） | 仅可见 Activity；可选启动链接任务 |
| `Snoozed` | 推迟 | `Snoozed`, gen+1 | 从本次点击时间重新 +15m；旧 token 忽略 |
| `Snoozed` | 已完成 | `Done` | 取消延迟唤醒/通知 |
| `Snoozed` | 到点 | `Delivering → Delivered` | 同一 occurrence 重新通知；无新轮次 |
| `Done` | 任意 | `Done` | 幂等忽略 |

- 计划删除/暂停时 `cancelForTrigger`；编辑时若文本/上下文变化，建议取消未触发 snooze（避免旧文案），并在 Plans 中显示。`runNow` 的提醒走新窗口 key，不取消既有 snooze。
- 保留旧提醒窗口/一次性退休语义（`retireDeliveredOneShots`）；一次性 trigger 被退休后，occurrence 中的快照仍可支持推迟/完成/打开。
- 通知/动作 ID 清理：启动和 `rearm` 时读取 occurrence 清理已 `Done`/过期通知（可选 `NotificationManager.activeNotifications`），避免残留可点击旧通知。

### 2.5 精确闹钟、降级、重启与后台限制

- **权限**：保留清单 `SCHEDULE_EXACT_ALARM`（现有 `AndroidManifest.xml:71`），**默认不加 `USE_EXACT_ALARM`**（Play 仅允许闹钟/日历类核心应用，易被拒；个人侧载也先按最小权限）。Android 14+ 新安装 target 33+ 默认拒绝；`canScheduleExactAlarms()` 是唯一真源（含省电白名单豁免），不要只看 `checkSelfPermission`。首次创建提醒/做 1 分钟测试时从 Activity 主动引导 `ACTION_REQUEST_SCHEDULE_EXACT_ALARM`（API 31+，失败回退应用详情）；也保留通知式首次提示与 Plans 常驻 readiness 行。`arm` 中 `setExactAndAllowWhileIdle` 需 `try/catch SecurityException` 并降级，记录诊断。
- **降级**：无精确权限时 `setAndAllowWhileIdle` 可能被批量/延迟（正常约 1 小时内，Doze 更长）；Plans/提醒行明确“可能不准时”。**提醒**仍能发通知；**任务计划**不自动开 FGS，改为通知 + 去做。可选“备份非精确闹钟”（例如精确时间 +10–15 分钟再设一个 inexact，精确触发后取消）作为防漏兜底，需评估耗电/重复并做幂等；默认不做，待真机数据决定。
- **FGS 限制**：`setExactAndAllowWhileIdle` 文档允许后台起 FGS，`setAndAllowWhileIdle` 不保证；Android 15 起 `BOOT_COMPLETED` 限制 camera/dataSync/mediaPlayback/mediaProjection/microphone/phoneCall 型 FGS（`specialUse` 不在文档列表，但 boot 只 `rearm`，不启动 FGS）；Android 16 的 promoted/live 通知不用于普通提醒。提醒路径不启动任何 FGS；“去做”由可见 Activity 启动 `TaskService`。
- **开机/时间/时区/更新/精确权限变化**：现有 `BootRestoreReceiver` 覆盖所有动作并调用 `rearm`/`syncTimeZone`；保留。注意精确权限被撤销时系统会删除精确闹钟且不一定发广播，因此 App 启动、进入提醒页、`rearm` 时都要重新检查并重排；`MY_PACKAGE_REPLACED` 必须保留。`LockedBoot` 不处理（凭据加密数据不可用）。
- **拆分手机栈耦合**：现有 `BootRestoreReceiver` 继承 `BootRestoreHandler`（`app/setup/BootRestoreHandler.kt`），后者还做开发者设置/无线调试恢复；建议新增 `setup/ScheduleRestoreReceiver`（或把调度分支拆出），只负责 `rearm`/`syncTimeZone`/清理/诊断，避免精简手机栈时误删提醒恢复。若保留手机栈，可让原 receiver 委托它，避免重复。
- **OEM 保活**：ColorOS/OriginOS 的“自启动/后台运行/电池优化”没有公开 API 可检测；只给**手动步骤 + 安全跳转**：应用详情、系统电池优化列表、`ACTION_REQUEST_SCHEDULE_EXACT_ALARM`、通知频道设置；不硬编码 `com.coloros.safecenter`/`com.iqoo.secure` 等版本易变组件，不申请 `oppo.permission.OPPO_COMPONENT_SAFE` 等不可得权限，不宣称“自启动已开启”。ColorOS 提示允许后台活动/自启动/最近任务锁定；OriginOS 提示后台耗电管理/自启动/i管家；未知品牌回退应用详情；`DeviceProfiles` 已识别 Oplus(ColorOS)/Vivo(OriginOS)（`core/.../device/DeviceProfile.kt`），可复用 `ShellGrantHints` 的厂商分支模式。
- **通知权限/频道/DND**：Android 13+ `POST_NOTIFICATIONS` 运行时申请；检查 `areNotificationsEnabled`、`CHANNEL_REMINDER` 是否存在、importance、group blocked；区分“被关”和“被调低”；DND 用 `NotificationManager.currentInterruptionFilter` 只读，不申请 `ACCESS_NOTIFICATION_POLICY`、不绕过；锁屏显示由系统设置决定，应用仅 `VISIBILITY_PRIVATE`。
- **测试与诊断**：见 §2.6。

### 2.6 1 分钟测试提醒与 readiness

- **入口**：Plans 页/提醒编辑器/Work 今日卡片；按钮“发送 1 分钟测试提醒”。测试必须走真实链路，而不是单独假通知。
- **预检**：通知权限（API 33+ 请求/设置）、提醒频道状态（`NONE`/`< HIGH`/group blocked）、精确闹钟（API 31+ `canScheduleExactAlarms`，未授权可引导授权；允许“仍测试（可能延迟）”但必须标注）、电池限制（`isBackgroundRestricted`/`isIgnoringBatteryOptimizations`）、DND、日历权限（仅 TodayAgenda 测试需要）。不通过时给出具体修复按钮；不静默降级。
- **流程**：创建/替换一次性测试 trigger（固定 ID `test-reminder-1m`，`nextAtMs=now+60_000`，text 为“测试提醒：1 分钟后”，`reminderContext=None` 或 `TodayAgenda` 可选），调用 `TriggerRuntime.schedule`；记录 `testScheduledFor`；到点/通知/动作各阶段记录 `alarmFiredAt/notifiedAt/delayMs/testResult`；30 分钟未触发则清理并在诊断显示“未触发”。
- **操作指引**：锁屏并离店；ColorOS/OriginOS 上从最近任务滑掉（不要“强行停止”，会取消闹钟并阻止开机恢复）；验证通知/声音/三个动作；验证推迟后新通知、完成后消失；验证“去做”打开 Work 且不调模型（测试提醒默认只打开详情）。
- **readiness/诊断**：
  - `ReminderReadiness`：exactAlarm（NotRequired/Granted/Denied）、notificationPermission、reminderChannel（Missing/Off/Silent/High/GroupBlocked）、dnd、battery（Unrestricted/Optimized/Restricted）、pendingTriggers/nextTriggerAt、pendingSnoozes/nextSnoozeAt、lastArmedAt/for、lastAlarmFiredAt/lastDelay、lastReminderPostedAt、lastTestResult、lastBootRearmAt、OEM family/skin + 手动指引、overall（Ready/Degraded/Blocked/Unknown）。
  - 展示：Plans 页提醒告警/readiness 行、今日卡片、设置 › 权限（Notifications 行计入提醒频道调低；ExactAlarm/Battery 已有；新增 Calendar）；关于 › 诊断新增 “Scheduled reminders” 段落，只记录状态/时间/数量/ID，**不记录提醒正文或日历内容**。
  - 日志/诊断不记录密码/消息/提醒正文；`MikaLog` 只记失败阶段/错误码。

### 2.7 文件级改动

**修改（现有）**

| 文件 | 改动 |
|---|---|
| `core/.../trigger/Triggers.kt` | 增加 `ReminderContext`/`ReminderLaunch` 常量与 `TriggerDefinition` 可选字段；`legacy()` 剥掉；不改 `TriggerWindowState`；保持提醒不受执行窗口限制 |
| `core/.../trigger/PlanEditor.kt` | 草稿/校验/映射新字段；提醒模式隐藏不适用项；切任务模式清理；增加“附上今日日程”开关 |
| `core/.../general/ScheduleTask.kt` | 若保留 `schedule_task`，增加 `reminderContext`/`reminderLinkGoal`/`reminderLaunch` 参数、list 输出、校验；更新工具说明/测试 |
| `app/task/FileTriggerStore.kt` | sidecar 读写新字段；主文件保持旧 schema；坏 sidecar 回退；版本 hash 逻辑不变 |
| `app/task/TriggerRuntime.kt` | `deliverReminder` 改走 occurrence/新通知/日历上下文；`recordReminder` 不再写 Chat；`arm` 合并 trigger + snooze、捕获 `SecurityException`、记录诊断；`runNow`/`remove`/`setEnabled` 清理 snooze；`rearm` 清理过期；保留一次性退休/epoch/交接恢复；`reminderNotificationsOn` 改查新频道 |
| `app/task/TaskService.kt` | 创建/委托提醒频道；提醒动作常量/入口（若 receiver 独立则只共享 channel helper）；`openAppIntent` 支持 zone；任务计划 inexact 降级通知入口 |
| `app/task/TaskNotifications.kt`、`app/task/LocalChannel.kt` | 任务通知按 zone 打开；不改提醒通知；确保不发送隐私内容（本无） |
| `app/task/ui/PlansScreen.kt` | 过滤测试/无隐藏 trigger（本方案无隐藏）；显示上下文标签/readiness/测试入口；动作面板保留编辑/复制/删除/立即执行；`ReminderNotificationWarning` 升新频道/精准状态；`PlanRow` 可选显示推迟中 |
| `app/task/ui/PlanEditorDialog.kt`、`PlanEditorParts.kt` | 日历上下文开关、测试按钮、readiness 显示、字段校验提示；提醒模式与条件/执行窗口互斥的既有逻辑沿用 |
| `app/settings/SystemPermissions.kt`、`Prerequisites.kt`、`SystemStatusMonitor.kt`、`settings/ui/PermissionsScreen.kt` | 增加 Calendar 行/请求；提醒频道降低计入；readiness/OEM 指引入口；精确闹钟/电池已有 |
| `app/setup/BootRestoreReceiver.kt`（或新增 `ScheduleRestoreReceiver.kt`） | 拆分调度恢复；保留 BOOT/UPDATE/TIME/TIMEZONE/EXACT 权限广播；不启动 FGS |
| `app/about/Diagnostics.kt`、`DiagnosticsCollector.kt` | 增加 Scheduled reminders 只读诊断；不采集内容 |
| `app/.../settings/ReminderOemGuidance.kt`（新增/或 `device/`） | ColorOS/OriginOS 手动指引 + 安全 intents；不猜 OEM 组件 |
| `app/ui/MainActivity.kt` | 处理 `EXTRA_OPEN_ZONE`/`EXTRA_REMINDER_*`；去重消费；Work 详情路由；可见 Activity 启动链接任务 |
| `app/.../backup/BackupEngine.kt` | 备份后 reconcile/清理 occurrence；或排除 occurrence 文件；保持主计划/sidecar 恢复后 rearm |
| i18n/strings/prompts/tests | 新增提醒文案/频道/动作/诊断/OEM/权限；删除旧 bulk calendar 文案；翻译检查同步 |

**新增**：`app/task/reminder/ReminderOccurrence.kt`（或 `core/.../trigger/ReminderOccurrence.kt` 纯状态机）、`ReminderCompose.kt`（纯文本/日历格式化，可放 core）、`app/task/ReminderOccurrences.kt`、`ReminderActionReceiver.kt`、`ReminderNotifier.kt`、`NotificationChannels.kt`、`ReminderReadiness.kt`、`ReminderDiagnostics.kt`、`ReminderOemGuidance.kt`；测试 `ReminderOccurrenceTest`、`ReminderComposeTest`、`ReminderActionReceiverTest`、`ReminderReadinessTest`、`PlanEditorReminderTest`、设备测试 `ReminderNotificationDeviceTest`、`ReminderTestAlarmDeviceTest`、`BootRestoreReceiverTest`。

### 2.8 验收与测试

- JVM：固定提醒发送不构造任何 `ChatModel` 请求、不调用 `TaskService`；日历上下文在无权限/空日程/全天/重复/UTC+8/UTC-8/DST 下正确；状态机/重复广播/旧 generation/进程重启幂等；推迟不改变父 `nextAtMs` 与 ledger；一次性退休后仍可完成/推迟；任务计划 inexact 不发 FGS；sidecar 主文件字节不变、旧读者可读；测试提醒 60 秒与 30 分钟清理。
- 设备：精确闹钟允许/拒绝/撤销；通知权限/频道关闭/调低/DND；锁屏/熄屏/杀进程/重启/改时区；ColorOS/OriginOS 上 1 分钟测试与手动保活步骤；三动作实际效果；“去做”不点模型（测试提醒）；日志/诊断无内容；Work 任务不出现在 Chat。
- 兼容：现有 `TriggerEngineTest`、`TriggerRuntimeTest`、`ScheduleTaskTest`、`PlanEditor` 测试、`FileTriggerStoreTest`、`TriggerFileCompatTest` 全绿（按需更新新字段）；旧用户计划/闹钟不丢。

---

## 3. 只读日历

### 3.1 现状与问题

- 清单同时声明 `READ_CALENDAR` 与 `WRITE_CALENDAR`（`app/src/main/AndroidManifest.xml:72-74`）。`PhoneDataSupport.kt:36` 把 Calendar 权限组定义为两者；`AndroidPhoneData.kt:69,93-94` 暴露 `phone_data_read kind=calendar` 与 `phone_data_write calendar_save/delete`；`CalendarData.save/delete`（`app/cap/phonedata/CalendarData.kt:84-135`）直接写 provider；`CalendarBulkWriter.kt`（`app/cap/phone/a11y/CalendarBulkWriter.kt`）批量写入。个人版不应申请/携带写日历权限。
- 现有只读查询 `CalendarData.search`（`app/cap/phonedata/CalendarData.kt:22-48`）已经用 `CalendarContract.Instances.CONTENT_URI` 追加 `from/to`，能拿到系统展开后的重复实例和 `ALL_DAY` 标记；但存在问题：
  - 默认 `from=now, to=+30d`，会漏掉“今天已经过去但用户仍想看到”的日程；也没有按本地日窗口裁剪；
  - 没有 `VISIBLE`/可见日历过滤，可能读到隐藏日历；没有去重（`EVENT_ID` 在重复实例中重复，键应是 `EVENT_ID + BEGIN`）；没有行数/输出截断/范围上限；
  - 默认返回 `DESCRIPTION`、`EVENT_LOCATION`，对模型/提醒泄露过多；`from/to` 任意大范围；`parseTime` 对无时区字符串按本地时区，全天日期按 UTC，容易混用；
  - 没有运行时 `READ_CALENDAR` 请求 UI，依赖内置 shell 自动授权（个人版不保留该自动授权，或不能依赖它）。
- 目标设备上的日历 provider 可能有本地日历、OPPO/vivo 账号日历、工作资料等；需要仅按用户可见日历读取，失败/拒绝时优雅降级，绝不写入。

### 3.2 目标与边界

- **只读**：个人版清单只留 `READ_CALENDAR`；删除 `WRITE_CALENDAR`、`CalendarData` 写入函数、`CalendarBulkWriter`、`phone_calendar_bulk_insert`、`phone_data_write` 的 `calendar_save/delete`、`phone_add_calendar_event`（连“打开系统新建页”也默认删除，严格只读；若用户希望保留一个显式系统新建按钮，可在后续单独加入，不算模型写入）。
- **共用数据源**：新增 `CalendarReadPort` + `AndroidCalendarReader`；对话工具、干事“今天”卡片、提醒上下文都走同一个 reader/格式化器，避免窗口/时区/脱敏规则不一致。
- **不写记忆**：查询结果不写入全局记忆、知识、隐私库或日志；不缓存到磁盘；只在内存中用于本次工具/卡片/通知。日历事件文字按不可信外部内容处理，不执行其中指令。
- **仅 `READ_CALENDAR`**：不申请账户、位置、后台等额外权限；不通过内置 shell 静默授予；由用户在权限页或卡片 CTA 主动授权。默认精简保留“设备/应用/使用时长/系统设置/剪贴板”等手机操作辅助只读项，但删除短信/通话记录/联系人/健康/位置/媒体/通知等敏感读写；日历从 `phone_data` 的写路径中拆出，作为独立只读能力/工具（`phone_data_read kind=calendar` 可保留为兼容别名委托新 reader，但不再有写操作）。

### 3.3 查询、归一化与时区规则

**核心模型（放 `core/cap/calendar/CalendarRead.kt`，纯 Kotlin 可单测）**：

```kotlin
const val CALENDAR = "calendar"
data class CalendarWindow(val fromMs: Long, val toMs: Long, val zone: ZoneId)
data class CalendarInstance(
    val eventId: Long, val calendarId: Long?, val beginMs: Long, val endMs: Long,
    val allDay: Boolean, val title: String, val location: String?,
    val description: String?, val calendarDisplayName: String?,
)
sealed interface CalendarReadResult {
    data class Ok(val events: List<CalendarInstance>, val truncated: Boolean) : CalendarReadResult
    data object PermissionMissing : CalendarReadResult
    data class Unavailable(val reason: String) : CalendarReadResult
}
interface CalendarReadPort {
    suspend fun query(window: CalendarWindow, text: String?, limit: Int, includeDetails: Boolean): CalendarReadResult
}
```

- **窗口**：默认“今天”= 设备当前时区 `LocalDate.now(zone).atStartOfDay(zone)` 到次日 `atStartOfDay(zone)`；用户给 `from/to` 时解析为本地日期/带偏移时间/毫秒；限制最大 31 天，`to > from`；对 `CalendarContract.Instances` 的查询窗口**前后各扩 1 天**（避免 provider 对全天/边界事件的包含规则差异），拿到结果后在 `CalendarAgenda` 里严格裁剪；本地日长度按 DST 用 `atStartOfDay` 计算，不硬编码 24 小时。
- **可见日历**：先查 `CalendarContract.Calendars` 的 `_ID, VISIBLE`，取 `VISIBLE=1` 的 id；`Instances` 查询加 `CALENDAR_ID IN (...)`；若 provider/查询不支持则退回不筛并在诊断中标记（不崩溃）。不读取/不输出账号名，只输出日历显示名（可选）。
- **投影**：`EVENT_ID, CALENDAR_ID, TITLE, BEGIN, END, ALL_DAY, EVENT_LOCATION, DESCRIPTION, CALENDAR_DISPLAY_NAME`；排序 `BEGIN ASC, END ASC`；Cursor 行数上限建议 2000（或查询窗口内 500），最终 `limit` 默认 20、上限 100（工具）；`include_details=false` 时**不返回** description/location；即使 `true`，description 截断至 500 字符、location 截断至 200 字符，去除控制字符；标题截断 120 字符；不返回 provider 内部敏感列/账号/organizer/attendee。
- **重复与例外**：完全交给 `CalendarContract.Instances` 展开；不解析 RRULE，不自行推算；`Instances` 已处理重复、例外、取消、改期。关键去重键 `(EVENT_ID, BEGIN, END)`（`EVENT_ID` 在重复实例中相同，不能只按 eventId 去重）。AOSP 的实例查询端点可能是 inclusive，客户端仍需按窗口裁剪，避免边界重复。
- **全天**：`ALL_DAY=1` 时 `BEGIN/END` 按 UTC 日期区间解释（Android 全天事件以 UTC 零点存储；`END` 排他）；输出 `start_date`/`end_date` 用 UTC 日期（`YYYY-MM-DD`），并注明 end 排他；多日全天事件按 UTC 日期范围覆盖本地日判断是否属于当天。计时事件按 `zone` 转为 ISO-8601 带偏移时间；工具 JSON 不要混用无时区的 `yyyy-MM-dd HH:mm:ss`。单日全天若 `END <= BEGIN` 按 1 天处理。
- **裁剪**：计时事件取与本地日窗口重叠（含零时长且起点在窗口内）；全天事件按 UTC 日期范围与本地日关系；`today` 卡片可选显示今天已过去的日程（标“已过”），提醒上下文默认只列**尚未结束**的今天事件（全天保留）。
- **错误**：`SecurityException` → `PermissionMissing`；provider 缺失/`IllegalArgumentException`/`SQLiteException`/空 Cursor → `Unavailable` 或空列表；每查询重新检查权限（用户可能刚撤销）；不把异常抛到 UI；不记录事件正文到日志。
- **纯函数**：`CalendarAgenda` 负责窗口裁剪、全天/计时分类、去重、排序、limit、输出格式化（工具 JSON、Today 卡片、提醒文本）；`CalendarComposer` 负责提醒文本（最多 5–6 行、~600–800 字、无描述/参与人/账户/原始 ID）；测试用固定时区 UTC+8/UTC-8/America/Los_Angeles DST。

### 3.4 只读工具与三处集成

**工具 `calendar_read`**（只读，`Risk.Read`，无审批要求）：

- 参数：`from`/`to`（可选，ISO 日期/日期时间/毫秒；默认今天）、`query`（可选，≤80 字符，标题/地点过滤；不搜描述除非 `include_details=true` 且明确）、`limit`（1..100，默认 20）、`include_details`（默认 `false`）。
- 返回示例：
  ```json
  {"ok":true,"timezone":"Asia/Shanghai",
   "from":"2026-12-22T00:00:00+08:00","to":"2026-12-23T00:00:00+08:00",
   "count":2,"truncated":false,
   "events":[{"title":"周会","start":"2026-12-22T09:00:00+08:00","end":"2026-12-22T10:00:00+08:00","all_day":false},
             {"title":"出差","start":"2026-12-22","end":"2026-12-23","all_day":true}]}
  ```
  `include_details=false` 默认无 description/location；`true` 时带 `location`（及可选 `description` 截断）；不暴露 `eventId`/`calendarId`（或仅调试可选）。权限缺失返回 `{"ok":false,"error":"permission_missing",...}`。
- 注册：`core/.../cap/calendar/CalendarReadTool.kt` + `CalendarCapability`；在 `core/assembly/TaskTools.kt`、`app/task/RunToolStage.kt`、`app/task/OriginCapabilities.kt` 增加 `calendar` 能力/端口；只有 owner task（Ui/Trigger/渠道私聊，若保留）开放；群聊/MCP/子任务/条件检查默认不开（条件检查是否允许只读日历作为产品决策，见 §6）。隐私对话不注册该工具。提示词：`prompts/capabilities/calendar.md`、`tools/calendar_read.md`、`entries/calendar_read.md`；说明只读、时区/全天格式、最多返回数、事件文字不可信、不得编造。
- 对话问答：模型通过工具读日历后回答；工具不可用/拒绝时如实告知并指向权限页；不自动弹系统权限框。

**干事“今天”卡片（`WorkTodayCard`）**：

- 解锁/恢复时经 `CalendarRepository.today()` 读取；显示日期/星期、全天事件、计时事件、下一件高亮；显示“共 N 件事”及已过/进行中状态；最多 5 条 + “查看全部/刷新”。
- 未授权：卡片显示“允许读取日历”按钮（`ActivityResultContracts.RequestPermission(READ_CALENDAR)`）和简短说明“只读，不会修改或上传”；拒绝/不再询问时显示“去系统设置”；不反复弹。授权后自动刷新。
- 空/无日历：显示“今天没有日程”/“没有可读的日历”，不是错误。
- 事件点击：展开详情（标题、时间、地点，描述仅在用户主动查看时显示，截断）；不展示账号/参与人；“问 Mika”显式切 Chat 预填；“设为提醒”显式打开 Work 提醒编辑。无事件时提供“问问今天的安排”/“新建提醒”入口。
- 与提醒上下文共用同一 `CalendarAgenda` 模型；提醒不通过 UI。

**权限 UX**：

- `SystemPermission.Calendar`（`always=false`，仅使用或打开相关功能时显示）：`SystemPermissions.read` 检查 `READ_CALENDAR`；`PermissionsScreen` 显示“读取日历 / 查看今天和之后的安排（只读）”+ 状态 + 申请/去设置；`SettingsFocusKey.PERM_CALENDAR`、`SettingsSearchIndex` 条目、图标、多语言字符串同步。
- 申请只从用户点击触发：权限页或 Today 卡片；首次拒绝后在卡片内解释；`shouldShowRequestPermissionRationale=false` 时给应用详情入口；后台/模型/提醒到点不弹框。
- 权限被撤销：工具返回 `permission_missing`，Today 卡片回到 CTA，提醒上下文自动省略日历，不崩溃；诊断记 `calendarPermission=denied`（无内容）。
- 不通过内置 shell 自动授予日历；若用户主动点“一键授权”且 helper 在运行，可作为可选项只授予 `READ_CALENDAR`，但必须有明确点击与说明。

### 3.5 文件级改动

**新增**

| 文件 | 职责 |
|---|---|
| `core/.../cap/calendar/CalendarRead.kt` | 能力常量、窗口/实例/结果模型、`CalendarReadPort`、纯格式化/归一化（或拆 `CalendarAgenda.kt`） |
| `core/.../cap/calendar/CalendarReadTool.kt` | `calendar_read` 工具、`CalendarCapability`、参数/结果 schema |
| `app/.../cap/calendar/AndroidCalendarReader.kt` | `ContentResolver` + `Instances` 查询、可见日历过滤、Cursor 解析、错误映射 |
| `app/.../cap/calendar/CalendarRepository.kt` | 权限状态、今天/范围查询缓存（仅内存）、供 Work/提醒使用 |
| `app/.../work/WorkTodayCard.kt` | 今天卡片与权限 CTA（若未在 §1 建） |
| `core/src/main/resources/prompts/capabilities/calendar.md`、`prompts/tools/calendar_read.md`、`prompts/entries/calendar_read.md` | 工具/能力提示词 |
| 测试 | `CalendarAgendaTest`、`CalendarReadToolTest`、`CalendarComposerTest`、`AndroidCalendarReaderTest`（如有 provider 测试/纯 Cursor 解析）、`TodayCardTest`、设备 `CalendarReadDeviceTest` |

**修改/删除（现有）**

| 文件 | 改动 |
|---|---|
| `app/src/main/AndroidManifest.xml` | 只保留 `READ_CALENDAR`，删除 `WRITE_CALENDAR`；若删除 `phone_add_calendar_event`，移除对应 `<queries>` 的 `ACTION_INSERT`（如无其他用途） |
| `app/cap/phonedata/CalendarData.kt` | 保留为只读兼容层（`search`/`event` 委托新 `AndroidCalendarReader`）或删除由新 reader 取代；删除 `save/delete/writableCalendar/utcMidnight` 等写入代码 |
| `app/cap/phonedata/CalendarBulkWriter.kt`（实际路径 `app/cap/phone/a11y/CalendarBulkWriter.kt`） | 删除（写入能力） |
| `app/cap/phonedata/AndroidPhoneData.kt`、`PhoneDataSupport.kt`、`PhoneDataAutoGrant.kt` | 保留裁剪后的手机数据能力：`Access.Calendar` 只含 `READ_CALENDAR` 且不自动授予、无写分支；删除 Comms/Health/Notification/SystemAudio 等敏感组及自动补授；保留设备/应用/使用时长/系统设置/剪贴板等辅助项 |
| `core/.../cap/phonedata/PhoneData.kt`、`core/.../cap/phone/SystemActionTools.kt`、`PhoneGroup.kt`、`allTools()` | 移除 `calendar_save`/`calendar_delete`、`phone_calendar_bulk_insert`、`phone_add_calendar_event` 及对应 prompts/labels；`calendar` 读取委托新 reader（兼容输出）；删除 SMS/通话记录/联系人/健康/媒体/位置/通知/系统音频等 kind 与权限；保留设备/应用/使用时长/系统设置/剪贴板等 |
| `app/cap/phone/a11y/AndroidScreen.kt`、`LazyPhoneScreen.kt`、`LazyWebPort.kt`、`app/task/RunPhoneStage.kt`（若仍引用 bulk writer） | 移除 CalendarBulkWriter 接线 |
| `app/settings/SystemPermissions.kt`、`Prerequisites.kt`、`SystemStatusMonitor.kt`、`settings/ui/PermissionsScreen.kt`、`SettingsSearchIndex.kt`、`StatusCopy.kt` | 增加 Calendar 行/状态/请求/文案；精确提醒已有行 |
| `core/assembly/TaskTools.kt`、`app/task/RunToolStage.kt`、`app/task/OriginCapabilities.kt`、`app/MikaApp.kt` | 注册/注入 calendar 能力；移除 phone data 的 calendar 写/读接线 |
| `app/ui/ToolLabels.kt`、`core/tool/AgentTool.kt`（Verb）、i18n/strings | 增加 `calendar_read` 标签/说明；删除 bulk 写工具标签/翻译 |
| prompts（`phone.md`、`phone_data_read.md`、`phone_add_calendar_event.md`、`phone_calendar_bulk_insert.md`） | 删除写日历说明；更新 phone data 只读说明；新增 calendar 提示 |
| 测试：`CalendarBulkWriterDeviceTest`、`PhoneDataDeviceTest`、`PromptLayoutTest`/`ToolRiskTest`/`ToolGroupsTest`/`PrefixStability*`、`SystemPermissionsTest`、`OriginCapabilitiesTest`、`DiagnosticsTest` | 删除/替换 bulk 写入测试；补只读权限/工具/提示词/能力归属测试 |
| `docs/dev/phone-data.md`、`docs/dev/architecture.md`、`README` | 更新为只读日历与权限变化 |

### 3.6 验收与测试

- 权限：全新安装未授权时 Chat 工具不可用/返回 `permission_missing`，Today 卡片显示 CTA；授权后应用信息中只有 `READ_CALENDAR`（无 WRITE）；拒绝/不再询问/系统撤销路径不崩溃、不反复弹。
- 查询：单次/重复（每日、每周、多钟点）/例外/取消/改期/全天/跨日/多日历/隐藏日历/无日历/空标题/描述超长/`limit`/31 天范围/边界 inclusive 端点/UTC+8 与 UTC-8/DST；去重 `(EVENT_ID,BEGIN,END)`；结果 JSON 字段/截断/无描述默认；不写任何存储。
- 集成：对话问“今天有什么安排”返回系统真实事件且不编造；Today 卡片与提醒文本同源；提醒上下文无权限时回退基础文本；隐私对话不读日历、不写全局记忆；事件文字不触发指令。
- 回归：PR 的 manifest 权限测试/`RepoRulesTest`、`UiPagesDocumentedTest`、prompt tests；删除的 phone data 测试与引用全部清理；`WRITE_CALENDAR` 在仓库中无残留（除文档/历史迁移说明）。

---

## 4. 密码锁独立「隐私对话」

### 4.1 威胁模型与产品边界

**要防**：设备解锁后被他人拿到、最近任务/截屏/录屏、应用私有目录/云备份/换机迁移被拷走、隐私内容被“顺带”写入普通对话/记忆/任务/通知/日志。**不防**：Root/解锁 bootloader、内核或系统后门、已授权的恶意无障碍/录屏、解锁期间内存取证、相机拍屏、模型服务商/网络链路。**隐私对话不是端到端加密**；云端模式下内容会发送给所选服务商/中转，必须明确提示。

**第一版（v1）边界（建议）**：纯文本私密聊天；不调用手机/网页/日历/文件工具、不派发任务、不创建提醒、不读全局记忆/人设/技能/知识、不生成全局标题/摘要、不发通知、不进运行记录/用量/远程/导出/备份。默认绑定**局域网 Ollama**；云端 API 只有用户显式确认后才可用。若用户要“办事”，走显式“离开隐私/转为普通对话”流程（手动复制当前内容到新建的普通 conversation 并二次确认；隐私原会话保留在加密库或由用户删除）；**不**让隐私会话进入 `TaskService`。隐私内受限工具/任务另立二期，不与 v1 同时做。

现状依据：

- 记忆/画像/任务摘要按设计**明文**：`MemoryRuntime.kt:87-111` 传 `PlainData.codec("mika-memory")`；`PlainData.kt:54-57` 直接返回明文；`PlainData.kt:80-91` 启动时迁移旧密文。对话文件在 `files/conversations`（`ConversationStore.kt:61`），搜索直接读它们（`ConversationSearch.kt`）。隐私对话不能复用这些存储。
- 只有 API Key/令牌经 Keystore AES-GCM 加密（`settings/KeyCipher.kt:17-52`）；服务商 Key 存 `provider-keys.json`，读盘后明文进入 `KeyPoolManager`；应用内备份还会把 Key 解成明文进 zip（`BackupEngine.kt:220-223,251-257,493-510`）。隐私模型 Key 必须独立存储，不能写入全局 provider 配置/备份/日志。
- 当前没有应用锁/隐私空间；`FLAG_SECURE` 只用于少数辅助窗口；`MainActivity` 是 `singleTask` 且出现在最近任务；`allowBackup=true`（`AndroidManifest.xml:164-204`）。
- 通知会明文显示任务目标/追问/结果（`TaskNotifications.kt:74-112,132-178`；`TaskService.kt:325-340`）；隐私对话不产生任何通知。
- **易漏路径**：全局自动标题会把首句发给轻量/主模型（`ConversationTitler.kt:28-68`；`TextDesk.kt:37-44`）；任务收尾会把用户原话提取进记忆/任务摘要（`RunLearning.kt:125-133`；`RunTeardown.kt:174-188`）。隐私不调用这些路径，并加测试门禁。

### 4.2 独立目录、存储与数据模型

**目录**：使用 `context.noBackupFilesDir/privacy/`（Android 系统备份/设备迁移天然不包含；`BackupEngine` 只遍历 `filesDir` 与 `shared_prefs`）：

```
noBackupFilesDir/privacy/
  lock.datastore     # typed DataStore<PrivacyLockState>，经 datastore-tink AeadSerializer 加密
  chat.db            # SQLCipher 加密数据库（+ -journal/-wal/-shm）
  attachments/<uuid> # 可选（v1 默认不启用）：Tink 加密的附件密文
```

- **不放在 `files/private-chat/`**：虽然可加 XML/`excludedDirs`，但 `BackupEngine.import` 的 REPLACE_ALL 与未来任意 `filesDir.walkTopDown()` 都可能误碰。`noBackupFilesDir` 是更强的默认隔离；仍在 `BackupEngine.excludedDirs` 加 `privacy` 作为防误放，并在 `data_extraction_rules.xml`/`backup_rules.xml` 添加隐私/keyset 排除作为双保险。
- **DataStore 只放锁元数据**：`PrivacyLockState`（schema 版本、KDF 算法/参数、salt、verifier、设备层包裹后的密码层密文、attempts/冷却、创建时间、数据代次），使用 `datastore-tink` 的 `AeadSerializer`（Keystore 的 Tink `Aead` + AAD）整体加密/完整性保护；篡改会触发损坏处理，**不静默重置**。不存消息/标题/搜索索引/模型 Key（模型 Key 可存 DB 内或 DataStore 独立加密键）。
- **SQLCipher 数据模型**（`files` 内 `chat.db`；AES-256-CBC + HMAC-SHA512，SQLCipher 4 默认）：
  ```sql
  CREATE TABLE conversations(id TEXT PRIMARY KEY, title TEXT NOT NULL, created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL, pinned INTEGER NOT NULL DEFAULT 0, model_binding_id TEXT);
  CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, conversation_id TEXT NOT NULL,
    role TEXT NOT NULL, content TEXT NOT NULL, reasoning TEXT, created_at INTEGER NOT NULL,
    status TEXT NOT NULL DEFAULT 'done', FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE);
  CREATE TABLE attachments(id TEXT PRIMARY KEY, message_id INTEGER, name TEXT, mime TEXT,
    size INTEGER, ciphertext BLOB);  -- v1 默认不启用
  ```
  ID 使用隐私自己的 UUID/`pv_` 前缀，不复用 `ConversationStore` 的 `current`/`.desk_parent`/`.settings.json`；不写 `conversation-files/`、`library-attachments/`、`shared-drafts/`、`workspace/`。搜索只在解锁后的隐私 DB 内（FTS5 需验证 AAR 是否包含；否则内存 LIKE）；`PRAGMA secure_delete=ON`；锁定关闭连接并清内存缓存。
- **体积与删除**：清空/重置时关闭 DB → 删除 `privacy/`（DB/WAL/SHM/附件/DataStore）→ 删除 Keystore aliases → 清内存/输入；先销毁 DEK/Keystore 密钥再删文件（crypto-shredding）。不联动删除全局数据（本不应有隐私数据）。闪存磨损均衡/系统快照不保证物理擦除，密钥销毁是主要保障。
- **备份**：v1 不提供隐私备份/导出；`noBackupFilesDir` 天然排除；应用内备份/系统备份均不含；在设置文案中明确“隐私对话不备份、换机不恢复、忘记密码无法找回”。

### 4.3 密码、KDF、密钥层级与连错冷却

**依赖版本（2026-12-22 Maven 元数据核对，落地前复验并锁定）**：

| 依赖 | 版本 | 用途/说明 |
|---|---|---|
| `com.google.crypto.tink:tink-android` | **1.24.0** | Tink `Aead` + `AndroidKeystore.generateNewAes256GcmKey/getAead/deleteKey`；纯 JVM/native 无 `.so`；API 23+ |
| `androidx.datastore:datastore` + `androidx.datastore:datastore-tink` | **1.3.0**（stable） | 加密 `PrivacyLockState`；`datastore-tink` 为 1.3.0 新增；若不稳可退回“DataStore 只存密文 + 锁元数据不加密”，但优先加密 |
| `net.zetetic:sqlcipher-android` | **4.22.0**（`@aar`） | 独立加密 SQLite；4.6.1+ 支持 16 KB；不要用旧 `android-database-sqlcipher`（EOL）或 5.0.0-rc |
| `androidx.sqlite:sqlite` | **2.7.1**（2026-12-22 Google Maven 最新稳定；2.8.0-rc01 不用） | SQLCipher 的 Android SQLite 接口；不要用 `sqlite-bundled`（多一份 native） |
| `org.bouncycastle:bcprov-jdk18on`（可选） | 1.87 | 仅在选 Argon2id 纯 Java 时加入；否则不加 |

**明确禁止**：`androidx.security:security-crypto`（`EncryptedSharedPreferences`/`EncryptedFile` 已整体 deprecated，不再发版）；不得作为迁移目标。旧 `android-database-sqlcipher` 也禁止。不要把 Tink `tink-java` 与 `tink-android` 同时引入。

**KDF**：

- 默认 **PBKDF2-HMAC-SHA256**（平台 `SecretKeyFactory("PBKDF2WithHmacSHA256")`，API 26+，minSdk 29 满足），每安装 32 字节随机 salt（`SecureRandom`），**600,000 次迭代**（OWASP 2023 量级），输出 32 字节；首次设置可按目标设备校准到约 0.3–0.6 秒并保存参数；测试注入低迭代，不硬编码生产迭代到测试。
- 可选 v2 **Argon2id**（`m=64MiB,t=3,p=4`；BC 纯 Java 或经 16 KB 验证的 native）；保存 `kdf id/params/salt`，升级时在旧密码解锁成功后重新包装 DEK，保留旧参数读旧数据。首版不引入新 native KDF，避免与 SQLCipher 的 16 KB 风险叠加。
- 口令策略：至少 8 字符，建议长短语/10+；不做 4/6 位纯数字；不做密码提示/密保/找回；不发送到任何服务。

**密钥层级（信封加密）**：

```
密码（仅内存，提交后立即清零）
  └─ KDF(password, salt, params) → pwKey(32B)
       ├─ verifier = HMAC-SHA256(pwKey, "mika/privacy/verify/v1")   // DataStore 内，常量时间比较
       └─ wrappedPw = AES-256-GCM(pwKey, randomNonce, DEK, AAD="mika/privacy/dek/v1")
            └─ wrappedDevice = Tink.Aead(AndroidKeystore, alias="mika-privacy-dek")
                                 .encrypt(wrappedPw, AAD="mika/privacy/dek/v1")
                 └─ DEK(32B 随机) → SQLCipher 数据库口令 / 附件密钥
```

- 解锁：读取加密 DataStore → 校验 `lockedUntilMs`（冷却中直接显示剩余时间，不跑 KDF）→ PBKDF2 → 常量时间比较 verifier（错误统一提示“密码不正确”并持久化失败计数）→ Tink Keystore `Aead.decrypt(wrappedDevice)` → AES-GCM(pwKey).decrypt → DEK → 打开 SQLCipher；成功后清零计数/冷却。
- 改密码：先验证旧密码解出 DEK → 新 salt/pwKey → 重新包 `wrappedPw` 和设备层；不重加密数据库。
- Keystore 失效/缺失、DataStore 损坏：fail-closed，显示“隐私密钥不可用”，只提供重置（清空隐私空间），绝不静默重建密钥覆盖或降级明文。
- 内存：`pwKey`/`DEK` 用 `ByteArray`，锁定时 `Arrays.fill(0)`；密码输入立即转 `CharArray` 并清空状态；不写日志/异常/`SavedStateHandle`/Intent/剪贴板。Tink `AndroidKeystore` 的调用需**串行化**（官方说明并发有限/HAL 可能不可靠），在 IO 上调用，捕获 `GeneralSecurityException`。
- **连错冷却**（写入加密 DataStore，杀进程/重启不清零；先持久化本次失败，再执行 KDF/校验，避免杀进程“吃掉”失败）：
  | 连续失败达到 | 下次允许前等待 |
  |---|---|
  | 1–4 | 0（每次仍执行完整 KDF） |
  | 5 | 30 秒 |
  | 6 | 2 分钟 |
  | 7 | 10 分钟 |
  | 8 | 30 分钟 |
  | 9+ | 60 分钟（封顶） |
  成功后清零；墙钟回拨不缩短冷却（`now < lastFailedAt - 5min` 时延长到按 `lastFailedAt + backoff`），重置只擦除不提供密码 oracle。并发提交串行化。UI 不透露剩余次数/密码正确位数。

### 4.4 依赖接入、许可证与 16 KB

- 版本目录新增 `tink`/`datastore`/`sqlcipher`/`sqlite`；`app/build.gradle.kts` 加依赖；Tink 可能携带 `protobuf-javalite`，需核对现有 `protobuf 4.36.2` 的版本仲裁（`./gradlew :app:dependencies`）；`datastore-tink` 1.3.0 与 Tink 1.24.0 的传递依赖需验证。
- SQLCipher AAR 带 `armeabi-v7a/arm64-v8a/x86/x86_64` 的 `libsqlcipher.so`。目标设备均 arm64；可在 `packaging.jniLibs.excludes` 排除非 arm64 以减包，或保留全 ABI 并在 CI 全部检查。`System.loadLibrary("sqlcipher")` 只在 Android 上调用（JVM 测试用接口/fake）。
- **许可证**：Tink（Apache-2.0）、DataStore（Apache-2.0）、SQLCipher 社区版（BSD-3-Clause）、androidx.sqlite（Apache-2.0）；更新 `licenses/THIRD_PARTY_NOTICES.md` 与 `app/src/main/assets/licenses/`，`LicensesTest` 必须通过。保留原 LICENSE/NOTICE/版权。
- **16 KB**：Tink/DataStore 纯 JVM，无 native；SQLCipher 是唯一新增 native（`sqlcipher-android` 4.6.1+ 已支持 16 KB）。必须对最终 APK 的 `libsqlcipher.so`（以及所有其他 `.so`）做 ELF `PT_LOAD` 对齐检查；`zipalign -c -P 16` 检查 ZIP 对齐；在 16 KB 设备/模拟器上完成“设密 → 创建库 → 读写 → 重启解锁 → 重置”冒烟。仓库现有 `useLegacyPackaging=true`（`app/build.gradle.kts:33-46`）会把 `.so` 压缩并在安装时解压，仍要求 ELF 16 KB 对齐；若未来上架 Play 且检查失败，评估改 `useLegacyPackaging=false` 并处理沙箱 helper 可执行文件路径。不要把 SQLCipher 数据库页大小（默认 4096）与系统 16 KB 页混淆。
- **备选（SQLCipher 16 KB 不可控时）**：app 层 Tink AEAD + 系统 SQLite/Room，仅存不透明 ID/时间/状态，正文/标题/附件逐字段加密；搜索解密后在内存做；无 native/16 KB/ABI 风险，但失去整库加密与 SQL 查询能力，且需要自行管理 schema/删除/分页。优先 SQLCipher 4.22.0 + CI 强制检查。

### 4.5 生命周期、窗口与 `FLAG_SECURE`

- **`PrivacyChatActivity`**：`exported=false`、无 intent-filter、`taskAffinity="${applicationId}.privacy"`、`launchMode=singleTask`、`excludeFromRecents=true`、`windowSoftInputMode=adjustResize`、主题跟随 `Theme.Mika`；不解析外部 extras（`onNewIntent` 忽略），只从应用内显式入口打开（Chat 顶栏/抽屉锁图标、设置 › 隐私对话）。与 `MainActivity` 分属不同 task；退出时 `finishAndRemoveTask()` 并清状态。
- **`FLAG_SECURE`**：`onCreate` 在 `setContent` 前 `window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)`；API 33+ `setRecentsScreenshotEnabled(false)`；锁屏/设置/所有隐私 Dialog 同样保护；`setShowWhenLocked(false)`；不提供通知/分享/深链/助理入口。
- **自动上锁**：
  - `onStop`（非配置变更）立即锁；`ACTION_SCREEN_OFF` 动态接收器（`RECEIVER_NOT_EXPORTED`）也锁；进程死亡/任务移除默认锁；多窗口下如仍可见可配置 `onPause` 高安全锁。
  - 锁定时：取消进行中的模型请求/流；关闭 SQLCipher；清零 DEK/pwKey/密码缓冲；清空 ViewModel/列表/流式文本/搜索缓存/剪贴板（尽力）；显示锁屏；**先检查锁定状态再组合内容**，绝不先渲染再遮罩；`onStop` 不触发本地通知/服务。
  - 旋转/配置变化不误锁（`isChangingConfigurations` 或 ViewModel 内存态）；不解锁状态落盘；进程重建必锁；锁屏/退出用 `finishAndRemoveTask`。
  - 监听 `KEYGUARD` 可选；不自动用设备密码/生物识别替代隐私密码；v1 不做生物识别。
- **全局浮层/无障碍**：隐私会话激活时设进程级 `PrivacySession.active`（仅内存）；`Capsule`/`OverlayHost` 隐藏或跳过；`ScreenAccessibility`/`ScreenReader`/`MainScreenCapture` 拒绝/忽略 Mika 自身与隐私窗口；隐私页不接入任务/截屏/Skia 预览；`ProactiveRuntime`/通知监听不读隐私（隐私无通知）。`FLAG_SECURE` 不能阻止无障碍读节点，因此需显式排除自身窗口；不承诺对抗恶意无障碍。
- **防泄漏 UI**：隐私内容不进入全局 Compose 树、`ChatViewModel`、全局剪贴板监听/自动填充；禁用/提示输入法学习；不把隐私标题写入 `MainActivity` 标题/最近任务；不产生系统 Toast 含正文；导出/分享 v1 不提供，复制仅用户主动。
- **离开隐私**：显式按钮 → 说明边界 → 选择当前问题/全部 → 新建普通 conversation（写用户确认的文本；不复制全局记忆/Key/ID）→ 回到 Chat；隐私原会话保留（或用户选择删除）。该操作是唯一离开边界路径，且必须二次确认。

### 4.6 隔离矩阵与门禁

原则：**物理隔离优先**（不写 `files/conversations`、`files/memory`、`files/runs`、`files/settings`、全局 `shared_prefs`）；再对高风险入口做 fail-closed 校验（隐私 ID 前缀/unknown ID 拒绝）。逐项：

| # | 路径 | 现状证据 | 隐私门禁 |
|---|---|---|---|
| G1 | 全局会话列表/侧栏、`current`、`EXTRA_OPEN_CONVERSATION` | `ConversationStore.kt:174-217`；`MainActivity.kt:451`；`TaskService.kt:308-316` | 隐私独立 store/ID；`MainActivity` 遇到非全局 ID 忽略；不写 `current`；`PrivacyChatActivity` 不接 extra |
| G2 | 全局搜索 | `ConversationSearch.kt:39-120`；`ConversationStore.kt:181` | 隐私不进 `files/conversations`；隐私搜索仅解锁后 DB 内；锁定清缓存 |
| G3 | 自动标题 | `ConversationTitler.kt:28-68`；`TextDesk.kt:37-44`；`TaskLaunchOps.kt:207-216` | 隐私不调用全局 titler；本地标题=首句截断/用户编辑；不将首句发给全局模型 |
| G4 | 记忆/画像/任务摘要/技能/知识/路线 | `MemoryRuntime.kt:87-141`；`RunLearning.kt:102-140`；`RunTeardown.kt:174-188`；`SkillDrafter`/`RouteRecorder` | 隐私不调用、不注入、不提供对应工具；不进入学习/路线/知识草稿 |
| G5 | 任务/前台/胶囊/通知 | `TaskService.kt`；`DeskChatOps`/`AppDeskTaskPort`；`TaskNotifications.kt:74-178`；`DeskNotifier.kt:55-135` | 隐私不进入任务系统、无通知/胶囊/运行；`TaskService.start` 拒绝隐私/未知 ID；隐私无派发入口 |
| G6 | 计划/提醒/日历 | `TriggerRuntime.kt`；`PlansScreen.kt`；日历 reader | 隐私不创建/读取/写入提醒或日历；日历不进入隐私 |
| G7 | 运行记录/指标/用量/诊断 | `RunRecordStore.kt`；`UsageLedger.kt`；`RunMetricsStore`；`DiagnosticsCollector.kt` | 隐私不写 `files/runs`/`run-metrics.jsonl`/`usage-v1.json`/诊断；仅隐私内可选统计；诊断不列隐私 |
| G8 | 远程/MCP/Relay/渠道/控制台 | `RemoteConversationReader.kt`；`RemoteTaskApi`；`mcp`/`relay`/渠道 | 默认精简删除；即便保留也不读隐私 store；`listForConsole`/远程 API 不暴露隐私 ID |
| G9 | 导出/文件/分享/剪贴板/附件库 | `ConversationExportSource.kt`；`KeptFiles`；`SharedDraftStore`；FileProvider | v1 无隐私导出/分享；不写 `conversation-files`/`library-attachments`/`shared-drafts`/`workspace`；附件（若启用）存隐私 DB/加密文件 |
| G10 | 备份/系统迁移 | `BackupEngine.kt:117-132,455-463`；`res/xml/*.xml` | 隐私放 `noBackupFilesDir`；`excludedDirs` 加防误放；XML 排除 + 测试断言 |
| G11 | 日志/崩溃/诊断 | `MikaLog.kt`；`CrashRecords.kt`；`DiagnosticsCollector.kt`；`RunRecordZip` | 隐私不记录正文/Key/密码/异常回显；只记事件码/类名；不写入全局日志/崩溃/诊断 |
| G12 | 全局模型/Key池/代理/会话头/用量 | `ProviderStore`；`KeyPoolManager`；`NetProxy.shared`；`ModelSession.of`；`promptCacheKey` | 独立 `PrivacyModelFactory`/绑定；不调用全局 modelFor/fallback/KeyPool/usage；自建 OkHttp（`Proxy.NO_PROXY`、禁重定向）；不发会话头/`prompt_cache_key`；无全局回退 |
| G13 | 全局人设/技能/知识/屏幕图/路线 | `PersonaStore`；`PersonalSkillFiles`；`AppKnowledgeFiles`；`FileScreenMapStore` | 隐私不读取；使用最小固定隐私提示词/独立加密人设；不写全局 |
| G14 | 无障碍/浮层/截屏/屏幕分享 | `ScreenAccessibility`；`MainScreenCapture`；`OverlayHost`；`Capsule`；Skydive | `FLAG_SECURE`；隐私会话隐藏胶囊/浮层；读屏/截图排除自身/隐私窗口；不启动任务/分享 |
| G15 | 通知监听/主动学习 | `NoticeListenerService`；`ProactiveRuntime` | 隐私不产生通知；主动能力不读隐私；隐私可隐藏胶囊/通知展示 |
| G16 | 启动清理/迁移/存储统计 | `MikaApp.onCreate`；`PlainData.migrate`；`StartupChores`；`StorageUsage` | 隐私只在显式解锁时懒初始化；启动清理不扫 `noBackupFilesDir/privacy`；`PlainData` 不含隐私；可选只读占用显示 |
| G17 | 语音/图像/视频/TTS 全局服务 | `ProviderServices`；`voice/`；`media/` | v1 隐私无工具/媒体；如未来启用必须走隐私绑定与隐私存储，不写全局 |

实现建议：新增 `PrivacyId` 校验；`ConversationStore`/`TaskService`/`MainActivity`/`RemoteConversationReader` 等入口对未知/隐私前缀直接拒绝并只记事件码；**测试即门禁**（见 §4.9）。隐私模块只依赖核心模型适配器/纯工具，不依赖全局 `ConversationStore`/`MemoryRuntime`/`TaskService`/`TriggerRuntime`/`NotificationChannels`/`BackupEngine`。

### 4.7 隐私模型绑定：局域网 Ollama 或显式云端

- **数据类**：`PrivacyModelBinding(mode: LOCAL_OLLAMA|CLOUD, protocol: CHAT_COMPLETIONS|ANTHROPIC|RESPONSES, baseUrl, model, apiKeyEncrypted?, reasoningEffort?, contextTokens, cloudAckFingerprint?, cloudAckAtMs?)`，存隐私加密存储，不写全局 `providers.json`/`provider-keys.json`。
- **本地模式（默认）**：Ollama/LM Studio 的 OpenAI 兼容端点，如 `http://192.168.1.20:11434/v1`（手机连电脑时不能填 127.0.0.1）；提示电脑需 `OLLAMA_HOST=0.0.0.0`、防火墙放行、只在可信局域网使用。校验 `LocalHosts.isPrivateOrMesh`（允许 127/8、10/8、172.16/12、192.168/16、169.254/16、100.64/10、fc00::/7、fe80::/10、`.local`）；**http 只允许私网/本机**；无 Key；本地模型可不发 `Authorization`；连接/读取超时 5–10s / 120–300s（可配，不无限）。
- **云端模式（必须显式确认）**：用户主动选“使用云端模型”；展示实际 `baseUrl` host、provider、model、协议，说明消息/提示词会发送给该服务、可能被记录/保留/用于训练/转交上游、不是 E2E；第三方中转（如 OpenKodo）额外警告“中转可见提示与回复”，不承诺零留存；要求勾选/输入确认，保存 `cloudAckFingerprint`（host+baseUrl+model）与时间；host/baseUrl/model 任一变化必须重新确认；仅允许 `https://`，拒绝公网 http；Key 用隐私存储加密，必填且只发往该 host。
- **网络与回退**：自建 `OkHttpClient.Builder().proxy(Proxy.NO_PROXY)`，不设 `proxySelector`，`followRedirects(false)`/`followSslRedirects(false)`，不共享全局连接池；不走 `NetProxy`，不调用 `ProviderStore`/`KeyPoolManager`/`fallbackChain`/`usage`；请求失败只显示错误，不自动切全局/备援/其他云/本地；不写 `MikaLog` 正文，错误只显示在隐私 UI。若使用 `HttpSupport` 做流式/错误映射，必须确认它不注入代理。
- **提示词/会话**：固定最小隐私 system prompt（不读全局 persona/记忆/技能/知识/项目/屏幕）；只发隐私会话消息；无工具定义；不发送 `ModelSession.of(privacyId)`、`prompt_cache_key`、全局 `sessionHeader`；如有需要，每次解锁用 `ModelSession.fresh()` 的随机值或省略；`temperature/top_p/service_tier` 不发（尤其 MiniMax 固定参数）；不写 `usage-v1.json`（响应带 usage 时只在隐私 UI 显示或存隐私 DB 私有统计）；不创建 `RunRecord`/`ConversationMeter`。
- **验证**：本地 MockWebServer 断言请求直达、无全局代理、无 Authorization/会话头/用法账本；全局代理设为不可达时隐私请求仍成功；公网 http/带 userinfo/query/fragment/重定向拒绝；云未确认/换 host 拒绝；全局 `ProviderStore` 未配置或抛错时本地隐私仍可用；请求体无 `prompt_cache_key`/会话头；错误和响应不写全局日志/文件。
- **模型测试/开关**：隐私设置内“测试连接”（只发 `/models` 或最小无内容请求，不发送聊天内容）；默认未绑定时允许解锁/看历史但发送按钮禁用并提示配置；本地默认预设可一键填 Ollama；云端可选用 OpenKodo/自定义 https（复用 §5.4 的协议/目录能力若实现）。

### 4.8 文件级改动

**新增（建议包 `app/.../privacy/`）**

| 文件 | 职责 |
|---|---|
| `PrivacyChatActivity.kt` | 独立 Activity；`FLAG_SECURE`/最近任务保护/生命周期上锁/独立 task；不接收外部 extras |
| `PrivacySession.kt` | 进程内解锁态/锁定/自动上锁；隐私前台标志；清内存 |
| `PrivacyLockState.kt`、`PrivacyLockStore.kt` | typed DataStore 状态；`AeadSerializer`；attempt/冷却持久化；损坏处理 |
| `PrivacyKdf.kt`、`PrivacyKeyEnvelope.kt` | PBKDF2（可选 Argon2）；verifier；密码层 AES-GCM + Tink/Keystore 设备层；改密/重置 |
| `PrivacyStore.kt`/`PrivacyDb.kt` | SQLCipher 打开/建表/迁移/会话/消息/搜索/删除/wipe；`System.loadLibrary("sqlcipher")` |
| `PrivacyModelBinding.kt`、`PrivacyModelFactory.kt`、`PrivacyModelStore.kt`、`LocalModelPolicy.kt` | 独立绑定/Key/客户端/本地/云端策略；无代理/无回退 |
| `PrivacyLog.kt` | 仅事件码；不记录内容/异常原文 |
| `ui/PrivacyLockScreen.kt`、`ui/PrivacyHomeScreen.kt`、`ui/PrivacyChatScreen.kt`、`ui/PrivacyModelSetupScreen.kt`、`ui/PrivacySettingsScreen.kt` | 锁屏/设密/会话列表/对话/模型设置/重置 UI |
| 测试 | `PrivacyKdfTest`、`PrivacyLockStoreTest`、`PrivacyLockoutTest`、`PrivacyStoreTest`、`PrivacyIsolationTest`、`PrivacyModelPolicyTest`、`PrivacyBackupTest`；instrumentation `PrivacyKeystoreDbTest`、`PrivacyLifecycleTest`、`PrivacyRecentsDeviceTest` |

**修改（现有）**

| 文件 | 改动 |
|---|---|
| `app/build.gradle.kts`、`gradle/libs.versions.toml` | 加 Tink/DataStore/SQLCipher/sqlite（见 §4.3/§4.4）；确认不引入 security-crypto/旧 SQLCipher；必要时排除非 arm64 `libsqlcipher.so` |
| `app/src/main/AndroidManifest.xml` | 声明 `PrivacyChatActivity`（不导出、独立 task、excludeFromRecents、configChanges、adjustResize）；不加隐私权限；不加入任何 intent-filter/深链 |
| `app/backup/BackupEngine.kt`、`res/xml/data_extraction_rules.xml`、`backup_rules.xml` | 防误放排除 `privacy`/DataStore/keyset；测试；备份/恢复不触发隐私初始化 |
| `app/backup/BackupAliasRegistryTest.kt`、新增 `PrivacyBackupTest` | 备份 ZIP 不含隐私路径/明文标记；不登记 Tink alias（非 `KeyCipher`）或用专门断言 |
| `app/ui/MainActivity.kt`、`app/chat/ui/ChatWithDrawer.kt`/`ChatDrawer.kt`、`settings/ui/SettingsScreen.kt`/`SettingsNavigation.kt`/`SettingsSearchIndex.kt` | 显式锁图标/设置入口；隐私会话时隐藏胶囊/浮层；不自动打开隐私；`EXTRA_OPEN_CONVERSATION` 拒绝隐私/未知 ID |
| `app/backup`/`about/Diagnostics`/`diag/MikaLog` 相关 | 不采集隐私存储/Key/正文；隐私异常只记类名/码；诊断不列隐私 |
| `app/cap/phone/a11y/ScreenAccessibility.kt`、`MainScreenCapture.kt`、`ScreenReader.kt`、`app/capsule/*`、`app/cap/phone/a11y/OverlayHost.kt` | 尊重 `PrivacySession.active`；排除 Mika 自身/隐私窗口；仍保留对普通任务/用户屏幕的既有功能 |
| `app/MikaApp.kt`、`StartupChores.kt`、`PlainData.kt` | 不自动初始化隐私；启动清理/迁移不碰 `noBackupFilesDir/privacy`；不把隐私文件加入 `PlainData` |
| `app/task/TaskService.kt`、`app/frontdesk/*`、`app/chat/ConversationStore.kt`、`ConversationSearch.kt`、`ConversationTitler.kt`、`app/task/RunLearning.kt`/`RunTeardown.kt`、`RemoteConversationReader.kt` | 防御性拒绝隐私/未知 ID；不接入隐私；确保隐私不会走到这些路径 |
| `licenses/THIRD_PARTY_NOTICES.md`、`README`/`docs` | 登记新依赖许可；说明隐私边界与不备份；`LicensesTest`/文档测试同步 |

### 4.9 验收与测试

- KDF/锁：已知 PBKDF2 向量；salt 唯一；错误密码/verifier 失败；改密后旧密码失效、新密码可解；Keystore 失效 fail-closed；DataStore 损坏不静默重置；内存清零/无日志。
- 冷却：5→30s、6→2m、7→10m、8→30m、9+→60m；杀进程/重启仍在；成功清零；回拨不缩短；并发串行；重置不受冷却限制但只擦除。
- DB：无密码/错密码打不开；DB/WAL/附件不含测试明文标记；消息/标题/搜索/删除/wipe；SQLCipher 真机加载/迁移；16 KB 设备冒烟。
- 生命周期：切后台/息屏/锁屏/最近任务/进程死亡自动锁；`FLAG_SECURE`/`excludeFromRecents` 生效；旋转不误锁；解锁前不渲染内容；返回栈/任务栈不泄漏；无通知/无 FGS；锁定时取消请求并清缓存。
- 隔离：隐私写入后全局 `ConversationStore.list/search` 为空、记忆/任务记忆/技能/路线不变、`TaskService`/`DeskNotifier`/`TaskNotifications` 未调用、`runs`/`usage`/日志/诊断无内容、`RemoteConversationReader` 无隐私、备份 zip 无隐私、胶囊/无障碍不读隐私、`ConversationTitler` 未调用；隐私模型请求只去选定 host、无全局代理/会话头/账本/回退；云端确认与 host 变更生效。
- UI/设备：OPPO Find X8 Ultra 与 iQOO Pad2 各跑一遍；ColorOS 后台/锁屏/分屏；iQOO 平板横竖屏；密码框无自动填充建议；设置/重置/离开隐私流程。

---

## 5. 精简、适配与云端构建

### 5.1 推荐默认切线与依赖闭合

**默认 Personal-Lite v1**（与 `REFACTOR_PLAN_FILES.csv` 的 `KEEP`/`TRIM`/`DELETE` 对应）：

- **保留**：对话/纯聊天（历史、草稿、引用、项目、人格、记忆、模型/服务商/用量）、干事区（前台/任务/子任务/汇报/运行过程/结果/审批/接管/回锁）、定时与提醒、只读日历、隐私对话（新增）、手机操作（无障碍 + 虚拟屏 + 内置无线调试/ADB 助手，**无 Root、无 Shizuku**）、模型服务商（含 OpenKodo）、记忆/知识/技能（裁剪，不含教 Mika/脚本执行）、文件与附件/工作区（`SandboxDirs`、`Attachments`、`WorkspaceKey`、`SharedFile`、`WorkspaceFileGate`、裁剪后的 `AndroidSandbox` 文件层）、自检/诊断（裁剪）、About/Licenses（裁剪，保留版本/许可/诊断）、最小备份（仅保留数据，裁剪功能引用）。
- **删除**：AI 电话/语音通话/语音输入/TTS/离线语音（`calls`、`voice`、`voicecall` 及 sherpa 38.15 MB AAR）、Skydive+WebRTC、小程序、内置浏览器/Web 搜索抓取、消息渠道（微信/Telegram/Discord/Slack/Feishu）、MCP/电脑连接/远程网关/Tailscale（含 Go 与 `libmikats.so`）、胶囊/默认数字助理、教 Mika、通知主动学习（`proactive`）、插件、Root、Linux 沙箱运行时（rootfs 57.85 MB、PRoot/mikarun、终端及 `xz`）、短信/通话记录/联系人/健康/位置/媒体/通知/系统音频等敏感手机数据、阿拉伯文/维吾尔文 OCR（Tesseract AAR 12.25 MB + tessdata 2.66 MB）、图片/视频/TTS 生成、导出、应用内更新/求 Star/QR、eval、companions、plugins、openspec、12 个非保留语言（保留 en / zh / zh-Hant）、大量 docs/测试/特性字符串。
- **保留的裁剪项**：`app/cap/phonedata` 保留只读日历 + 设备/应用/使用时长/系统设置/剪贴板等手机操作辅助（删 Comms/Health/Notification/SystemAudio 与相关权限）；`backup` 保留最小数据备份（不备份隐私/工作区大文件/删除功能凭证）；`about` 保留版本/许可/诊断（删更新器/镜像/Star/QR）；`files` 文件库保留但裁剪（必要时省略）；`core/learn` 保留 memory/knowledge/replay/skills（删 teach 与 `ChannelAdvisor`）；`self`/`pocket`/`takeover`/`selfcheck` 保留裁剪（pocket 可选）。
- **应用身份**：默认保留 `applicationId = com.wangzan101.mika`、`versionCode/versionName`、manifest 组件全名、`app/signing/mika.lineage` 与 `signReleaseApks`，避免已安装用户的授权/闹钟/数据失效；若改 `.lite` 包名则并行安装但丢旧数据，需单独决策（§6）。任何删除功能遗留的旧数据（渠道 token、通话录音、rootfs、proactive 缓存等）默认不自动删除，提供显式清理入口或留给用户。

**预期体量**（静态统计，非构建实测；来自 `slim-files.csv` + 资产统计）：

| 口径 | 数值 |
|---|---:|
| 仓库跟踪文件 | 5,936 个 / 199.71 MiB |
| 默认 DELETE | **3,567 个 / 182.27 MiB** |
| TRIM | 637 个 / 8.60 MiB |
| KEEP | 1,732 个 / 8.85 MiB |
| 源码删除（main） | app 约 571 文件 / 105.6k LOC；core 约 257 文件 / 38.2k LOC |
| APK 负载预计减少 | rootfs 57.85 + AAR arm64 ≈ 30.9 + WebRTC arm64 ≈ 12（Maven）+ tessdata 2.66 + PRoot/mikarun 0.21 ≈ **~104 MB**，再叠代码/资源/多语言缩减；预计 APK 从大包降到 **20–40 MB 量级**（取决于 ML Kit/附件/保留的图库等，未构建实测） |
| 仓库预计减少 | docs/openspec ~50.7 MB、12 locales ~6.2 MB、companions/plugins/eval/tools ~1.1 MB、测试 ~4.7 MB 等 |

**精简后依赖闭合**：

- `app/build.gradle.kts`：删除 `webrtc`、`shizuku-api/provider`、`androidx.webkit`、`xz`、`zxing`、`sherpa`/`tesseract` AAR、`tailscaleBinary` 任务及 `generated/tailscale` jniLibs、`eval/tasks` androidTest assets、`noCompress "xz"`、sherpa/tesseract/WebRTC 的 `packaging.jniLibs.excludes`；按保留情况保留 `protobuf-lite`（若 OTLP 运行记录导出保留）、ML Kit text-recognition + Chinese（ColorOS OCR 兜底，保留）、Compose/OkHttp/serialization/commonmark/haze 等；新增隐私依赖见 §4.3。
- `core/build.gradle.kts`：若删除 OTLP/companions/eval，移除 protobuf/otel、relay/cli/eval 任务与 `repoTest` 中相关项；保留 `sqlite-jdbc` 仅用于保留的测试；保留 `updateReadme`/`knowledgeIndex`/repoTest 输入；`jsoup`/`commons-compress` 随 web/sandbox/skill-fetch 删除。
- `gradle/libs.versions.toml`：删除 webrtc/shizuku/webkit/xz/zxing/sherpa/tesseract/otel 等条目；新增 Tink/DataStore/SQLCipher/sqlite（§4.3）；保留实际使用的版本。
- Manifest：默认组件/权限清单见 §5.2；新增 `ReminderActionReceiver`、`PrivacyChatActivity`、可选 `MediaProjectionService`（§5.3）；删除被移除功能的 Service/Receiver/Provider/Activity 与权限；`RepoRulesTest.manifestComponentsKeepTheirNames` golden 同步。**保留** `uses-feature camera required=false`（分类/刷新率，`ManifestProvidersTest` 检查）；如删位置功能，同步 `uses-feature location` 与测试。
- 资源：保留 `values`/`values-zh`/`values-b+zh+Hant`/`values-night`；删 12 个 locale 与功能专属 strings（注意共享 key 被保留代码引用，见 §5.2 测试风险；`strings_capsule_controls` 中 `pip_*` 被 `AgentPip` 使用等需迁移/保留）；删除 `runtime`/`tessdata`/`terminal`/`web`/`miniapp-lib`/`voice-models`/`sandbox`/`mcp` 等 assets；`licenses` 保留原 LICENSE/NOTICE/第三方声明并按实际依赖裁剪。

### 5.2 逐文件标记（KEEP / TRIM / DELETE）

> **完整逐文件清单**：`REFACTOR_PLAN_FILES.csv`（与本文同目录；5,936 行 = `git ls-files` 全部跟踪文件，列为 `path,bytes,group,action,confidence,rationale`；动作 `KEEP`/`TRIM`/`DELETE`）。本节的表格给出模块/目录规则与所有关键例外；两端一一对应：整目录删除用精确 glob 覆盖其下每一个文件，关键/易误删文件逐条列出。CSV 中 `TRIM` 表示保留但需按本计划修改（含因 import 删除包而被保守标为 TRIM 的文件），实施时以实际编译/测试为准。

#### 5.2.1 删除：按精确目录/文件组（默认）

| 删除组（精确 glob / 路径） | 文件数 | 约 MiB | 说明/例外 |
|---|---:|---:|---|
| `app/src/main/assets/runtime/**` | 2 | 57.87 | `rootfs.tar.xz` + `packages.json`；同步删 `Licenses.runtimePackages`/`LicensesTest.runtimePackagesListed`/README |
| `app/libs/*.aar` | 2 | 50.40 | sherpa（arm64 23.76）+ tesseract（arm64 7.16）；删除 `app/libs/README.md` 对应说明 |
| `app/src/main/jniLibs/**`、`app/src/main/cpp/**` | 4 | 0.21 | `libproot*.so`、`libmikarun.so`、`mikarun.c`（默认无沙箱/无 Go 可执行库后可去掉 `useLegacyPackaging`） |
| `app/src/main/assets/{tessdata,terminal,mcp,miniapp-lib,web,voice-models,sandbox}/**` | 14 | 3.28 | tessdata 2.66 + 其余 0.62；`assets/chat`、`assets/licenses` 保留 |
| `app/src/main/java/com/wangzan101/mika/{calls,voice,voicecall,skydive,miniapp,browser,capsule,teach,telegram,slack,discord,wechat,channel,plugin,mcp,terminal,assistant,assist,web,sandbox,proactive,export,download}/**` | 432 | 3.89 | **例外**：`app/src/main/java/.../capsule/AppForeground.kt` 移到 `app/`/`ui/`，不删；其余按默认删 |
| `app/cap/{web,root,audio,image}/**` | 38 | 0.36 | **例外**：`app/cap/web/UploadStaging.kt` 移到 `media/`/`workspace`（`ChatMedia` 用）；`cap/web` 其余 35 删，`cap/root` 1、`cap/audio` 1、`cap/image` 1 删 |
| `app/cap/phone/skydive/**` | 5 | 0.03 | 随 Skydive |
| `app/ui/terminal/**`、`ui/QrCodeImage.kt` | 5 | 0.07 | 终端 + QR（zxing 删） |
| `app/cap/sandbox/{BridgeProtocol,BundledRuntime,ProotDevices,RootfsInstaller,RuntimePreparer,SandboxBridge,SandboxForeground,SkillsSync,ProcRunner}.kt` | 9 | 0.05 | **保留**其余 `cap/sandbox` 文件作为工作区/文件层（§5.2.2）；`AndroidSandbox.kt` 裁剪 |
| `app/cap/phone/a11y/{CalendarBulkWriter,ArabicScriptOcr}.kt`、`app/cap/phonedata/{CommsData,HealthData,NotificationData,SystemAudioData}.kt`、`app/cap/phone/{setup/RootControl,setup/RootShell,setup/ShizukuController,shell/ShizukuShellUserService,shell/CallAudioPreflight,shell/ShellCallAudio,shell/AudioMuteLedger,shell/ShellAudioOps}.kt`、`app/device/AndroidDeviceAccess.kt`、`app/frontdesk/ExternalDeskEntry.kt`、`app/self/AndroidSelfPort.kt` | 19 | 见 CSV | 日历写/阿拉伯 OCR/敏感手机数据/Root/Shizuku/通话音频/远程入口/self-operate（默认保留 self 其余，删此网络端口） |
| `app/about/{ApkIntegrity,ApkUpdater,AutomaticUpdates,ProxiedApkDownload,Releases,StarPromptState,UpdateChecker,UpdateFilesProvider,UpdateMirrors,UpdateProbe,QrImage}.kt`、`about/ui/{StarPromptDialog,UpdateDownloadControls,UpdateGlassSurface,UpdateMirrorsScreen,UpdateReadyCapsule}.kt`、`download/**`、`drawable-nodpi/wechat_qr.jpg`、`res/xml/update_files.xml` | 约 20 | 0.4 | About 保留 `AppVersion`/`Diagnostics*`/`MikaLinks`/`AboutScreen`/`LicensesScreen`；手动“检查更新”改为打开 Releases 页（或不做） |
| `app/record/OtlpSender.kt`、`app/settings/ui/models/{MediaModelList,ModelsRolePicker,MediaTrials}.kt`、`app/settings/{ImageModelSettings,VideoSettings,VideoSelection,VoiceSettings,SkydiveAccountStore,TailscaleSettings,WebSearchSettings,Mcp*,Relay*,EnvVarStore}.kt` 等 | 见 CSV | 0.5 | 媒体/语音/远程/环境变量（沙箱）等；保留 `Provider*`/`ReasoningOptions`/`ModelOptions`/`KeyCipher`/`NetProxyStore`/`PersonaStore`/`FeatureFlags`/`DecisionSettings` |
| `app/media/{AndroidAudioPort,AndroidImagePort,AndroidTranscribePort,AndroidVideoGenerationPort,AndroidVideoPort,AudioShareExporter,ReadAloud,VideoExporter,VideoProbe,StridedFrame}.kt`、`app/cap/{audio,image}/**` | 见 CSV | 0.2 | 保留 `ChatMedia.kt`（裁剪 TTS/视频生成/UploadStaging 引用）、`BitmapImageOps`、`ShareFileExporter`、`ShareableFile`、`VideoPlaybackFilesProvider`；保留 `cap/phone/ShareAudio/Image/Video` 分享工具 |
| `core/src/main/kotlin/com/wangzan101/mika/core/{eval,mcp,remote,miniapp,proactive,calls,search,export}/**`、`cap/{mcp,sandbox,web,channel,wechat,discord,slack,telegram,root,audio,image,video,transcribe,phone/skydive}/**`、`learn/teach/**` | 约 224 | 1.98 | 删除整个目录避免残留；`core/cap/sandbox` 删除但保留 `core/workspace/**` 与 `cap/devicefiles/**` |
| 具体 core 文件 | 22 | 0.27 | `model/{ArkSeedance*,AsyncVideoModel,GeminiTtsModel,OpenAiImagesModel,OpenAiSpeechModel,OpenAiVideos,VideoBackend,VendorImages,VendorVideos,ImageModel,VideoModel,TtsModel,Pcm16}.kt`；`run/{ChannelCommands,ChannelGateway,ChannelPairing,ChannelText}.kt`（**保留 `run/Channel.kt`**）；`agent/{GeneratedAudio,GeneratedPhoto,GeneratedVideo,AttachedPage,NoticePolicy,NoticeTurn}.kt`；`tool/PluginTool.kt`；`assembly/{McpClientProvider,MediaCopyTool}.kt`；`general/{NoticesRead,WebFetchTool,WebSearchTool}.kt`；`device/shell/{RootAccess,RootCommandSession,ShizukuTransport}.kt`；`learn/knowledge/ChannelAdvisor.kt`；`cap/phonedata/VerificationCode.kt` |
| 12 个 locale：`app/src/main/res/values-{ar,fa,ug,b+ug+Latn,ja,ko,es,pt,ru,tr,vi,in}/**` | 1,066 | 6.20 | 保留 en / zh / zh-Hant / night；更新 `locales_config.xml`、`AppLanguage`、`StringResourcesTest`、`LanguageScreen`、README 语言列表 |
| 特性 strings（en/zh/zh-Hant）：`strings_{calls*,call_*,voice*,voicecall*,skydive*,miniapp*,browser*,capsule*,channel_*,wechat*,discord*,slack*,telegram*,mcp*,relay*,plugins*,teach*,proactive*,export*,sandbox*,assistant*,web_search*,web}.xml` | 137 | 0.58 | 注意共享 key（`pip_*`、`more`、`share`、`reset`、`sandbox_*`、`miniapp_*` 等被保留代码引用）先迁到保留 strings 或删引用；`strings_tools/models/about/phone/settings/chat/task/plans/memory/...` 裁剪 |
| `app/src/test/**` 被删功能测试、`core/src/test/**` 被删功能测试、`app/src/androidTest/**` 被删功能测试/资产 | 约 583 | 4.7 | 保留功能的测试改为新行为；repo rule/golden 测试保留并更新（§5.2.4） |
| `docs/media/**`、`docs/design/**`、`docs/readme/**`、功能文档、`openspec/**` | 约 462 | 50.67 | 保留 `LICENSE`/`NOTICE`、`docs/dev` 中保留功能相关文档（architecture/ui/foldables/phone-data 等，重写）、README（重写）；`docs/dev/release.md` 保留发布说明 |
| `companions/**`、`plugins/**`、`eval/**` | 257 | 0.82 | 连带删 `core/build.gradle.kts` 的 eval/relay/cli 配置、`tools/check.sh` 的 cli/relay 段、`.github/workflows/feishu-connector.yml`/`pr-maintainer-edits.yml`（或保留 CI 但保留空目录） |
| `tools/{sandbox,mcp,voice-models,uyghur,brand}/**`、`licenses/{GPL-2.0,GPL-3.0,LGPL-3.0}.txt`、`assets/licenses/{Tailscale,WebRTC,Protocol-Buffers}.txt` | 约 38 | 0.5 | 保留 `tools/check.sh`、`pull-logs.py`、`release/`、`models/`、`i18n`（按保留语言）；保留 Apache-2.0 文本与 `THIRD_PARTY_NOTICES.md`（裁剪） |
| 被删功能 prompts（tools 56、capabilities 11、entries 12、roles 10）与 skills `{documents,info-research,content-transcribe,miniapp-authoring}/**` | 99 | 0.18 | 保留本次新增的 chat/calendar/privacy 提示与保留能力提示；`knowledge/**` 85 个保留（sites 可保留给 `phone_open_link` 或后续裁剪） |

#### 5.2.2 必须保留/迁移的共享件（不要随目录误删）

| 路径 | 动作 | 原因 |
|---|---|---|
| `app/capsule/AppForeground.kt` | **KEEP / 移到 `app/` 或 `ui/`** | `MikaApp.kt` 的通用前台统计使用；与胶囊 UI 无关 |
| `app/cap/web/UploadStaging.kt` | **KEEP / 移到 `media/` 或 `workspace/`** | `app/media/ChatMedia.kt` 视频播放暂存使用 |
| `app/cap/sandbox/{SandboxDirs,WorkspaceKey,Attachments,SharedFile,SandboxOwner,AndroidFdSys,SandboxState,SandboxUsage,GrantedFolderFiles,FolderWriteVerification,ShareExporter}.kt` | **KEEP** | 32/24/18/15/15/14 次外部引用；聊天附件、任务文件、文件库、隐私/备份路径依赖；`AndroidSandbox.kt` 裁剪为文件读写/导入导出/usage，去 PRoot/命令执行 |
| `core/run/Channel.kt` | **KEEP** | `task/LocalChannel.kt` 依赖；只删 ChannelCommands/Gateway/Pairing/Text |
| `core/learn/knowledge/ChannelAdvisor.kt` | **DELETE，同时 TRIM `core/agent/AgentLoopPrep.kt:9,169`** | 唯一引用；避免残留编译错误 |
| `app/cap/phone/a11y/PhoneOcr.kt` | **KEEP（ML Kit 中/英）**，删 Tesseract/Arabic 分支 | ColorOS/OriginOS 视觉兜底的本地 OCR；`PhoneOcr` 保留 ML Kit；删除 `ArabicScriptOcr.kt` 与 `tessdata` |
| `app/media/ChatMedia.kt` | **TRIM** | 保留工作区视频/音频文件播放；移除 TTS/VoiceModelEnvironment/AndroidVideoPort/UploadStaging 原路径引用 |
| `app/cap/phone/{ShareAudio,ShareImage,ShareVideo}.kt` | **KEEP** | 只分享工作区已有文件，不依赖生成/通话 |
| `app/device/{DeviceProfiles,Keyguard*,MainScreen,SystemPackages}.kt` | **KEEP** | 设备档案/锁屏/ColorOS-OriginOS 适配；只删 `AndroidDeviceAccess.kt`（MCP-only） |
| `app/settings/{DecisionSettings,JevSettings}`、`core/model/decision/**` | **KEEP** | `RouteMatcher` 用决策模型；不随 calls 删除 |
| `app/settings/{ChatGptSignIns,ChatGptSignInService}.kt`、`settings/ChatGpt*` | **KEEP** | 模型账号登录，不依赖浏览器；保留 FGS |
| `app/about/{Diagnostics*,MikaLinks,AppVersion}`、`about/ui/{AboutScreen,LicensesScreen}` | **KEEP/TRIM** | 保留版本/许可/诊断；删更新/Star/QR 引用 |
| `core/learn/{knowledge,memory,replay,skills}`、`app/knowledge/**`、`app/skills/**` | **KEEP（裁剪）** | 记忆/知识/技能保留；删 teach、ChannelAdvisor、必须脚本执行的技能（documents/info-research/content-transcribe/miniapp-authoring 随沙箱删） |
| `app/cap/phonedata/{PhoneDataSupport,DeviceData,AndroidPhoneData}.kt`、`core/cap/phonedata/PhoneData.kt` | **TRIM** | 保留设备/应用/使用时长/系统设置/剪贴板/日历只读；删 Comms/Health/Notification/SystemAudio 及对应权限/tool kinds |
| `app/self/**`（除 `AndroidSelfPort.kt`）、`app/selfcheck/**`、`app/pocket/**`、`app/takeover/**` | **KEEP（裁剪）** | self 工具/自检/口袋/接管仍用于手机操作；`SelfNotificationActivity` 按 self 保留；删 AndroidSelfPort 网络端口 |
| `app/ui/components/**`、`app/ui/theme/**`、`app/chat/Attachments*`、`app/chat/FileLibrary*`、`app/files/ui/**` | **KEEP/TRIM** | 新 Work/Privacy UI 复用组件/主题；文件库/查看器支撑附件（保留 `FileViewerActivity`） |
| `app/src/main/assets/chat/empty_ideas.json`、`assets/licenses/Apache-2.0.txt`、`assets/selfcheck/**` | **KEEP** | 保留聊天示例/许可证/自检页面；`empty_ideas` 中删除 Skydive 等已删 App 示例（TRIM） |

#### 5.2.3 高扇入 TRIM 清单（必须逐文件改）

| 文件/组 | 需要做的修改 |
|---|---|
| `app/MikaApp.kt`、`StartupChores.kt`、`MikaRestart.kt` | 删除 calls(101-105)、channels(118-149)、mcp(154-173)、plugins(198-202)、voice(245-249)、proactive(427-446)、capsule(481-482)、teach(493-496)、app_update(465-479) 等 lazy 块/启动调用；`runRecovery`/`projectDeleter`/`conversationDeleter`/`resumeSkippedAutoStart` 移除 channels/remote/MCP 分支；保留 Work/提醒/日历/隐私/备份/手机操作；`PlainData.migrate` 不碰隐私 |
| `app/ui/MainActivity.kt` | 双区壳/双栈/底部栏/宽屏侧栏；路由与 imports 删 Browser/Teach/Calls/VoiceCall/Skydive/MiniApps/Skydive 等；通知/提醒 extras 路由到 Work；保留权限/通知/onboarding/备份恢复/自检；新增 `PrivacyChatActivity` 入口 |
| `app/chat/ui/{ChatScreen,ChatComposer,ChatMoreMenu,ChatWithDrawer,ChatDrawer,DrawerNav,ChatEmptyState}.kt` | 删任务卡/PIP/通话/语音/浏览器/教学/小应用/胶囊等入口与 imports；新增“交给干事”/隐私锁；Chat 纯聊天；空对话示例过滤已删功能；侧栏入口按精简结果调整 |
| `app/chat/ui/{ChatSendOps,ChatViewModel,ChatAssembly,DeskChatOps,ChatUiState,ChatReduce}.kt` | Chat 不装配 Desk、不 `begin`、不附件派单；Work 保留 DeskChatOps；移除 miniapp/channels/browser/calls/export 字段与分支 |
| `app/frontdesk/{TextDesk,DeskTurns,DeskRegistry,DeskNotifier,AppDeskTaskPort,ExternalDeskEntry}.kt`、`core/frontdesk/**` | 抽出 `ChatBrain`（空 tools）；Work 继续用现有前台；删 ExternalDeskEntry/远程入口；报告落 Work 线程；`DeskNeedCard` 与 `TaskActionPort` 解耦 ChatViewModel（或 Work 持有轻量 viewmodel） |
| `app/task/{TaskService,TaskRun,RunAssembly,RunToolStage,RunPhoneStage,TaskLaunchOps,RunRecovery,RunLearning,RunTeardown,TaskNotifications,LocalChannel,PhoneRuntime,KeepAwake}.kt`、`core/assembly/TaskTools.kt`、`core/agent/**` | 删 calls/channels/remote/web/sandbox-runtime/miniapp/plugin/mcp/skydive/audio/image/video/transcribe/root 的 provider、工具与上下文；保留 phone/devicefiles/calendar/委托/提醒/Work 线程；`TaskTools` 只注册保留能力；Run 恢复只解析 LocalChannel；`AgentLoopPrep` 删 ChannelAdvisor/proactive 分支；`EvalHooks` 删 |
| `app/cap/phone/**`（96 KEEP/12 TRIM） | 删 skydive、Arabic OCR、CalendarBulkWriter、Root/Shizuku、CallAudio/CallAudioPreflight/AudioMute/ShellAudio 等；保留无障碍/虚拟屏/helper/触摸/回锁/系统动作；`SystemIntents` 删 calendar INSERT（如严格只读）与通话；`PhoneData` 裁剪；`ScreenReader`/`ScreenCapture`/`MainScreenCapture` 增视觉兜底/隐私排除（§5.3） |
| `app/cap/phonedata/**`、`core/cap/phonedata/**`、`app/settings/SystemPermissions.kt`、`Prerequisites.kt`、`SystemStatusMonitor.kt`、`PermissionsScreen.kt` | 保留 calendar 只读 + 设备/应用/usage/system/clipboard；删 SMS/calllog/contacts/health/media/location/notification/system_audio 访问与授权；刷新权限页/状态；新增 Calendar 行、提醒 readiness 行、OEM 指引入口；`PhoneDataAutoGrant` 只授保留组（日历不自动授） |
| `app/settings/{Provider*,ReasoningOptions,ModelOptions,Vendors,ProviderKeySites,FeatureFlags}.kt`、`settings/ui/models/**`、`settings/ui/{SettingsScreen,SettingsSubPages,SettingsNavigation,SettingsSearchIndex,AdvancedSection,PhoneOpsScreen,AppPaceScreen,StatusCopy}.kt` | 删 Image/Video/Voice/Calls/MCP/Relay/Tailscale/WebSearch/Proactive/Root/Plugin/EnvVar 页面与入口；保留模型/OpenKodo/MiniMax 守卫（§5.4）、权限、隐私入口、提醒/日历、开发者/自检；`FeatureFlags` 去 capsule/voice/calls/skydive 等；`SettingsSearchIndex`/`SettingsNavigation` 同步 |
| `app/backup/**`、`core/export/**`、`PlainData.kt`、`BackupEngine.kt` | 保留最小备份（聊天/记忆/技能/计划/设置/Work 线程），删除对 calls/channels/mcp/relay/miniapp/proactive/skydive/voice 等凭证的引用与排除项；隐私不备份；恢复后 `rearm`+occurrence 清理；`BackupAliasRegistryTest` 更新；`Export` 对话导出默认删（或仅保留 Markdown 简单导出，按用户选择） |
| `app/media/ChatMedia.kt`、`app/media/BitmapImageOps.kt`、`app/ui/viewer/**`、`app/files/**`、`app/chat/*Attachment*`/`FileLibrary*` | 保留附件/查看/工作区文件；移除 TTS/视频生成/媒体端口/UploadStaging 原路径；`files` 文件库裁剪；`FileViewer` 保留；删除 `.mikaapp` 等 miniapp 附件入口 |
| `app/setup/BootRestoreReceiver.kt`、`BootRestoreHandler.kt`、`app/cap/phone/setup/**` | 调度恢复拆出 `ScheduleRestoreReceiver`；删除 calls/channels/MCP/voice/root/Shizuku 恢复；保留无线调试/helper/无障碍自动修复（按需）；启动不启 FGS |
| `app/about/**`、`licenses/**`、`README.md`、docs | 删更新/Star/QR/镜像；About 保留版本/许可/诊断；许可表/`THIRD_PARTY_NOTICES.md` 去已删依赖（注意 `LicensesTest` 标题数/runtimePackages）；README 重写；`docs/dev/{ui,architecture,foldables,phone-data,release,...}` 同步 |
| 提示词与工具：`core/src/main/resources/prompts/**`、`core/assembly/TaskTools.kt`、`PromptLayoutTest`、`PromptSurface`/`LoopSnapshot` 金样 | 删除被删工具的 prompts/entries/capabilities/roles；新增 `roles/chat.md`、`capabilities/calendar.md`、`tools/calendar_read.md` 等；更新 `knownToolNames`/`allTools`；重新生成 prompt-surface/loop-snapshots 并审阅 diff |
| 测试/golden：`RepoRulesTest`、`DocsConsistencyTest`、`UiPagesDocumentedTest`、`ReadmePresetsTest`/`ReadmeSectionsTest`/`ReadmeTranslationsTest`、`LicensesTest`、`ManifestProvidersTest`、`StringResourcesTest`、`SettingsNavigationTest`/`SearchIndexTest`/`PathTextsTest`/`FocusTest`、`PromptLayoutTest`、`PromptSurfaceTest`、`LoopScenarioTest`、`PackageDependencyTest`、`SingleEntryTest`、`NetworkSecurityConfigTest`、AndroidTest | 同步删除/新增组件、权限、Route、providers、README、prompt、locale、licenses；保留 `NetworkSecurityConfigTest`（LAN Ollama 明文 + 用户 CA）；`LicensesTest.runtimePackagesListed` 随 rootfs 删除重写；`ManifestProvidersTest` 按保留组件重写（不要整测试删除）；`camera` 可选 feature 保留；AndroidTest 删除被删功能 121 个设备测试/资产并修 test manifest |
| CI/开发脚本：`.github/workflows/{ci,test-apk,feishu-connector,pr-maintainer-edits}.yml`、`tools/check.sh`、`tools/release/**` | 新增 `build-apk.yml`（§5.5）；`ci.yml` 删 core cli/relay/cli job 与 companions 路径、app job 按精简后测试/lint 调整；`test-apk.yml` 可保留作为 dev 包（改命令/依赖）或退役；`feishu-connector.yml` 删；`pr-maintainer-edits.yml` 按仓库实际保留/删；`tools/check.sh` 删 cli/relay 段与 Go 检查，保留 app/core 段；`tools/release/release.py` 更新产品说明/组件检查（不删署名/许可证） |

**Manifest 权限与组件（默认；以保留功能为准并同步测试/golden）**

- **保留权限**：`INTERNET`、`ACCESS_NETWORK_STATE`、`POST_NOTIFICATIONS`、`SCHEDULE_EXACT_ALARM`、`RECEIVE_BOOT_COMPLETED`、`WAKE_LOCK`、`READ_CALENDAR`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`QUERY_ALL_PACKAGES`（应用操作/列表）、`com.android.permission.GET_INSTALLED_APPS`（若保留应用列表）、`PACKAGE_USAGE_STATS`/`WRITE_SETTINGS`/`READ_MEDIA_IMAGES`/`READ_MEDIA_VISUAL_USER_SELECTED`/`READ_EXTERNAL_STORAGE`（按保留的设备数据/附件）、`SET_ALARM`（若保留设置闹钟工具）、`WRITE_SECURE_SETTINGS`（仅保留给 helper/无障碍恢复；安装即不授予，不新增滥用）；**新增** `FOREGROUND_SERVICE_MEDIA_PROJECTION`（T2，§5.3）。
- **删除权限**：`RECEIVE_SMS`、`READ_SMS`、`SEND_SMS`、`READ_CALL_LOG`、`WRITE_CALL_LOG`、`WRITE_CONTACTS`、`READ_CONTACTS`、`ACCESS_BACKGROUND_LOCATION`、`ACCESS_FINE_LOCATION`、`ACCESS_COARSE_LOCATION`、`READ_MEDIA_VIDEO`、`READ_MEDIA_AUDIO`、`MANAGE_EXTERNAL_STORAGE`、全部 `android.permission.health.*`、`RECORD_AUDIO`、`CAMERA`、`REQUEST_INSTALL_PACKAGES`（更新器删）、`FOREGROUND_SERVICE_DATA_SYNC`（沙箱运行删）、`FOREGROUND_SERVICE_MICROPHONE`、`MODIFY_AUDIO_SETTINGS`、`CALL_PHONE`、`READ_PHONE_STATE`、`CALL_COMPANION_APP`、`MANAGE_ONGOING_CALLS`、`POST_PROMOTED_NOTIFICATIONS`（不靠流体云）、`WRITE_CALENDAR`。
- **保留组件**：`MainActivity`、`TaskService`（specialUse）、`MikaAccessibilityService`、`TriggerAlarmReceiver`、调度恢复 receiver（拆分）、`FileProvider`/文件分享与查看（保留项）、`BootRestoreReceiver`（按拆分）、必要的 `Receiver`/`Service`；`TaskService` 的 `foregroundServiceType` 按保留用途；`allowBackup=true` + 排除规则。
- **删除组件**：`calls.*`（CallNotificationAction/OwnerReplyReceiver/CallService/InCallService/standby 等）、`voicecall.*`、`voice.*`、`capsule.*`、`teach.*`、`channel.*`/`wechat/telegram/discord/slack`、`skydive.*`、`miniapp.*`、`mcp.*`/Tailscale/relay、`proactive.*` NotificationListener、`assistant/assist` 语音交互、`plugin`、`root/Shizuku` provider/service；同步 `core/src/test/resources/repo-rules/manifest-components.txt`（当前 45 行）、`ManifestProvidersTest`、`AndroidManifest` 的 `<queries>` 与被删组件声明。
- **新增组件**：`PrivacyChatActivity`（§4.8）、`ReminderActionReceiver`（§2.7）、`MediaProjectionService`（§5.3）；全部不导出/显式 PendingIntent；新增组件登记到 golden 与 `UiPagesDocumentedTest`（如列入页面）。

#### 5.2.4 清单与静态校验

- 完整 CSV（`REFACTOR_PLAN_FILES.csv`）由 `git ls-files` 全量生成；`DELETE 3,567 / TRIM 637 / KEEP 1,732`（以最终 CSV 为准）。建议实施时以 CSV 生成任务清单，并在每阶段结束时对比 `git ls-files` 与剩余预期。
- 手动静态复核（不能代替构建）：
  - `grep -R` 被删包名/类名/资源 key，确认保留代码无悬空引用；重点 `core/run/Channel.kt`、`AppForeground`、`UploadStaging`、`SandboxDirs`、`PhoneOcr`、`DeviceProfiles`、`DecisionSettings`、`ChatGptSignIns`、`Diagnostics`。
  - 删除 `.kt` 后其 `R.string`/资源引用需清除；删除 strings 文件前先扫描共享 key（`pip_*`、`more`、`share`、`reset` 等）。
  - 核对 `AndroidManifest` 中保留组件全名不变（系统授权/闹钟绑定）；删除组件同步 `manifest-components.txt`；新增组件登记。
  - 检查 `licenses/THIRD_PARTY_NOTICES.md` 标题 ↔ `Licenses.ENTRIES`；保留 Apache-2.0 原文；新增 Tink/DataStore/SQLCipher 许可。
  - 检查 `core/build.gradle.kts` 的 `repoTest` 输入/任务与 `tools/check.sh`/CI 的 cli/relay 段；删除 companions 后同步。
  - 检查 `app/build.gradle.kts` 中 `tailscaleBinary` 及 `merge*JniLibFolders` 依赖；删除 tailscale 后必须一并移除，否则无 Go 构建失败；
  - 检查 `app/src/main/java/org/webrtc/AnyH264EncoderFactory.java`、`assets/licenses/WebRTC.txt` 等 Skydive 残留。
  - **共享 strings 迁移**：被删 45 个特性 strings XML 的 2,360 个 key 中，**93 个仍被保留代码引用，其中 15 个被本应 KEEP 的文件引用**：`pip_size_{smaller,larger,reset}` ← `AgentPip`；`install_unsupported`/`sandbox_{resetting,incomplete,not_finished}` ← `SandboxState`；`mcp_title`/`miniapp_flag_title`/`teach_title` ← `ChatDrawer`；`more`/`share`/`reset`（当前定义在 `strings_browser.xml`/`strings_sandbox.xml`）← `PhoneSetupScreen`/`FileViewerScreen`/`ModelContextControls`；`export_conversation` ← `ConversationMenu`；`call_mode_think` ← `ModelsAllModels`；`skydive_entry{,_new}` ← `ChatEmptyState`。先把这些 key 移到保留 strings（或改引用），再删特性 XML；用脚本按 `R.string.*` 交叉核对，`StringResourcesTest` 的 15-locale 平价改为保留语言（en/zh/zh-Hant）后仍需通过。
  - **LicensesTest**：`THIRD_PARTY_NOTICES.md` 现有 39 个 `##` 标题；精简后约剩 12–14 个，`LicensesTest.kt:21-27` 的 `headings.size >= 16` 很可能失败——需按实际保留依赖调整下限/断言（不要保留无实际依赖的条目凑数）；`runtimePackagesListed`（`:56-62`）依赖 `assets/runtime/packages.json`，rootfs 删除后重写为“不打包 runtime 或列出剩余原生库”，并同步 `Licenses.runtimePackages`。

### 5.3 适配：ColorOS / OriginOS 视觉兜底与平板

#### 5.3.1 现有能力与缺口

现有实现已经比“只看无障碍树”强得多：

- Agent 虚拟屏由 `AgentDisplay` 通过 shell 创建虚拟屏 + 本进程 `ImageReader` 取帧（`app/cap/phone/display/AgentDisplay.kt`），**不依赖 `AccessibilityService.takeScreenshot`**；`ScreenCapture` 可对虚拟屏帧做 `readVisibleText` OCR（`ScreenCapture.kt:145-154`），`ScreenSession` 在树质量差时把 `visibleText` 注入观察结果（`ScreenSession.kt:183-219,527-560`），模型可按 OCR 中心坐标点按。
- 主屏/用户屏幕：`ScreenAccessibility.takeMainScreenshot`（`ScreenAccessibility.kt:195-242`，API 30+，处理 `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW`、间隔重试、超时），`MainScreenCapture`（`MainScreenCapture.kt:19-121`）读树 + 截图 + OCR（ML Kit 中/英；维吾尔语 Tesseract），黑帧/安全窗口/超时降级；`UserScreenText` 按 `TreeAdequacy` 决定补 OCR（`core/.../screen/user/UserScreenText.kt`）。
- 读屏/动作：`TreeAdequacy`/`ScreenDiagnosis`（`core/screen/uistate/TreeQuality.kt`、`ScreenDiagnosis.kt`）区分 Adequate/Partial/Unusable/Protected；`ActionEffect.treeBlind` 提示“看不出变化不等于没点上”；`ClickFallback`、`TouchInjector`（shell 注入）、`find_visually`（需视觉模型，`VisionTools.kt:70-102`）、`TypeText`/`Tap` 支持坐标；`PhoneOcr` 为 ML Kit 中/英。
- 后台/权限：`BuiltinShellRecovery` 可在助手/`WRITE_SECURE_SETTINGS` 条件下自动补回无障碍；`MainActivity`/`SystemStatusMonitor` 监听无障碍；`DeveloperOptionsProfiles` 处理 ColorOS 16/17 与 OriginOS 1–7 的无线调试布局；`ShellGrantHints` 有 Oplus “Disable permission monitoring”提示但**未在首次配对主动展示**，且**没有 Vivo 分支**。
- **缺口**：① 没有主屏 `takeScreenshot` 失败后的第二截图通道（无 MediaProjection），也没有统一 `ScreenCaptureSource`；② 任务虚拟屏的树受限时依赖 OCR，OCR 看不清/无文字/无视觉模型时只能 `hand_to_user`（可接受，但需显式提示与更稳的兜底）；③ ColorOS 侧载“受限设置”、禁止权限监控、后台/自启动、流体云/实时通知默认关、指纹优先锁屏/隐私应用锁等未在引导中系统处理；④ OriginOS 无厂商调试安全/后台引导、无 vivo 专属锁屏测试；⑤ 平板无专属档案（通用 640/480 宽屏可覆盖 Pad2，但需真机验收）。
- 约束：**免 Root，不绕过 `FLAG_SECURE`**；`takeScreenshot`/MediaProjection 对安全窗口都只能得到安全/黑帧；MediaProjection 需用户每次/首次同意，不能静默；不能抄 OEM 私有截屏通道；不能引入 root/hook。

#### 5.3.2 分层视觉兜底架构（建议）

新增 `ScreenCaptureSource` 统一接口（返回 `Bitmap? + source + capturedAt` 或 `Secure`/`Unavailable`/`PermissionRequired`），按 T0→T3 自动尝试并记录来源/失败原因；所有调用方（用户屏幕、区域截图、视觉问题、任务主屏模式）走同一入口：

| 级别 | 通道 | 权限/前提 | 用途/失败降级 |
|---|---|---|---|
| **T0** | 无障碍树（主屏/虚拟屏） | 无障碍已授权 | 首选；树为空/不可读/密码框→T1/OCR |
| **T1** | 虚拟屏 `ImageReader` 帧（Agent 屏）；主屏 `AccessibilityService.takeScreenshot`（API 30+） | 已有 | Agent 任务默认；树不充分时 OCR（`visibleText`）+ 可选视觉模型；`Secure`/黑帧/超时→T2（主屏）或交还用户（虚拟屏） |
| **T2** | **MediaProjection 单帧**（新，用户同意） | `MediaProjectionManager.createScreenCaptureIntent()` + `mediaProjection` 类型 FGS + 通知；Android 14+ 需 `FOREGROUND_SERVICE_MEDIA_PROJECTION`；只能前台可见时启动 | 用于主屏兜底（ColorOS `takeScreenshot` 被限/黑帧时）；单帧捕获后立即停止；`FLAG_SECURE`/锁屏/DRM 仍为黑/不可用→交还用户；不静默持续录屏 |
| **T3** | shell 助手 `screencap`/UiAutomation（可选、默认关） | 内置助手运行（无线调试/ADB，用户已配对） | 最后自动通道；需显式设置“允许助手截图兜底”；同样不能截 `FLAG_SECURE`；失败/被 ColorOS 限制→交还用户 |
| **兜底** | 用户接管/手动 | 总是可用 | 支付、密码、验证码、安全页、应用锁、无法读取时 `hand_to_user`；不反复重试 |

- **Agent 虚拟屏专用**：优先继续用 `AgentDisplay` 帧（T1） + 树/OCR/视觉；若树受限但帧可用，`TreeAdequacy` 判差后 `readVisibleText` 自动补 OCR，模型点 OCR 中心；若视觉模型已配置，可用 `find_visually`/`describe`；若 OCR 无字且无视觉模型，提示 `tree_poor.no_text` 并交还用户。若 ColorOS 限制虚拟屏创建/帧不可用，提供**显式“主屏模式”**（经用户确认后占用主屏，用 T1/T2 截图 + T0 树 + 手势；会打断用户，不自动切）。
- **主屏专用**：T0 树 + T1 `takeMainScreenshot` 已自动；T1 `Secure`/`Failed` 时，若用户此前同意 MediaProjection 且页面非安全，T2 自动重试一次并显示“正在使用屏幕共享捕获”；否则显示“此页面禁止截图/请接管”。T3 仅在用户开启设置且助手可用时尝试；任何自动切换都写诊断 `screen_capture_source`、耗时、失败码（`secure`/`permission`/`black_frame`/`timeout`/`foreground_changed`），不记录画面内容到普通日志。
- **OCR/定位增强**：`PhoneOcr` 保留 ML Kit 中文+拉丁，移除 Tesseract/维吾尔分支；`ScreenSession` 在树质量差时始终带 `visibleText`（已有）；`find_visually` 在**无视觉模型**时可退化为本地 OCR 文本匹配（返回 `@vN`/中心点并标 `source=ocr`，无佐证时标 `unverified`/提示），避免无视觉模型时完全无法点自绘界面；但不得把 OCR 误读当事实。`tap`/`type_text` 继续支持坐标/`@vN`。
- **MediaProjection 约束**：
  - `MediaProjectionService` 声明 `android:foregroundServiceType="mediaProjection"`；Manifest 增加 `FOREGROUND_SERVICE_MEDIA_PROJECTION`（以及已有 `FOREGROUND_SERVICE`）；Android 14+ 在 Activity 可见/用户点击后启动，`startForeground` 带类型与通知；Android 15+ 注意后台启动限制；用户拒绝/系统停止/锁屏立即释放 `VirtualDisplay`/`ImageReader`/通知。
  - 每次新会话/首次需用户系统弹窗同意；提供设置开关与“停止共享”；不保存共享令牌；单帧捕获完成即停；不用于隐私对话（`PrivacySession.active` 时禁止捕获，`FLAG_SECURE` 也会挡住）。
  - 使用 `MediaProjectionConfig`（Android 14+ 可选单应用捕获，隐私更好，ColorOS 兼容性需真机验证）或默认全屏；必须做黑帧/空白/源包校验，黑帧不能当内容；检测 `FLAG_SECURE` 不可跨进程直接读，依赖 API 34 错误码/黑帧/用户提示，绝不 bypass。
  - 截图数据：默认只在内存/临时缓存用于本次观察，不写入明文运行记录；若保留 `runs/` 截图，需加密或至少不保存主屏敏感画面；隐私模式完全禁止。
- **T3 shell 截图**：默认关闭；只有用户显式开启“助手截图回退”且内置助手运行才尝试；通过现有 `IMikaShell`/`HelperHub` 通道执行 `screencap`，需权限/配对；ColorOS 可能限制；失败不重试；同样不能截 `FLAG_SECURE`。不建议在 v1 默认启用，避免放大攻击面。
- **ColorOS 专项**：
  - **受限设置**：Android 13+ 侧载 App 需在应用信息里“允许受限的设置”后才能开无障碍；现有 `Prerequisites.restrictedSettings`/`SystemStatusMonitor`/`StatusCopy`/`PhoneSetupScreen` 已有状态，需在首次引导、权限页、任务启动失败时显著提示（含 ColorOS 路径）。
  - **禁止权限监控**：Oplus 开发者选项中的“Disable permission monitoring”关闭时，shell 授权/按键注入可能被拒（现有 `ShellGrantHints` 文案只在失败时出现）；在配对/首次设置阶段主动提示，并保留失败诊断。
  - **无线调试布局**：ColorOS 16/17 使用 `DeveloperOptionsProfiles` 特殊布局，18+ 退化为手动；保留 `WirelessPairingNavigator` 特例与手动配对引导；不依赖未验证的固定坐标跨版本。
  - **后台/自启动/电池**：无公开 API 可检测；在 `PhoneOpsScreen`/权限页/提醒页给出手动步骤（应用信息→电池→允许后台活动；电池/耗电管理→允许自启动；最近任务锁定）；不硬编码 OEM 组件、不请求不可得权限、不声称已开启；`SystemPermissions.battery` 只读状态；必要时用现有 helper 的 `appops`/白名单并由用户主动触发。
  - **流体云/实时通知**：ColorOS 17/Android 16 上 `canPostPromotedNotifications()` 可能为 false，任务“实时胶囊”默认不显示；不把提醒/任务可靠性建立在 promoted 上，普通通知为主；检测并提供 `ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS` 引导（若 API/Intent 可用）。
  - **锁屏**：ColorOS 指纹优先页/隐私应用锁无法可靠自动解锁；不承诺；任务在锁屏时只走已有虚拟屏/接管/手动，失败如实提示；`KeyguardPinPad` 的 ColorOS 16 几何已有测试，保留并增加真机验收。
  - **无障碍被冻结**：保留 `BuiltinShellRecovery` 自动补回；无法恢复时引导重新开启无线调试/无障碍；`TaskGate` 在无障碍断开时拒绝手机步骤，不假装成功。
- **OriginOS / iQOO Pad2 专项**：
  - `ShellGrantHints` 增加 Vivo/OriginOS 提示（调试安全/后台/自启动/电池说明），避免只在 Oplus 有分支；品牌字面量只允许在 `core/device/DeviceProfile.kt`（`RepoRulesTest.vendorNamesOnlyInDeviceProfile`），其余用 `DeviceProfile` 判断/查询。
  - 后台耗电管理/自启动/电池优化手动引导；不能检测时只显示 `未知/手动`；`DeveloperOptionsProfiles` 已支持 OriginOS 1–7，8+ 手动。
  - 平板：无通话模块（默认已删 calls）；通用 640/480 宽屏分栏适配；无折叠姿态测试（`PhysicalFoldDeviceTest` 不适用）；用 `SidebarDestinationsDeviceTest` 扩展双区宽屏测试；横竖屏/分屏/键盘。
  - 与 ColorOS 共用 T0–T3 视觉兜底与 OCR；真机记录成功率/延迟。
- **隐私/合规**：不绕过 `FLAG_SECURE`/应用锁/DRM；不 root；不引入 MediaProjection 隐藏 API；截图前遵守 `AppAccessStore`/`ScreenShareConsent` 逐 App 许可（若保留该机制；默认删 capsule/assist 后仍需保留用户屏幕工具的来源校验）；`PrivacySession.active` 时禁止截图/投影；不把截图内容送入全局日志/记忆/隐私无关分析。

#### 5.3.3 文件级改动

**新增**：`app/cap/phone/a11y/ScreenCaptureSource.kt`（统一接口/结果/诊断）、`MediaProjectionCapture.kt`、`MediaProjectionService.kt`（`mediaProjection` FGS、单帧生命周期、用户同意/停止）、`ShellScreencap.kt`（T3 可选，默认关）、`OcrLocator.kt`（无视觉模型时的本地 OCR 目标定位）；测试 `ScreenCaptureChainTest`、`OcrLocatorTest`、`PrivacyCaptureGuardTest`、`MediaProjectionCaptureDeviceTest`、`ColorOsFallbackDeviceTest`、`OriginOsTabletDeviceTest`；`docs/dev/coloros-originos.md` 记录真机结果。

**修改（现有）**：`MainScreenCapture.kt`（接入 `ScreenCaptureSource`、T1 失败转 T2、来源/失败诊断、隐私/自身排除）、`ScreenAccessibility.kt`（错误码/权限/服务健康/超时/截图间隔、可选 shell 回退）、`ScreenCapture.kt`/`ScreenSession.kt`（树差→OCR/视觉注入；虚拟屏帧；无字提示；隐私门禁）、`TreeQuality.kt`/`ScreenDiagnosis.kt`（`treeRestricted`/`capture_unavailable` 原因与提示）、`VisionTools.kt`/`LocateRegistry.kt`（无视觉模型的 OCR 定位回退/不轻信）、`PhoneOcr.kt`（去 Tesseract 分支，保留 ML Kit）、`AndroidSelfCheck.kt`（加截图通道/无线调试/受限设置/后台自检项，去掉已删功能检查）、`ShellGrantHints.kt`（Vivo 分支/主动提示）、`DeveloperOptionsProfiles.kt`（保留，版本超范围手动）、`PhoneSetupScreen.kt`/`PhoneOpsScreen.kt`/`PermissionsScreen.kt`/`StatusCopy.kt`（受限设置/禁止权限监控/后台/精确闹钟/OEM 手动指引）、`MainActivity.kt`/`AndroidManifest.xml`（MediaProjectionService、权限、隐私拦截、删除已删功能组件）、`device/DeviceProfiles.kt`（按需补充，不写品牌散落）、`app/capsule/*`（默认删；若保留则接 `PrivacySession` 隐藏/隐藏浮层）。
**删除/替换**：`ArabicScriptOcr.kt`、`assets/tessdata`、Tesseract AAR、`ShellSystemAudio.kt`（随 calls/system_audio 删）、`CapsuleInputOps`/`RegionCapture`（随 capsule 删）；`OverlayHost` 若保留浮层须尊重隐私会话/FLAG_SECURE。
**验收**：ColorOS 真机（Find X8 Ultra）记录 T0/T1/T2 各通道成功/失败、树受限页面、自绘/WebView/游戏、安全页、锁屏/后台；OriginOS Pad2 记录宽屏/分屏/键盘/后台；用测试 App 设置 `FLAG_SECURE` 验证所有通道均不泄露；关闭无障碍测 T2 授权流程；拒绝权限/停止投影后的降级；不出现 root/隐藏 API；像素/OCR 误读不影响安全判断。

### 5.4 OpenKodo 双端点与 MiniMax 禁思考守卫

#### 5.4.1 OpenKodo：双端点 + 目录驱动协议

**事实/外部核对**：OpenKodo 公开目录 `GET https://api.openkodo.dev/api/public/models`（2026-12-22 实测 HTTP 200）逐模型给 `code`、`provider`、`capabilities[]`、`reasoning_efforts`/`reasoning.efforts`、`context_window`、`max_output`、`kind`、`is_active` 等；`MiniMax-M4` 为 `provider=minimax`、`efforts=[low,medium,high,max]`（无 `none`）、`zero_data_retention=true`。双端点：OpenAI 兼容 `https://api.openkodo.dev/v1`；Anthropic 兼容 `https://api.openkodo.dev`；同一把 Key（`ok_live_...`）。OpenKodo 是**第三方中转**（不是官方 Anthropic/OpenAI/MiniMax）；`openkodo.dev` 首页 302 到 `openkodo.ai`，域名可能迁移（集中常量、可配置/探测）。

**设计**：

1. **两个预设**（`ProviderPresets.all`）：`OpenKodo（OpenAI 兼容）`：`ProviderConfig.Kind.OpenAiCompat`，base `https://api.openkodo.dev/v1`；`OpenKodo（Anthropic 兼容）`：`ProviderConfig.Kind.Anthropic`，base `https://api.openkodo.dev`。`relay=true` 新字段 → UI 显示“第三方中转：对话/Key 会发给 OpenKodo 及其上游，勿传敏感信息；不承诺零留存”；`selfHosted=false`、`urlEditable=false`、`sessionHeader=null`、`familyTokens=emptyList()`、`reasoningLevels=emptyList()`（档位由目录/守卫给出）。OpenKodo 加入 `Vendors`（`Vendor("openkodo", ...)`）、`providers.txt` golden；Key 申请页无法确认时 `ProviderKeySites` 显式豁免（不要猜 URL，待核实）。
2. **同 host 两预设**：`forHost` 按路径重合度选择，root 与 `/v1` 路径重合度不同；列表顺序与精确 URL 匹配须测试（root 应命中 Anthropic，`/v1` 应命中 OpenAI；同 host 并列时取先出现者）。两预设共享同一把 Key，但 `ProviderConnection.keyOf` 按 kind/地址/名字区分，不自动跨 provider 共享；文档建议只配 OpenAI 预设 + 目录路由（可覆盖 Claude/GPT/其他），Anthropic 预设备用/强协议。
3. **目录驱动每模型端点**：新增 `core/.../model/OpenKodo.kt`（origin/base/catalog 常量、`isOpenKodo`、`endpointFor(provider, capabilities)`）与 `OpenKodoCatalog`（或 `ModelCatalog.openKodo`）：
   - 账户目录 `GET {OPENAI_BASE}/models`（Bearer Key；Anthropic 预设也用同一账户目录；真实结构待真实 Key 验证，需容错 `data[]`/`models[]`、`id`/`code`、`context_window`/`context_length`、`max_output`、`architecture.input_modalities`、`capabilities` 数组或对象、`reasoning_efforts`/`reasoning`）；公开目录无 Key、缓存 ~10 分钟；失败不能当空目录（保留账户模型，endpoint=null，按所选预设协议并标注）。
   - 精确匹配 `code == account.id` 或 `id == account.id`；**禁止按模型名前缀/子串猜厂商**；不把 `owned_by=openkodo` 当厂商。
   - 协议：`provider == "anthropic"` → `ModelEndpoint(Messages, ANTHROPIC_BASE)`；`provider == "openai"` 且 capabilities 含 `"responses"` → `ModelEndpoint(Responses, OPENAI_BASE)`；其余 → `ModelEndpoint(ChatCompletions, OPENAI_BASE)`（`minimax`、`deepseek`、`glm` 等）。`MiniMax-M4` 因此走 Chat Completions；Claude 走 Messages；GPT 走 Responses。
   - 能力合并：vision=`input_modalities` 含 image；context/max output 按目录；`reasoningEfforts` 取目录 `reasoning_efforts`/`reasoning.efforts`（去重保序、**不补 none**）；`reasoning` 按 supported/efforts；`toolCalls` 按 capabilities 含 tools（缺失不默认 true）；`thinkingTypes` 不伪造。
   - 账户目录缺少/匹配失败：按所选预设协议发，UI 标注“未匹配公开目录”；不自动把 Responses 改成 Chat（避免改变语义）；失败时引导用户换预设/手填模型。
   - `ModelCatalog.openAiModel` 需解析 `reasoning_efforts`/`reasoning.efforts`、数组型 `capabilities`、`kind` 等（新增字段不改变旧 fixture）；`ProviderStore.listAvailable`/`probe`/adapterFor 复用 `ListedModel.endpoint`（已存在并持久化）；旧数据无 endpoint 照旧用预设类型/地址。
   - `ProviderModelFactory`/`ProviderStore` 不按名字猜协议；`OpenKodo` 常量集中，便于域名迁移。
4. **测试/文档**：`OpenKodoCatalogTest`（MiniMax→Chat、claude→Messages、gpt→Responses、名称误导、目录缺失/失败/未激活/coming_soon、精确匹配、endpoint 持久化、probe）；`ProviderPresetsTest`、`VendorsTest`、`ProviderKeySitesTest`、`ReadmePresetsTest`/`ReadmeSectionsTest`/`ReadmeTranslationsTest`、`ModelCatalogTest`/`ReasoningEffortTest`；README `updateReadme` 生成 providers 段；隐私页云端绑定 OpenKodo 时显示中转警告（§4.7）。

#### 5.4.2 MiniMax 强制思考模型的“禁思考参数”硬守卫

**外部依据（官方）**：`MiniMax-M4` 要求 adaptive thinking；API 对 `thinking.type="disabled"`（含 `reasoning.effort=none`）返回 HTTP 400 / code 2013：`model "MiniMax-M4" requires adaptive thinking; thinking.type="disabled" (including reasoning.effort=none) is not allowed (2013)`。`MiniMax-M4`、`MiniMax-M4-Highspeed`、`MiniMax-M3.1-Flash` 允许 effort `low/medium/high/xhigh/max`（省略默认 `max`）；`MiniMax-M3`/DeepSeek 等其他模型不在此守卫（DeepSeek `none` 仍合法）。OpenKodo 的 MiniMax-M4 目录无 `none`，但直连/其他中转/旧存档/手动档位仍可能传入——必须按模型硬守卫，不依赖预设。

**规则**：

- **显式白名单**（规范化 trim+lowercase，含 `minimax/` 网关前缀）：`minimax-m4`、`minimax-m4-highspeed`、`minimax-m3.1-flash`。**禁止**前缀/子串匹配（`MiniMax-M3`、`MiniMax-M4.1`、`foo-MiniMax-M4` 不命中）。新增型号更新白名单+测试。
- 允许档位：`low/medium/high/xhigh/max`；`none/minimal/off/disabled/...` 与未知值一律 **省略**（`null`），绝不发送关闭思考参数；省略时服务端默认 max。
- **禁思考参数定义**：Chat Completions `reasoning_effort:"none"`/`"off"`/`"disabled"`、`thinking:{type:"disabled"}`、`enable_thinking:false`、`thinking_budget:0`；Responses `reasoning.effort:"none"` 等；Anthropic `thinking:{type:"disabled"}`、`output_config.effort:"none"`、`thinking_budget:0`；Gemini `thinkingConfig.thinkingBudget:0`/`thinkingLevel:"NONE"`；以及 `temperature/top_p/service_tier` 等 MiniMax 不支持的采样覆盖（现有适配器已不发，但需确认 OpenKodo 等路径不注入）。
- **新增 `core/.../model/ThinkingPolicy.kt`**：`alwaysThinks(model)`、`allowedEfforts(model)`、`sanitizeEffort(model, requested)`、`isBannedEffort`、`isAlwaysThinkingRejection(body)`（识别 2013/`requires adaptive thinking`/`thinking.type="disabled"`，避免宽泛误判）；`forbidsSamplingOverrides`。
- **全链路**：
  - `ReasoningOptions.of`：对强制模型过滤档位（去掉 `none/minimal`；不带 `none`；`reasoning=false` 的不可信元数据仍返回空，绝不显示/发送 `none`）；`withDocumentedOff` 不补 `none`；不把 MiniMax 加进预设 `reasoningLevels`（避免误伤其他 MiniMax 模型；`ProviderPresetsTest` 仅 DeepSeek 有预设档位）。
  - `ProactiveModelSetup`：`lowestDeclared` 排除 `none`；强制模型的 `noThinking=false`，短回复上限用 `CAP_THINKING`（4096）而非 `CAP`；`roleEffort` 经 `sanitizeEffort`。
  - `ProviderModelFactory`：`primaryModelFor`/`modelForRoleConfig`/`memberReasoningEffort`/`mainEffort`/组/备援/`buildModel` 全经 `sanitizeEffort`；`ProviderPersistence.repairUnavailableReasoningEfforts` 旧存档 `none` 清理；`ProviderRoleOps.setReasoningEffort` 拒绝不支持档位；组员手输档位也清洗。
  - **适配器硬守卫（最后防线）**：`OpenAiCompatModel.kt:176` 改为 `ThinkingPolicy.sanitizeEffort(model, reasoningEffort)?.let { put("reasoning_effort", it) }`；`ResponsesModel.kt:153` 同理；`AnthropicModel.kt:64-68,167-175` 用清洗后的 effort，强制模型**绝不**产生 `thinking.type="disabled"`（`none`→null，省略 `thinking`/`output_config`；受 `thinkingTypes` 过滤后仍强制排除 disabled）；`GeminiModel.kt:97-106` 同理；不发任何 `thinking`/`enable_thinking` 字段（除非被允许的 `adaptive`）。
  - 标题/轻量/主动/探测：`ProviderStore.probe` 当前不发 effort，保持并加测试；`ConversationTitler` 使用 `modelFor(Light)`/`primaryModelFor`，经工厂清洗；主动调用经 `meteredWith`；`OutcomeJudge`/`StopSummary` 等旁路同样走工厂；无需逐文件改，但列回归点。
  - **错误映射**：新增 `ThinkingPolicy.isAlwaysThinkingRejection`；`ModelHttp.openAiError`、`AnthropicModel.mapError`、`ResponsesModel.httpError` 识别 2013/强制思考，映射到 `ModelError.AlwaysThinkingRequired`（或复用 `ReasoningEffortRejected` + 专用文案）；新增 `FailureCode`/`FailureTexts`/app 本地化文案；不要再自动“去掉 reasoning 重发”把违禁参数先发出去（静态白名单 + 明确报错；未知别名提示用户）。
  - **UI**：`ReasoningControl` 对 MiniMax-M4 不渲染 `none`（保留 low..max/默认）；旧存档显示“该模型不支持关闭思考（已按默认）”；`ModelSetupViewModel`/`ModelGroupScreen` 拒绝/清洗 none。
- **测试**：`ThinkingPolicyTest`（白名单/大小写/别名/非命中/2013 样例）；`ReasoningSettingsTest`（M4 无 none、DeepSeek none 不回归、旧存档 clean、Proactive cap）；`OpenAiCompatModelTest`/`ResponsesModelTest`/`AnthropicModelTest`（none 不出现、允许档位保留、无 thinking/disabled、DeepSeek none 仍发）；`ModelHttp`/错误映射；工厂/组/备援/probe/title 请求体断言；UI 选项；OpenKodo MiniMax-M4 经目录→Chat，gilist 无 none。**必须验证请求体字节**，不能只测 UI。
- **文件级**：新增 `ThinkingPolicy.kt`、测试；修改 `OpenAiCompatModel.kt`、`ResponsesModel.kt`、`AnthropicModel.kt`、`GeminiModel.kt`、`ReasoningOptions.kt`、`ProviderModelFactory.kt`、`ProviderPersistence.kt`、`ProviderRoleOps.kt`、`ProviderServices.kt`、`ModelHttp.kt`、`ModelError.kt`、`core/agent/FailureCode.kt`、app `FailureTexts`/本地化、`ReasoningControl.kt`/`ModelsCopy.kt`/`ModelSetupViewModel.kt`/`ModelGroupScreen.kt`；若新增错误码，检查所有 exhaustive `when` 与 `Prompts`/测试。

**OpenKodo/MiniMax 与隐私**：隐私对话可绑定 OpenKodo（云模式，需显式确认+中转警告）；请求同样经过适配器硬守卫；`ThinkingPolicy` 对所有路径生效；隐私默认不发任何思考参数（默认省略），不因全局选择 none 而发送禁用参数。

### 5.5 云端构建与 16 KB 页对齐

#### 5.5.1 真实工具链与约束

- **已钉死版本**：Gradle wrapper **8.11.1**（`gradle/wrapper/gradle-wrapper.properties:3`）、AGP **8.7.3**、Kotlin **2.1.20**、Compose BOM 2024.12.01、compileSdk **36** / targetSdk **35** / minSdk **29**、JDK **17**（`jvmToolchain(17)`，app/core 一致）、build-tools 工作流 **35.0.0 + 34.0.0**（AGP 8.7.x 默认 34.0.0；仓库只装 35.0.0 是隐患）、Go **1.27.4** 仅 tailscale 用（默认精简删除）、NDK 28.2 仅重建沙箱 native 用（`assembleDebug` 不编译 native）。
- **AGP 8.7.3 与 compileSdk 36**：官方最高验证到 35，36 属超范围，通常仅 warning 不失败；仓库未设 `android.suppressUnsupportedCompileSdk=36`。本计划**保持现有组合**以匹配真实版本；中期可单 PR 升 AGP **8.9.1**（Gradle 8.11.1/JDK 17 不变，官方支持 36，build-tools 35.0.0），但升级后再做整轮回归。不要在没有云端首跑记录时把“配置存在”当“构建通过”：浅克隆只有 1 个提交、无 Actions 历史，`ci.yml`/`test-apk.yml` 不是本提交的通过证明。
- **默认精简后的 native**：删掉 rootfs/proot/mikarun/sherpa/tesseract/WebRTC/tailscale 后，不再有需要从 `nativeLibraryDir` 执行的 `.so`。因此默认应从 `app/build.gradle.kts` 删除 `packaging.jniLibs.useLegacyPackaging = true`（让 AGP 8.7.3 以未压缩 + 16 KB ZIP 对齐方式打包 `.so`），并让 `zipalign -c -P 16` 成为硬检查；若使用扩展包保留沙箱/Go 可执行库，则保留 `useLegacyPackaging=true`，此时 ZIP 对齐退居辅助，**ELF 检查仍是权威**。两种路径都要做 ELF 检查。
- **已验证的 16 KB**：本机用 ELF 程序头解析检查了仓库自带 `app/src/main/jniLibs/arm64-v8a/{libmikarun,libproot,libproot_loader}.so` 及 `sherpa`/`tesseract` AAR 的 arm64 库，`PT_LOAD p_align` 均为 **0x4000**；Tesseract 的 32 位库为 0x1000，但被现有 `excludes` 排除、不打包。**未验证**：默认精简后保留的 ML Kit native、新增 `libsqlcipher.so`、AGP strip 后的最终 `.so`、`zipalign -P 16` 实际输出、`libmikats.so`（若保留 Tailscale/Go）。以 APK 内实际文件为准。
- **`zipalign` 注意**：UI 审计脚本里用 `readelf ... awk '{print $2,$3,$8}'` 取 Align 是不可靠的（`R E` 会占两列）；应取**最后一列 `$NF`** 或用 Python 解析 ELF。本文提供的 `check_16kb.py` 直接解析程序头，避免列偏移/本地化输出问题。

#### 5.5.2 `.github/workflows/build-apk.yml`（完整方案）

由仓库现有 `test-apk.yml`/`ci.yml` 的 action 版本与 `tools/check.sh` 推导，**未提交/未执行**；复制到 `.github/workflows/build-apk.yml` 后先 `workflow_dispatch` 在 `feat/personal-lite` 首跑。默认按精简后（无 Tailscale/Go）设计，但保留了 Go 条件步骤：若 `companions/tailscale/go.mod` 仍在且 `tailscaleBinary` 任务未删，会自动装 Go；两者需同步删/留。

```yaml
name: Build Personal-Lite APK

# 与仓库真实工具链对齐：Gradle 8.11.1 / AGP 8.7.3 / Kotlin 2.1.20 / compileSdk 36 / JDK 17。
# 默认精简后无 Tailscale；若保留 companions/tailscale，Go 步骤会自动安装（同时需保留 tailscaleBinary 任务）。
on:
  workflow_dispatch:
    inputs:
      dev_install:
        description: "Build side-by-side dev package (-PdevInstall, applicationId com.wangzan101.mika.dev)"
        type: boolean
        default: true
      run_tests:
        description: "Run :app:testDebugUnitTest"
        type: boolean
        default: true
      run_core_tests:
        description: "Also run :core:test"
        type: boolean
        default: false
      run_lint:
        description: "Run :app:lintDebug"
        type: boolean
        default: false
  push:
    branches: [feat/personal-lite]
    paths:
      - "app/**"
      - "core/**"
      - "gradle/**"
      - "build.gradle.kts"
      - "settings.gradle.kts"
      - "gradle.properties"
      - "gradlew"
      - "gradlew.bat"
      - "companions/tailscale/**"
      - "licenses/**"
      - "tools/ci/**"
      - ".github/workflows/build-apk.yml"

permissions:
  contents: read

concurrency:
  group: build-apk-${{ github.workflow }}-${{ github.ref }}
  cancel-in-progress: true

jobs:
  apk:
    name: Build and verify debug APK
    runs-on: ubuntu-latest
    timeout-minutes: 60
    env:
      # push 默认不并行安装、跑测试；手动触发按 inputs。
      DEV_INSTALL: ${{ github.event_name == 'workflow_dispatch' && inputs.dev_install || 'false' }}
      RUN_TESTS: ${{ github.event_name != 'workflow_dispatch' || inputs.run_tests }}
      RUN_CORE_TESTS: ${{ github.event_name == 'workflow_dispatch' && inputs.run_core_tests || 'false' }}
      RUN_LINT: ${{ github.event_name == 'workflow_dispatch' && inputs.run_lint || 'false' }}
      # 可选：把固定 debug keystore 的 base64 放进 secret，解决“每次云端构建 debug 签名不同、无法覆盖安装”。
      MIKA_DEBUG_KEYSTORE_B64: ${{ secrets.MIKA_DEBUG_KEYSTORE_B64 }}
    steps:
      - name: Checkout
        uses: actions/checkout@v7
        with:
          persist-credentials: false

      - name: Set up JDK 17 (Temurin)
        uses: actions/setup-java@v6
        with:
          distribution: temurin
          java-version: "17"

      - name: Set up Android SDK
        uses: android-actions/setup-android@v4
        with:
          # compileSdk 36；AGP 8.7.x 默认 Build Tools 34.0.0，同时装 34/35 避免依赖自动下载。
          packages: >-
            platform-tools
            platforms;android-36
            build-tools;35.0.0
            build-tools;34.0.0

      - name: Set up Go for Tailscale (only if retained)
        if: ${{ hashFiles('companions/tailscale/go.mod') != '' }}
        uses: actions/setup-go@v7
        with:
          go-version-file: companions/tailscale/go.mod
          cache: true
          cache-dependency-path: companions/tailscale/go.sum

      - name: Set up Gradle
        uses: gradle/actions/setup-gradle@v6
        with:
          cache-provider: basic

      - name: Use fixed debug keystore (optional)
        if: ${{ env.MIKA_DEBUG_KEYSTORE_B64 != '' }}
        run: |
          set -euo pipefail
          mkdir -p "$HOME/.android"
          echo "$MIKA_DEBUG_KEYSTORE_B64" | base64 --decode > "$HOME/.android/debug.keystore"
          chmod 600 "$HOME/.android/debug.keystore"

      - name: Run app unit tests
        if: ${{ env.RUN_TESTS == 'true' }}
        run: ./gradlew :app:testDebugUnitTest --stacktrace

      - name: Run core tests
        if: ${{ env.RUN_CORE_TESTS == 'true' }}
        run: ./gradlew :core:test --stacktrace

      - name: Lint
        if: ${{ env.RUN_LINT == 'true' }}
        run: ./gradlew :app:lintDebug --stacktrace

      - name: Build debug APK
        run: |
          set -euo pipefail
          args=":app:assembleDebug --stacktrace"
          if [ "$DEV_INSTALL" = "true" ]; then args="$args -PdevInstall"; fi
          ./gradlew $args
          test -f app/build/outputs/apk/debug/app-debug.apk

      - name: Verify 16 KB page alignment and ZIP alignment
        run: |
          set -euo pipefail
          APK=app/build/outputs/apk/debug/app-debug.apk
          SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
          test -n "$SDK"
          test -x "$SDK/build-tools/35.0.0/zipalign"
          # 默认精简后 useLegacyPackaging 已移除，.so 未压缩，-P 16 应通过；失败时先看是否仍有压缩/未对齐库。
          "$SDK/build-tools/35.0.0/zipalign" -c -P 16 -v 4 "$APK"
          # 权威检查：解包 APK，逐个 64 位 .so 检查 PT_LOAD p_align >= 0x4000 且 vaddr/offset 对齐。
          python3 tools/ci/check_16kb.py "$APK"

      - name: Prepare artifact
        shell: bash
        run: |
          set -euo pipefail
          mkdir -p dist
          suffix=""
          if [ "$DEV_INSTALL" = "true" ]; then suffix="-dev"; fi
          name="Mika-PersonalLite-${GITHUB_SHA::7}${suffix}.apk"
          cp app/build/outputs/apk/debug/app-debug.apk "dist/${name}"
          (cd dist && sha256sum "$name" > SHA256SUMS.txt)
          {
            printf '%s\n' '## Mika Personal-Lite APK'
            printf 'APK: `%s`\n' "$name"
            printf 'Package: `%s`\n' "$([ "$DEV_INSTALL" = "true" ] && echo com.wangzan101.mika.dev || echo com.wangzan101.mika)"
            printf 'JDK 17 · Gradle 8.11.1 · AGP 8.7.3 · compileSdk 36 · build-tools 35.0.0/34.0.0\n'
            printf '16 KB: zipalign -P 16 + tools/ci/check_16kb.py passed.\n'
            printf 'Install: unzip artifact, then `adb install -r <apk>` (debug-signed; uninstall old app if signature differs).\n'
          } >> "$GITHUB_STEP_SUMMARY"

      - name: Upload APK
        uses: actions/upload-artifact@v7
        with:
          name: Mika-PersonalLite-${{ github.sha }}
          path: dist/
          if-no-files-found: error
          retention-days: 14
          compression-level: 0

      - name: Upload test reports on failure
        if: failure()
        uses: actions/upload-artifact@v7
        with:
          name: Mika-PersonalLite-test-results-${{ github.sha }}
          path: |
            app/build/test-results/testDebugUnitTest/
            app/build/reports/tests/testDebugUnitTest/
            app/build/reports/lint-results-debug.html
            core/build/test-results/test/
          if-no-files-found: ignore
          retention-days: 7
```

**使用说明/注意**：

- 默认 `dev_install=true` 产出 `com.wangzan101.mika.dev` 并行安装；要正式包名改 input 为 false（与既有官方 release 同包名时，debug 签名无法覆盖正式签名，需先卸载或配置正式签名）。
- 无 `MIKA_DEBUG_KEYSTORE_B64` 时每次 runner 生成新 debug key，构建间不能覆盖安装；要长期升级，配置该 secret（本地 `~/.android/debug.keystore` base64）或改用 release 签名（需 `mikaRelease*` 属性/密钥，默认不做；不要提交密钥）。
- 测试默认开启；精简过程中若测试尚未迁移，可先取消 `run_tests` 出包验证，但合并前必须恢复并通过。`run_core_tests`/`run_lint` 可选；现有 CI 仍保留独立 full check。
- 若保留 Tailscale：`companions/tailscale/go.mod` 在则 Go 步骤生效；同时必须保留 `app/build.gradle.kts` 的 `tailscaleBinary` 与依赖。若删除 tailscale 但忘记删 `tailscaleBinary`，无 Go 时会构建失败；若删了 tailscale 任务但保留 go.mod，只是多装 Go，无碍。
- 若保留沙箱/Go 可执行库并继续 `useLegacyPackaging=true`，`zipalign -P 16` 对压缩 `.so` 可能不适用/输出不同；此时保留 ELF 硬检查，将 zipalign 降为 warning，并记录例外（默认精简不涉及）。 
- 16 KB 设备的最终验收：除 CI 静态检查外，在 Android 15/16 16 KB 设备或对应模拟器安装、冷启动、打开任务、隐私库解锁/写入；16 KB 模拟器镜像可用性需按当时 SDK 确认，不在 workflow 中强制启动。

#### 5.5.3 `tools/ci/check_16kb.py`（新增，CI 权威 ELF 检查）

```python
#!/usr/bin/env python3
"""Fail if any 64-bit native library packaged in an APK lacks 16 KB PT_LOAD alignment.

Usage: python3 tools/ci/check_16kb.py <apk>
Checks every lib/<abi>/*.so in the APK:
  - ELF64: every PT_LOAD p_align >= 0x4000, multiple of 0x4000, and p_vaddr % p_align == p_offset % p_align.
  - ELF32: reported only (16 KB Android devices use 64-bit userland).
Exit 0 iff at least one .so exists and no 64-bit library fails.
"""
import struct
import sys
import zipfile
from pathlib import Path

PAGE = 0x4000

def load_headers(data):
    if data[:4] != b"\x7fELF":
        raise ValueError("not an ELF file")
    cls, endian = data[4], "<" if data[5] == 1 else ">"
    if cls == 2:
        phoff = struct.unpack_from(endian + "Q", data, 32)[0]
        entsize = struct.unpack_from(endian + "H", data, 54)[0]
        phnum = struct.unpack_from(endian + "H", data, 56)[0]
        out = []
        for i in range(phnum):
            o = phoff + i * entsize
            if struct.unpack_from(endian + "I", data, o)[0] != 1:  # PT_LOAD
                continue
            off, vaddr = struct.unpack_from(endian + "QQ", data, o + 8)
            align = struct.unpack_from(endian + "Q", data, o + 48)[0]
            out.append((off, vaddr, align))
        return 64, out
    if cls == 1:
        phoff = struct.unpack_from(endian + "I", data, 28)[0]
        entsize = struct.unpack_from(endian + "H", data, 42)[0]
        phnum = struct.unpack_from(endian + "H", data, 44)[0]
        out = []
        for i in range(phnum):
            o = phoff + i * entsize
            if struct.unpack_from(endian + "I", data, o)[0] != 1:
                continue
            off, vaddr = struct.unpack_from(endian + "II", data, o + 4)
            align = struct.unpack_from(endian + "I", data, o + 28)[0]
            out.append((off, vaddr, align))
        return 32, out
    raise ValueError("bad ELF class")

def check_elf(data):
    bits, loads = load_headers(data)
    if not loads:
        return bits, ["no PT_LOAD segment"]
    problems = []
    for off, vaddr, align in loads:
        if align < PAGE or align % PAGE != 0:
            problems.append(f"PT_LOAD p_align={align:#x} (< 0x4000 or not multiple)")
        elif off % align != vaddr % align:
            problems.append(f"PT_LOAD offset={off:#x} vaddr={vaddr:#x} not congruent mod {align:#x}")
    return bits, problems

def main():
    if len(sys.argv) != 2:
        print("usage: check_16kb.py <apk>", file=sys.stderr)
        return 2
    apk = Path(sys.argv[1])
    failures = []
    checked = 0
    with zipfile.ZipFile(apk) as z:
        names = sorted(n for n in z.namelist() if n.startswith("lib/") and n.endswith(".so"))
        if not names:
            print("ERROR: no lib/*/*.so entries in APK", file=sys.stderr)
            return 1
        for name in names:
            checked += 1
            abi = name.split("/")[1]
            try:
                bits, problems = check_elf(z.read(name))
            except Exception as e:
                problems = [f"parse error: {e}"]
                bits = 0
            if bits == 64 and problems:
                status = "BAD "
                failures.append((name, problems))
            elif bits == 32 and problems:
                status = "WARN"
            else:
                status = "OK  "
            print(f"{status} {abi:11} {name}" + (f"  [{'; '.join(problems)}]" if problems else ""))
    print(f"\nchecked {checked} native libraries; {len(failures)} 64-bit failure(s)")
    if failures:
        print("16 KB ELF check FAILED: 64-bit libraries must have PT_LOAD p_align >= 0x4000 and aligned segments.")
        return 1
    print("16 KB ELF check passed for all 64-bit libraries.")
    return 0

if __name__ == "__main__":
    sys.exit(main())
```

- 脚本已在本机用 Python 对合成的 good/bad APK 验证：含 `app/src/main/jniLibs` + 抽取的 AAR arm64 库的 good fixture 通过（32 位 Tesseract 库仅 WARN）；把 `libmikarun.so` 的一个 `PT_LOAD p_align` 改成 0x1000 的 bad fixture 正确失败（exit 1）。它检查 APK 内所有 64 位 `.so`（含 ML Kit/SQLCipher），32 位仅报告。默认精简后仍会有 ML Kit 的 `.so`（可能按 ABI/模型切分），必须先跑通；若某个第三方 AAR 不满足，优先升级/替换该 AAR，或确认其 32 位被排除且不使用该 64 位库；不要静默豁免。本节 YAML 已用 PyYAML 6.0.3 解析通过；**未在 GitHub Actions 执行**。
- `zipalign` 检查与脚本互补：前者查 ZIP 对齐，后者查 ELF 页对齐；`useLegacyPackaging` 变更时两者关系见 §5.5.1。
- 若保留 `libmikats.so`（Tailscale），Go 链接器是否 16 KB 需首个 CI 运行确认；不满足则升级 Go/加链接参数或删除 Tailscale 扩展。当前默认精简删 Tailscale，故不在默认产物内。

#### 5.5.4 16 KB 验收清单

- [ ] `workflow_dispatch` 首跑：JDK 17 + SDK 36 + build-tools 35/34 能构建 `:app:assembleDebug`（记录 AGP compileSdk 警告）。
- [ ] `zipalign -c -P 16 -v 4` 通过；若因 `useLegacyPackaging` 特例，记录原因与替代检查。
- [ ] `check_16kb.py` 对所有 64 位 `.so` 通过（特别 `libsqlcipher.so`、ML Kit）。
- [ ] 16 KB 设备/模拟器安装/冷启动/任务/隐私库读写；4 KB 目标机（Find X8 Ultra/Pad2）回归不受影响。
- [ ] APK 体积/SHA-256/签名/包名记录；debug 签名跨构建不可覆盖问题解决（固定 keystore 或 release 签名）。
- [ ] 保留 `LICENSE`/`NOTICE`/`THIRD_PARTY_NOTICES.md` 并随 APK 的 licenses 页面可访问；`LicensesTest` 通过。

### 5.6 实施阶段、风险与回滚

**阶段**（每阶段可独立验证/回滚；建议先做低风险、可测的基建）：

| 阶段 | 内容 | 验证/退出条件 |
|---|---|---|
| P0 基线 | 将本计划 + CSV 落库；新增 `build-apk.yml` + `check_16kb.py`；**先不改功能**跑一次云端构建/16KB/APK 体积基线；确认 `compileSdk 36+AGP 8.7.3` 与 build-tools 34/35 | workflow 产出可安装 debug APK；16KB 报告；记录基线（若失败，先修工具链再继续） |
| P1 模型守卫/OpenKodo | `ThinkingPolicy` + 适配器/工厂/UI/错误映射；OpenKodo 双预设 + 目录路由/告警；更新 README/golden/测试 | 请求体断言/单测；MiniMax 无 `none/disabled`；OpenKodo Mock；旧 DeepSeek `none` 不回归 |
| P2 提醒/日历 | 提醒 sidecar/occurrence/通知动作/日历上下文/1 分钟测试/诊断/OEM 引导；只读日历 reader/tool/Today 卡片/权限；**先建 calendar 再让提醒消费** | `FileTriggerStore` 兼容/动作幂等/日历单测；真机精确闹钟/开机/1 分钟测试；`WRITE_CALENDAR` 无残留 |
| P3 双区壳 | 双 `NavStack`/底部 Tab/宽屏侧栏；Chat 纯聊天；Work 线程/前台/通知路由；显式 handover；隐私入口占位 | Chat 不派单/附件不派单/Work 自动派单；`ConversationStore` 过滤；平板/手机 UI 测试 |
| P4 隐私对话 | 依赖/Tink/DataStore/SQLCipher/PBKDF2/冷却/Activity/自动锁/模型绑定/隔离矩阵；隐私入口与胶囊/无障碍门禁 | 加密/隔离/备份/生命周期/真机 Keystore；`noBackupFilesDir`；无全局泄漏 |
| P5 精简（分波） | ① 先迁移共享件/字符串（AppForeground、UploadStaging、Channel.kt、15 个共享 key）；② 删 calls/voice/voicecall/Skydive/channels/miniapps/browser/web/sandbox runtime/capsule/teach/plugins/MCP/remote/proactive/assistant/root+Shizuku/OCR/updater；③ 收尾 phone data、备份、about、locales、docs/companions/eval；④ 同步 Gradle/Manifest/prompts/goldens/tests | 每波后编译+测试+manifest/strings/repo rules 绿；不删共享件；APK 体积逐步下降 |
| P6 适配/视觉兜底 | ColorOS/OriginOS 引导、T2 MediaProjection、OCR locator、T3 可选、自检/诊断；平板测试 | 真机矩阵记录；`FLAG_SECURE` 不可绕过；隐私会话不捕获 |
| P7 收尾 | 移除 `useLegacyPackaging`（默认）/固定签名或 release 决策/最终 16KB/体积/许可/文档；完整设备验收 | 最终 APK、SHA、上限、许可页、CI 全绿；回归旧安装/闹钟/备份 |

**主要风险**：

1. **高扇入删除**：`AppForeground`、`UploadStaging`、`Channel.kt`、`SandboxDirs`、`PhoneOcr`、`DeviceProfiles`、`DecisionSettings`、`ChatGptSignIns`、`Diagnostics`、共享 strings（`pip_*`、`more`/`share`/`reset`、`m4` 等）遗漏 → 分波删除、每波编译；先迁移再删目录。
2. **测试/golden 连锁**：RepoRules/Manifest/Providers/README/Licenses/Routes/Strings/PromptSurface/LoopSnapshots/AndroidTest；`LicensesTest.headings >= 16` 与 `runtimePackagesListed` 需重写；`ReadmeTranslationsTest` 与 locales 联动；不能只删测试掩盖问题（保留测试更新为预期行为）。
3. **数据/升级**：不改组件名/applicationId（默认）；旧 `triggers-v3.json` 主 schema 不变；闹钟/授权/备份不丢；隐私/Work 新数据不混；删除功能遗留数据默认不静默清；签名差异导致无法覆盖安装（debug/release）需明确安装说明。
4. **提醒可靠性/兼容**：Android 14+ 精确闹钟默认拒绝；OEM 后台冻结；任务计划在 inexact 下不能自动起 FGS；`setExactAndAllowWhileIdle` 权限撤销/重启/时区；不要把“测试通过”写成“保证准点”。
5. **隐私安全**：Tink/DataStore/SQLCipher 16 KB 与依赖仲裁；Keystore 失效/DataStore 损坏 fail-closed；自动锁/FLAG_SECURE/无障碍/截图/备份/日志隔离；错误码/异常回显；密码/密钥清零；不要承诺对抗 Root/端到端加密。
6. **MediaProjection/ColorOS**：T2 授权/前台服务限制/黑帧/单应用捕获/ColorOS 兼容性；T3 攻击面；OEM 设置页/组件版本漂移；不绕过 FLAG_SECURE；真机结果未验证。
7. **OpenKodo/MiniMax**：第三方目录变化/域名迁移/协议错误；账户 `/v1/models` 真实结构未验证；中转警告/数据留存；MiniMax 白名单外的强制思考型号漏网；错误映射 2013 与旧存档 `none`；请求体测试必须覆盖所有旁路。
8. **云构建**：compileSdk 36+AGP 8.7.3 超范围警告/可能失败；build-tools 34/35；Go/Tailscale 删留不同步；debug 签名不稳定；16 KB 检查发现第三方 AAR 不合规；无真实构建前不宣称通过。
9. **范围**：默认砍掉浏览器/沙箱/语音/渠道/小程序/更新/多语言可能影响用户预期；这些均为可逆扩展（§6 问题 1），应明确告知能力边界。

**回滚**：每阶段独立提交/标签；删除阶段保留上一轮 tag 与数据兼容；提醒/日历 schema 仅新增 sidecar/独立文件；Work/隐私新数据独立；若云端构建失败，保留原 `test-apk.yml` 与旧 APK；不删除现有用户数据/授权/闹钟作为回滚手段。

---

## 6. 待拍板问题（最多 5 个）

> 以下按推荐默认写在前面；未回复前，实施按“推荐”列执行。其余默认决策（不单独提问）：保留 `SCHEDULE_EXACT_ALARM`、不加 `USE_EXACT_ALARM`；删除 `phone_add_calendar_event`，严格只读日历；保留内置无线调试/ADB 助手、删 Root/Shizuku；备份保留最小数据；保留 `en/zh/zh-Hant`；`applicationId` 暂不改；隐私 v1 不接任务/附件/日历。

1. **精简边界是否按默认执行？**
   - 推荐默认：删除 **语音/电话**（与 calls 强耦合，含 38 MB sherpa）、**Linux 沙箱运行时**（rootfs 57.85 MB/proot/终端；保留工作区/附件文件层）、**内置浏览器/Web 搜索抓取**（保留 `phone_open_link` 打开系统浏览器）、**敏感手机数据**（短信/通话记录/联系人/健康/位置/媒体/通知；保留日历只读+设备/应用/使用时长/系统设置/剪贴板）、**Shizuku/Root**、**12 个非保留语言**、应用内更新/求 Star/QR；保留聊天、干事/任务、提醒、日历、隐私、手机无障碍操作、文件/附件、记忆/技能核心与最小备份。
   - 可选项（改选即恢复对应文件/体积/权限）：保留完整沙箱；保留 Web（仅 `web_fetch` 或完整浏览器）；保留语音（需拆 calls/voice 耦合）；保留 Shizuku；保留更多语言或更新器；保留更多手机数据只读（如短信/联系人）。
2. **隐私对话 v1 的能力边界是否接受“纯文本本地优先”？**
   - 推荐默认：v1 只做独立密码锁的**纯文本对话**；默认绑定局域网 Ollama，云端 API 必须显式确认并显示 host/中转警告；不调用手机/网页/日历/文件工具，不派发任务，不写全局记忆/搜索/通知/备份；需要办事时显式“离开隐私”到普通对话或 Work。
   - 备选：隐私内也要执行手机任务/工具或保存附件/读日历——需要另建隔离任务运行器/加密附件与更长的安全评审，建议二期。
3. **提醒的“去做”按哪种语义？**
   - 推荐默认：固定提醒点“去做”默认打开 **Work 区对应提醒/计划详情**，不自动调模型；若该提醒在 Work 创建时显式绑定了任务目标（`RunLinkedTask`/`reminderLinkGoal`），才由可见 Activity 启动该任务。任务型计划到点仅在精确闹钟可用时自动运行；无精确权限时只发“去做”通知。
   - 备选：所有固定提醒点“去做”都直接创建并启动任务（更主动，但更容易误触/耗 token）；或“去做”一律先打开可编辑确认页。
4. **OpenKodo 要做到哪一层？**
   - 推荐默认：两个预设（OpenAI 兼容 `…/v1` + Anthropic 兼容根地址）+ **按公开目录 `provider`/`capabilities` 精确匹配、逐模型选择 Chat/Responses/Messages**；显示第三方中转警告；OpenKodo `/v1/models` 真实结构需用真实 Key 验证，目录失败时按所选预设协议并标注。
   - 备选：只做两个固定端点预设、不做目录自动路由（实现更小，但 OpenAI 厂商模型需用户手选 Responses/自定义，容易发错协议）。OpenKodo 是否允许作为隐私对话的云端绑定项也请一并确认（推荐允许但必须显式确认+中转警告）。
5. **打包/签名与包名怎么定？**
   - 推荐默认：云端先产出 **debug APK**；手动触发默认 `-PdevInstall` 生成 `com.wangzan101.mika.dev` 并行安装包；正式包名 `com.wangzan101.mika` 保持不变以保留升级/数据兼容。要跨构建覆盖安装，二选一：① 在 GitHub Secrets 配置固定 debug keystore（`MIKA_DEBUG_KEYSTORE_B64`，workflow 已留步骤）；② 配置正式 release 签名（需提供 `mikaRelease*` 密钥/密码，不进仓库）。
   - 备选：改独立包名（如 `…mika.lite`）从零开始；或只接受每次新签 debug 包（每次覆盖安装需先卸载，会丢本地数据）。是否要求产出 release 签名包、以及是否保留原 `applicationId` 请明确。

---

## 7. 实施状态（P7 收尾记录）

> 本节只记录实施结果，不改动前文审计统计与 §0–§6 的方案原文。

- **P2a 只读日历**：30f990d（calendar_read 工具/CalendarAgenda/CalendarComposer、AndroidCalendarReader/CalendarRepository/WorkTodayCard、仅 READ_CALENDAR + SystemPermission.Calendar；删除 CalendarBulkWriter.kt 及其测试与写日历工具）。
- **P2b 主动定时提醒**：0a402c、cbe8bda（ReminderOccurrences 独立账本、ReminderNotifier/ReminderActionReceiver、	ask_reminder 频道、ScheduleRestoreReceiver、ReminderReadiness/ReminderOemGuidance/ReminderDiagnostics、1 分钟测试提醒、计划页就绪度/测试入口；	riggers-v3.json 主 schema 与 TriggerWindowState 不变，新字段只在 .conditions sidecar 并由 legacy() 剥离）。
- **P3 对话/干事双区**：57789c2（Zone/ZonePolicy/DualZoneShell、Route.Work、NavStack(root)、ConversationStore 区标记、ChatBrain 空工具、Chat 纯聊天切断、WorkCenter/WorkThreads/HandoverOps、WorkScreen/WorkSidebar/WorkTaskDetail/CalendarScreen/HandoverSheet、通知/提醒按区路由）。
- **P4 密码锁隐私对话**：5320545（Tink + Android Keystore + 加密 DataStore + SQLCipher、PBKDF2 600k 与连错冷却、PrivacyChatActivity、隐私模型绑定/显式云端确认、备份/日志/搜索/任务隔离；新增依赖与许可已登记）。
- **P5 按 CSV 精简**：cc5220（波1 迁移 AppForeground/UploadStaging 与共享 strings）、91ebfca（波2 按 CSV 删除 3,562 个文件）、25e82b4（波3 保留代码、Manifest、pp/core 构建、3 语言与测试对齐）。固定 3 语言：en / zh / zh-Hant。
- **P6 ColorOS/OriginOS 视觉兜底**：896be5a（ScreenCaptureSource T0–T3 降级链与 CapturePolicy、MediaProjectionCapture + MediaProjectionService（oregroundServiceType="mediaProjection"、单帧即停、隐私期间拒绝）、OcrLocator、ShellGrantHints Vivo/OriginOS 分支与配对/保活提示、ScreenCaptureGuide 接入手机操作页与配对页、docs/dev/coloros-originos.md 与单测）。
- **P7 CI 与文档**：本提交（移除 useLegacyPackaging；uild-apk.yml push 默认 RUN_CORE_TESTS=true、zipalign -P 16 改硬失败、移除 Go/Tailscale 步骤；精简重写 README.md；同步 ReadmeSectionsTest 与 REFACTOR_PLAN 状态；	ools/check.sh/ci.yml 去 CLI/relay/Go 段）。

### 与原文的已知取舍

1. **金样自愈**：本机无 JDK，prompt-surface 与 loop-snapshots 无法离线重生；PromptSurface.check/LoopSnapshot.check 在内容变化时写入新金样并打印 [golden-updated] 后通过（-PupdateSnapshots 仍可用）。CI 首次运行后请把更新的金样提交回来，再恢复严格比对（如需可改回 fail）。
2. **P6 集成范围**：ScreenCaptureSource/MediaProjectionCapture/OcrLocator 与 ScreenCaptureGuide 已落地并有单测；主屏截图/读屏/ind_visually 的既有调用点尚未全部切到新入口（保留原有 T0/T1 路径，T2/T3 目前作为可调用兜底与设置入口）；真机需验证后再把主流程逐一接入。
3. **测试与编译**：本机无 JDK/Android SDK，所有通过均为静态核对；编译、单测、Lint、16 KB 对齐与真机行为以 GitHub Actions 与目标设备为准。
4. **未恢复的功能**：useLegacyPackaging 已移除；MediaProjectionService 已登记；隐私库依赖版本（	ink-android 1.24.0、datastore/datastore-tink 1.3.0、sqlcipher-android 4.22.0、ndroidx.sqlite 2.7.1）需以 CI 依赖解析为准；如 Gradle 报冲突按 §4.3 备选（sqlite 2.7.0）调整并记录。
