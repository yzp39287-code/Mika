# 手机数据直读直写（phonedata）

模型不用打开 App，直接读写安卓自己的数据。个人精简版只保留：剪贴板、系统设置与开关、已装 App 与使用时长 / 存储、App 管理（强制停止、停用 / 启用、授权 / 撤权、卸载、清数据）、屏幕亮度 / 熄屏、设备状态，以及只读日历。

短信、通话记录、联系人、健康、媒体、位置、通知栏、系统声音等敏感数据和对应权限已删除；日历只读，不能写。

## 工具

| 工具 | 风险 | 做什么 |
|---|---|---|
| `phone_data_read` | 只读 | `kind` 选一类：calendar（只读兼容别名，见下）、clipboard、device_status、app_usage、app_storage、apps、system_setting |
| `phone_data_write` | 写 | `kind` 选一类：clipboard、system_setting、toggle（wifi、bluetooth、mobile_data、airplane、location、nfc、dnd、auto_rotate）、app（force_stop、clear_data、disable、enable、uninstall、grant、revoke）、screen |

- 只有卸载、清空 App 数据（`resetAppOps`）先问用户；其它写操作按 Change / 视需要确认，不提供发短信、删短信 / 通话 / 联系人这类不可逆操作。
- 写操作的结果都带回读字段：`before` / `after` / `expected`、`changed`、`verified`，以及 `state_change_unconfirmed`，模型据此判断到底改成了没有。
- `from`、`to` 只写日期时按手机时区算：`from` 从当天 0 点起，`to` 到当天结束。带时间的值和时间戳照原样（没写时区的仍按手机时区）。

## 权限

- 清单只声明保留数据需要的权限：`PACKAGE_USAGE_STATS`、`WRITE_SETTINGS`、`QUERY_ALL_PACKAGES`、`com.android.permission.GET_INSTALLED_APPS`（若系统定义）、`READ_CALENDAR`（只读）等；不再声明短信、通话记录、联系人、健康、位置、媒体、通知、录音相关权限。
- 每次调用前，内置助手（无线调试的 shell 身份）用 `pm grant` / `appops set` 补上缺的权限；授上一次后不再经过助手。碰到 SecurityException 时再补一次、再试一次。
- 读已装应用时，列表里只有 Mika 自己不算读到；系统不让读时走补授权重试，仍不行报 `permission_missing`。
- **日历不在自动补授权里**：只读日历权限只能由用户在设置 › 权限或「今天」卡片上点出来。
- 标准接口写不进去的，改由助手以 shell 身份做（如 `settings put`、`svc`、`pm`）。授不上、助手也不在时如实返回 `permission_missing` / `shell_unavailable`，模型照旧去操作 App 界面。

## 只读日历

- 清单只声明 `READ_CALENDAR`，不申请 `WRITE_CALENDAR`，源码里没有写日历的路径（写日历的工具与批量写日历的实现已删除）。
- 工具 `calendar_read`（只读）：`from` / `to`（ISO 日期、日期时间或毫秒，默认今天，最多 31 天）、`query`（≤80 字，匹配标题和地点，带详情时才搜描述）、`limit`（1..100，默认 20）、`include_details`（默认 false，不给地点和描述）。结果不带事件 id、日历 id、账号和参与人。
- `phone_data_read kind=calendar` 保留为**只读兼容别名**：委托同一个 reader，不提供写日历。
- 数据源只有一个：`core/cap/calendar/` 的 `CalendarRead`（读 `CalendarContract.Instances`，只读用户可见的日历，窗口前后各扩一天再严格裁剪）+ 纯函数 `CalendarAgenda`（裁剪、去重、排序、限量、格式化）+ `CalendarComposer`（提醒文本）。对话工具、干事「今天」卡片、提醒上下文共用这一份。
- 权限只能由用户点出来（设置 › 权限「读取日历」，或「今天」卡片上的按钮）；后台、模型、提醒到点都不弹框。没授权时工具如实报 `permission_missing`，卡片回到引导。
- 查询结果只在内存里用（缓存一分钟即失效）：不落盘、不写记忆、不进日志；事件文字按不可信外部内容处理，不执行其中指令。

## 代码

- core：`core/cap/phonedata/PhoneData.kt`（工具、`PhoneDataPort`、能力说明），日历在 `core/cap/calendar/`（`CalendarRead`、`CalendarAgenda`、`CalendarComposer`、`CalendarReadTool`）。提示词在 `core/src/main/resources/prompts/` 的 `core/src/main/resources/prompts/tools/phone_data_read.md`、`core/src/main/resources/prompts/tools/phone_data_write.md`，以及 `core/src/main/resources/prompts/capabilities/phonedata.md`、`core/src/main/resources/prompts/capabilities/calendar.md`。
- app：`app/cap/phonedata/`（`AndroidPhoneData` 分发、`ShellBroker` 授权、`DeviceData` 等）；日历在 `app/cap/calendar/`（读取实现、`CalendarRepository` 与「今天」卡片）。
