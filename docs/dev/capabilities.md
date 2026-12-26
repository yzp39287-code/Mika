# 能力模块

各能力的一次运行里由三样东西组成：一份提示词说明（`core/src/main/resources/prompts/capabilities/`）、一组工具（`core/tool/` 里的 `AgentTool`，顺序见 `TaskTools.allTools()`）、以及 app 侧的实现（`app/cap/`）。工具只在本任务提供了那项能力时发给模型；说明和工具出自同一个判断（`PromptEnv`、`SystemPrompt`）。

P5 个人精简版删除了网页 / 内置浏览器、Linux 沙箱运行时、消息渠道、MCP / 远程、AI 电话 / 语音、图片 / 视频 / TTS 生成、转写、小应用、插件、通知主动学习、Root / Shizuku。下面只列保留的能力。

## 通用工具（general）

不属于哪块屏的工具一直都在，说明在 `prompts/capabilities/general.md`：
`wait`、`view_past_screens`、`view_user_screen`、`ask_user`、`request_confirmation`、`hand_to_user`、`handle_obstacle`、`end_not_done`、知识 / 技能（`knowledge_search`、`knowledge_read`、`skill_search`、`skill_read`、`skill_save`、`skill_import`）、记忆（`memory_search`、`memory_save`、`memory_edit`、`profile_edit`）、`history_read`、`schedule_task`、`spawn_agent`、任务记忆（`task_memory_search`、`task_memory_timeline`、`task_memory_step`），以及自身工具与设置工具（见下）。

`general.md` 不点名任何能力的工具（`PromptLayoutTest.generalNamesNoCapabilityTool` 守着）。

## 手机操作（phone）

`core/cap/phone/`：屏幕工具（`phone_*`，读屏、点按、滑动、输入、按键、看图定位、诊断），列出 / 打开 App、`phone_run`、`do_each`、系统动作（闹钟、计时器）、分享工作区文件（`phone_share_*`）、用户屏幕接管（`phone_take_user_app`、`phone_present_to_user`）。
实现在 `app/cap/phone/`：无障碍读屏与操作、虚拟屏（`AgentDisplay`）、内置无线调试 / ADB 助手（`app/shell/`、`core/device/adb/`、`core/device/shell/`）。没有 Root、没有 Shizuku。提示词在 `capabilities/phone.md`、`capabilities/app-access.md`（用户禁用了某些 App 时的规则）、`capabilities/handover.md`、`capabilities/inline-screen.md`、`capabilities/groups.md`、`capabilities/batch.md` 与各 `tools/` 说明。

## 手机数据（phonedata）

`core/cap/phonedata/PhoneData.kt`：`phone_data_read` 只读查询保留的数据种类（设备 / 应用 / 使用时长 / 系统设置 / 剪贴板等；日历只读）。短信收发、通话记录、联系人读写、健康、媒体、通知、系统声音等敏感数据及其权限已删除。提示词在 `capabilities/phonedata.md`，说明见 [phone-data.md](phone-data.md)。

## 只读日历（calendar）

`core/cap/calendar/`：`calendar_read` 只读查询日历（`CalendarReadTool`、`CalendarRead`）；不能写日历。说明在 `capabilities/calendar.md`、`core/src/main/resources/prompts/tools/calendar_read.md`。

## 设备文件（device_files）

`core/cap/devicefiles/DeviceFilesCapability.kt`：`list_device_files`、`search_device_files`、`copy_device_file`、`update_device_directory_description`；经 App 侧获得授权的目录读写。提示词在 `capabilities/device_files.md`。

## 自身工具（self）

`core/self/SelfTools.kt`、`SelfConfig.kt`：`mika_status`、`mika_open_screen`、`mika_open_file`、`mika_notify`、`mika_copy`、`mika_user_page`、`mika_confirm_login`，以及 `settings_list`、`settings_set`。说明在 `prompts/tools/mika_*.md`、`settings_*.md` 与 `skills/configure-mika/SKILL.md`。

## 工作区文件与附件

`core/workspace/` 管工作区路径、文件闸门与配额（`SandboxPaths`、`WorkspaceFileGate`、`AtomicFiles`、`DirQuota`）；app 侧文件层在 `app/cap/sandbox/`（`SandboxDirs`、`WorkspaceKey`、`Attachments`、`SharedFile` 等）。没有 shell 命令执行，也没有内置沙箱运行时；附件由聊天页与文件库带入。

## 交接与其它规则

- `capabilities/groups.md`：哪些组收着、从哪个入口进。
- `capabilities/handover.md`：有屏的组展开后才能交给用户，以及下单 / 发送前的核对。
- `capabilities/inline-screen.md`：动作结果自带屏幕时怎么读它。
- `capabilities/batch.md`：一次多步（`do_steps`）与 `do_each` 的规则。
- `capabilities/app-access.md`：应用访问规则，接在手机一段后面。
