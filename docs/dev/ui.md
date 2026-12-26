# 界面与可见性

按代码现状写的界面说明。P5 个人精简版删除了浏览器、终端、悬浮胶囊、默认数字助理、AI 电话 / 语音相关页面、小应用、内容更新 / Star 弹窗等；这里只写保留的界面。页面集合以代码里 `Route` 枚举（`app/ui/Navigation.kt`）和 `AndroidManifest.xml` 里登记的 Activity 为准，`UiPagesDocumentedTest` 守着每页都在文档里出现。

## 页面表

| 页面（`Route` / Activity） | 入口与说明 |
|---|---|
| `Route.Chat`（`MainActivity`） | 对话区根页面，`app/chat/ui/ChatScreen.kt`。纯聊天：历史、引用、附件、项目、权限内的人格与记忆；不在对话里装配干活的能力。 |
| `Route.Work` | 干事区根页面，`app/work/ui/WorkScreen.kt`：今天（只读日历）、在办 / 排队、即将到来的提醒、最近完成，底部一条交给干事的输入。 |
| `Route.Settings` | 设置首页，`app/settings/ui/SettingsScreen.kt`，按卡片分组（模型、手机操作与权限、隐私、备份、关于等）。 |
| `Route.Memory`、`Route.Skills` | 记忆 / 技能页（同在一个页面文件里），`app/chat/ui/` 与设置入口。 |
| `Route.Plans` | 提醒与计划：固定提醒、定时任务、执行记录，`app/task/` 与 `app/cap/calendar/` 提供数据。 |
| `Route.Files` | 文件库，`app/files/ui/FileLibraryScreen.kt`：已保存消息的附件与工作区文件，可预览、分享、加入会话草稿。 |
| `Route.PhoneSetup` | 手机操作设置向导（`app/setup/`）：无线调试、配对、内置 shell、无障碍与权限。 |
| `Route.Models`、`Route.Usage` | 模型服务商 / 模型配置与 Token 用量；保留 OpenKodo 等预设。 |
| `Route.Persona` | 人格设置：风格选项 + 自定义指令，进系统提示词的 `<persona>` 块。 |
| `Route.Welcome`、`Route.ModelSetup` | 首次上手：欢迎页与配置模型。 |
| `Route.About`、`Route.License` | 关于（版本、构建号、许可说明）与许可证页。 |
| `Route.Run`、`Route.Report`、`Route.Playback`、`Route.Source` | 任务结果、运行过程时间线、回放与回答来源页。 |
| `PrivacyChatActivity` | 独立窗口的隐私对话：密码锁、独立存储、`FLAG_SECURE`，不备份、不进普通对话侧栏。 |
| `FileViewerActivity` | 文件查看页，`app/ui/viewer/FileViewerActivity.kt`，独立 Activity，别处也能用 `FileViewer.open` 打开。 |
| `TakeoverActivity` | 用户接管页：需要用户亲自操作的步骤在这里完成。 |
| `ScreenOffFocusActivity` | 熄屏 / 锁屏时保持内部屏亮的辅助页（`app/cap/phone/shell/`）。 |
| `SelfCheckTargetActivity` | 兼容性自检用的 Mika 测试页（只有 shell 身份能打开）。 |
| `SelfNotificationActivity` | 自身通知的落点，收下就结束，不画界面（`UiPagesDocumentedTest.NOT_A_PAGE`）。 |

## 主题与组件

- 颜色（浅色 / 深色 / 跟随系统，强调色可换）、字号、尺寸、圆角、动效令牌在 `app/ui/theme/`：`Theme.kt`（`MikaTheme`）、`Colors.kt`、`Tokens.kt`；背景图片在 `SkinImage.kt`、`SkinAccent.kt`。
- 通用组件在 `app/ui/components/`：`Surfaces.kt`、`Controls.kt`、`FocusTarget.kt` 等。弹窗、底部面板、输入框、按钮用 `MikaDialog`、`MikaSheet`、`MikaTextField`、`MikaButton`，不在页面里直接用 Material 原件（`RepoRulesTest.pagesUseMikaComponents` 守着）。
- 页面整体样式由 `Route.style` 定两种之一：`PageStyle.PlainList`（浅灰页、纯白分组）或 `PageStyle.Own`（对话、运行过程这类页面自己定）；`MikaRoot` 统一套上。新增页面必须在枚举与样式穷举表里登记。
- 列表的空 / 读取中 / 失败三种状态用统一组件，操作失败的提示用 `NoticeBanner`。

## 导航

- `app/ui/MainActivity.kt`、`app/ui/Navigation.kt`、`app/ui/zone/DualZoneShell.kt`：两个一级区——对话（根页面 `Route.Chat`）和干事（根页面 `Route.Work`）；其余页面压进当前区的页面栈 `NavStack`（`PageStates` 按区保存）。
- 手机（< 640dp 宽或 < 480dp 高）底部显示「对话 / 干事」双 Tab（`ZoneTabBar`）；平板（≥ 640dp 宽且 ≥ 480dp 高）左栏是常驻侧栏，右侧是当前区内容。
- 返回键与页面上的返回按钮走同一个 `NavStack.back`；区内有子页先回上一页，干事区根页面按返回切回对话区，对话区根交回系统或打开抽屉。
- 跨区只有显式按钮：对话里「交给干事」经确认后派单并切到干事区对应线程；干事里「问 Mika」把问题预填进对话区新对话的输入框，不自动发送。
- 通知 / 深链按 `ConversationStore.zone(id)` 落区：work 落干事区对应线程，chat 或缺省落对话区，隐私对话编号（`pv_`）一律忽略。

## 侧栏与对话区

- 侧栏（`app/chat/ui/ChatDrawer.kt`、`DrawerNav.kt`、`DrawerStyles.kt`、`ChatWithDrawer.kt`）：对话列表、进行中、项目、置顶、最近、搜索；只列对话区的普通对话，work 线程不进对话侧栏。
- 对话页（`app/chat/ui/ChatScreen.kt`、`ChatComposer.kt`、`ChatCopy.kt`）：顶栏、消息、引用、附件与输入栏；空对话示例来自 `assets/chat/empty_ideas.json`，只出手机上装了的 App 和保留能力的示例。
- 会话草稿、引用、附件由 `ChatViewModel` 按对话编号保留（`app/chat/`），切对话时保存和恢复；附件由 `ChatAttachments.kt`、`AttachSources.kt` 处理，系统分享支持多文件并在超限时提示。
- 长按对话或消息弹出原地菜单（`ConversationMenu.kt`、`MessageMenu.kt`）：改名、置顶、归档、删除、复制、引用、选择文字等；不做删除功能之外的新动作。
- 前台回复与任务卡片（`DeskExchange.kt`、`ChatReduce.kt`、`DeskTaskCard.kt`）：对话里 Mika 的回复原文、需你处理时的按钮、办完的汇报；小画面（`AgentPip.kt`）在对话页悬浮显示 Mika 正在操作的虚拟屏，可拖动、可关闭。

## 干事区

- `app/work/WorkCenter.kt`、`app/work/ui/`：入口与详情包括今天（只读日历 `app/cap/calendar/`）、定时 / 提醒、任务详情（停止 / 继续 / 查看过程 / 问 Mika / 设为提醒 / 接着说）、最近完成。
- 任务结果、运行过程、回放、来源页在 `app/task/ui/` 与 `app/chat/ui/SourceScreen.kt`；运行过程只读、按运行记录重读。

## 通知

- 任务进行、需要接管、需要回答、结果都有通知；接管 / 提醒动作按钮在通知上（`TriggerAlarmReceiver`、`ReminderActionReceiver`）。
- 通知频道由 `TaskService` 建；通知没允许或频道被调低时，设置首页与手机操作页给入口，不挡任务（`Prerequisites`、`SystemStatusMonitor`）。通知权限在 设置 › 权限 页里。

## 设置与其它页

- 设置首页（`SettingsScreen.kt`）：模型、手机操作与权限、隐私、备份与数据、高级、关于等卡片；子页在 `SettingsSubPages.kt`、`PhoneOpsScreen.kt`、`AppPaceScreen.kt`、`PermissionsScreen.kt`、`AdvancedSection.kt`。
- 设置搜索：`SettingsSearchIndex.kt`、`SettingsNavigation.kt`、`SettingsSearchUi.kt`，索引覆盖设置子页与功能入口；`SettingsFocusKey` 与 `FocusTargetHost` 负责定位高亮。
- 模型与用量（`app/settings/ui/models/`、`Route.Usage`）：服务商 / 模型 / 思考强度与 Token 用量；图片、视频、语音模型页随对应能力删除。
- 关于页（`app/about/ui/AboutScreen.kt`、`AboutCopy.kt`）：版本号、Beta 标记、构建号、许可说明；不检查更新、不弹求 Star。许可证页列出第三方组件与 Apache-2.0 原文（`assets/licenses/`）。
- 兼容性自检（`app/selfcheck/ui/SelfCheckScreen.kt`）：`core/selfcheck/` 的 `SelfCheckRunner` 逐项跑设备、权限、内置助手、虚拟屏、读屏与操作等并生成可复制报告；测试页 `SelfCheckTargetActivity` 只有 shell 身份能打开（`ManifestProvidersTest` 守着）。运行环境 / 浏览器 / 沙箱相关自检项随对应能力删除。
- 首次上手：`app/setup/ui/WelcomeScreen.kt` → 配置模型 → 手机操作向导（可跳过），记下上手进度。

## 界面语言

- 界面文字都是安卓字符串资源，保留英文（默认，`res/values/`）、简体中文（`res/values-zh/`）、繁体中文（`res/values-b+zh+Hant/`）三套；`AppLanguage` 与 `locales_config.xml` 只列这三种。
- 各份条目与英文一一对应（`StringResourcesTest` 核对条目与占位符）；界面以外算文字的地方用 `tr` / `trPlural`（`app/i18n/UiText.kt`），工具说法按 `Verb` 查资源（`ToolLabels`）。
- 只翻界面：内置 App 知识、技能、提示词照旧是中文；模型写的回答、提问、标题跟着用户说话的语言。
