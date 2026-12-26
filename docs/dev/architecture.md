# Mika 架构

按代码现状写的整体结构。P5 个人精简版删掉了浏览器、Linux 沙箱运行时、消息渠道、MCP / 远程、AI 电话 / 语音通话 / 语音输入 / TTS、小应用、插件、通知主动学习、Root / Shizuku、应用内更新等模块；本文只写留下来的部分。界面见 [ui.md](ui.md)，各能力见 [capabilities.md](capabilities.md)，手机数据见 [phone-data.md](phone-data.md)。

## 1. 模块与分层

- `app/`：安卓 App（Compose 界面、Android 能力实现、前台服务、权限与设置）。按功能分包：`chat/`（对话区）、`work/`（干事区）、`settings/`、`task/`、`cap/`、`frontdesk/`、`privacy/`、`backup/`、`self/`、`selfcheck/`、`ui/`、`device/`、`knowledge/`、`skills/`、`memory/`、`files/`、`media/`、`pocket/`、`takeover/`、`setup/`、`shell/`、`a11y/`、`about/`、`i18n/`、`record/`、`diag/`。
- `core/`：纯 JVM Kotlin，不依赖 Android；提示词、主循环、工具调度、状态机、知识 / 记忆 / 技能、模型接入、运行记录、工作区路径规则。`core/build.gradle.kts` 构建，`core/src/test` 跑 JVM 测试。
- 依赖方向由 `PackageDependencyTest` 守着：`core/cap/<能力>` 只依赖 core 基础层，能力之间不互相引用，core 基础层不引用能力；只有装配层 `core/assembly/` 同时认识几种能力。
- App 的能力层 `app/cap/` 不引用界面与别的业务功能包（`PackageDependencyTest.appCapabilitiesDoNotKnowFeatures`）。

## 2. 任务与运行

- 一次干事是一条运行：`AgentLoop` 驱动模型调用、工具调用和收尾，步骤、集合、等待、批处理分别有 `AgentLoopBatch`、`EachRunner`、`BatchRunner` 等；每次运行由 `TaskTools`（`core/assembly/`）的 `toolDispatcher` 装配工具、能力和上下文，`RunAssembler` 负责按本任务提供的组展开。
- 运行的数据结构与持久化在 `core/run/`（`RunSpec`、`RunHandle`、`RunStore`、`Outbox`）；输入、插话、审批走 `RunInbox` 与 `Interaction`；子任务经 `ChildRuns`，来源用 `RunProvenance` 记。
- 前台（对话区的即时回答）在 `core/frontdesk/`：`FrontDesk`、`DeskBrain`、`DeskTools`、`DeskToolExecutor`、`DeskPrompt`、`DeskSurface` 等；发现需要动手时把工作交给干事区的一条运行（`DeskTaskPort`）。
- 运行记录在 `core/run/record/`（事件、指标、回放、脱敏），跟踪在 `core/run/trace/`；进程重启后的恢复在 `RunStore` 与 app 侧 `task/`。

## 3. 主循环与工具

- `AgentLoop` 每轮：拼上下文（`ContextBuilder`、`ContextLimits`、`ContextCompressor`、`HistoryPruner`）、调模型（`ModelRouter`、`RetryingChatModel`、`ModelCaller`）、执行工具（`ToolDispatcher`）、判定结局（`OutcomeJudge`、`Verifier`、`TaskState`）。
- 工具定义在 `core/tool/`（`ToolDef`、`AgentTool`、`Verb`、`ToolRegistry`、`ToolGroups`）；全集顺序在 `TaskTools.allTools()`，改名前旧名由 `LegacyNames` 认。工具调用统一经 `ActionPass` / `ActionExecutor`（`core/action/`）：风险分级与不可逆判定在 `core/safety/gate/`，确认在 `ConfirmationGate`；`SingleEntryTest` 守着只有执行入口能构造它。
- 屏幕相关：`core/screen/uistate/`（界面状态、`SurfaceLayer`、各类读屏 / 操作工具）、`core/screen/map/`（屏幕地图）、`core/screen/vision/`（看图定位）、`core/screen/observation/`（`Untrusted` 外部内容标记）、`core/screen/user/`（用户屏幕接管）。
- `core/tool/` 不引用 `core/screen/uistate/`（`PackageDependencyTest.toolEngineDoesNotKnowInterfaceState`）。

## 4. 能力

- 手机操作：`core/cap/phone/`（屏幕工具、`phone_run`、`do_each`、打开 App / 链接、系统动作、分享工作区文件、用户屏幕）；实现在 `app/cap/phone/`（无障碍服务、虚拟屏、内置 shell 经 `core/device/adb/` 与 `core/device/shell/` 的无线调试 / 配对）。
- 手机数据：`core/cap/phonedata/PhoneData.kt`（保留的数据种类 + 只读日历别名，见 [phone-data.md](phone-data.md)），实现在 `app/cap/phonedata/`。
- 只读日历：`core/cap/calendar/`（`CalendarReadTool`、`CalendarRead`、`CalendarAgenda`、`CalendarComposer`）。
- 设备文件：`core/cap/devicefiles/DeviceFilesCapability.kt`。
- 工作区文件：`core/workspace/`（`SandboxPaths`、`WorkspaceFileGate`、`AtomicFiles`、`DirQuota`、`FdSys` 等），App 侧文件层在 `app/cap/sandbox/`；没有 shell / 沙箱运行时。
- 自身工具：`core/self/`（`SelfTools`、`SelfConfig`、`SelfPort`）：查看状态、打开 Mika 页面 / 文件、通知、复制、打开链接、站点登录、设置开关。
- 自检：`core/selfcheck/`（`SelfCheck`、`SelfCheckRunner`、`SelfCheckReport`）。

## 5. 知识、技能、记忆与经验

- 内置知识在 `core/src/main/resources/knowledge/` 与 `skills/`，构建期由 `KnowledgeIndex` 校验并生成 `index.json`；读取与匹配在 `core/learn/knowledge/`（`KnowledgeStore`、`GuideCatalog`、`SiteMatch`、`BundledScripts`）。
- 记忆：`core/learn/memory/`（`MemoryStore`、`ProfileStore`、`MemoryExtractor`、`TaskMemoryStore`、`TaskMemoryIndex` 等）。
- 技能：`core/learn/skills/`（`PersonalSkills`、`SkillDrafter`、`SkillImport`、`SkillFollow`、`SkillRedactor` 等）。
- 路线回放：`core/learn/replay/`（`RouteRecorder`、`RouteMatcher`、`RouteSlots`、`Replayer`、`RouteStore`）。

## 6. 模型接入

- `core/model/`：`OpenAiCompatModel`、`AnthropicModel`、`GeminiModel`、`ResponsesModel`、`OpenKodo`；账号登录（`oauth/`、`chatgpt/`）与 Key 轮换（`KeyPoolManager`、`KeyRotation`）；决策模型在 `core/model/decision/`；用量与计价在 `core/model/usage/`。
- 网络与代理：`core/net/`（`JsonHttp`、`NetProxy`、`LocalHosts`、`RateLimitGovernor`）。路由与重试：`ModelRouter`、`Failover`、`ModelRetry`、`RetryPolicy`。

## 7. 定时与提醒

- `core/trigger/`：`Triggers`、`ConditionCheck`、`PlanEditor`、`ScheduleAdmin`、`ExecutionWindow`；`schedule_task` 工具在 `core/general/ScheduleTask.kt`。提醒的闹钟与通知送达在 app 侧（`TriggerAlarmReceiver`、`ReminderActionReceiver`）。

## 8. 提示词

- `core/src/main/resources/prompts/`：`system/`、`capabilities/`、`tools/`、`entries/`、`feedback/`、`roles/`、`persona/`；读取入口是 `core/prompt/` 的 `Prompts`、`Feedback`、`PersonaPrompt`。分层规则见 `prompts/README.md`。提示词表面金样在 `core/src/test/resources/prompt-surface/` 与 `loop-snapshots/`。

## 9. 数据与安全

- 隐私对话在 app 的 `privacy/` 与独立存储；工作区路径与文件闸门在 `core/workspace/`；出站链接策略在 `core/tool/LinkPolicy.kt`；运行记录脱敏在 `core/run/record/Redactor.kt`。
- 诊断与运行记录在 app 的 `diag/`、`record/`；备份在 `app/backup/`：最小备份（聊天、记忆、技能、计划、设置、干事线程），不备份隐私对话与工作区大文件。

## 10. 界面

见 [ui.md](ui.md)。
