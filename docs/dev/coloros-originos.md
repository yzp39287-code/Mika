# ColorOS / OriginOS 视觉兜底与保活说明

面向 OPPO Find X8 Ultra（ColorOS）与 iQOO Pad2（OriginOS）的个人精简版适配说明。免 Root、不绕过 `FLAG_SECURE`、不抄 OEM 私有截屏通道；品牌字面量只出现在 `core/device/DeviceProfile.kt` 的厂商族与资源映射里，代码按 `VendorFamily` 分支，文案在各语言的 `strings_*.xml`。

## 1. 统一屏幕捕获通道 `ScreenCaptureSource`

`app/cap/phone/a11y/ScreenCaptureSource.kt` 把「看屏/截图」收敛成一条 T0 → T3 的降级链，供读屏、任务主屏模式与视觉兜底共用：

| 级别 | 通道 | 前提 | 失败时 |
|---|---|---|---|
| T0 | 无障碍树（`Tree`） | 无障碍已授权且树够用 | 不截图，直接由树读屏 |
| T1 | 虚拟屏帧（`VirtualDisplayFrame`）/ 主屏 `AccessibilityService.takeScreenshot`（`MainScreenshot`） | 已有虚拟屏或主屏可截 | `Secure`/黑帧/超时 → T2 或交还用户 |
| T2 | `MediaProjectionCapture` 单帧 | 用户在前台点按并在系统同意页允许 | 未同意/被拒/超时 → 交还用户 |
| T3 | 可选 shell 截图（`Shell`） | 默认关闭；仅当用户显式允许且有内置助手 | 失败 → 交还用户 |
| 兜底 | `Handoff` | 总是可用 | 支付、密码、验证码、应用锁、安全页等交还用户，不反复重试 |

- 策略是纯函数 `CapturePolicy.plan(CaptureProbe)`：安全页（`secureWindow`）直接 `Handoff`；`treeAdequate` 时不再抓图；只有用户已同意才把 `MediaProjection` 排进候选；`shellAllowed` 默认 false。
- `ScreenCaptureSource.capture()` 按顺序尝试，每级**只试一次**（异常按"这一级没拿到"继续下一级），不重试同一级。
- `PrivacySession.active`（隐私对话解锁期间）时**一律不抓屏**，返回 `failure=privacy_active`，不调用任何通道。
- 诊断只写固定码与耗时：`screen_capture_source=<tree|virtual_display|accessibility_screenshot|media_projection|shell|handoff> elapsed_ms=<n> failure=<secure|privacy_active|unavailable>`，不记录画面内容。

### T2：MediaProjection 单帧兜底

- `MediaProjectionCapture`：只在前台 Activity 里由用户点按、系统同意页返回 `RESULT_OK` 后记下进程内同意；`createIntent` 只做标准 `createScreenCaptureIntent()`。
- `MediaProjectionService`：`foregroundServiceType="mediaProjection"`，前台通知走低重要性频道 `screen_capture`（`FOREGROUND_SERVICE_MEDIA_PROJECTION` 已在清单声明）；`VirtualDisplay` + `ImageReader` 抓到**一帧**立即释放并 `stopSelf`；隐私对话进行中直接拒绝并停止；用户从系统栏停止共享时按截不到处理。
- 入口在 `PhoneOpsScreen` 与 `PhoneSetupScreen` 的「保活与厂商设置 / 屏幕捕获兜底」（`ScreenCaptureGuide`），只显示一行，用户点了才会弹系统同意页；拒绝后保持未授权，不反复弹。

## 2. 无视觉模型时的本地 OCR 定位 `OcrLocator`

`app/cap/phone/a11y/OcrLocator.kt` 使用现有 ML Kit 中文 + 拉丁识别（`PhoneOcr`，本地运行，不联网）：

- `OcrLocator.best(lines, target, text)` 是纯函数：按「原文精确匹配（4 分）> 文本包含（3 分）> 目标片段包含（1–2 分）」挑一行，返回截图像素中心点、`source="ocr"`；置信度低于 `0.5` 时标 `confident=false`，不当作已证实的事实。
- 没有匹配、空目标、坐标缺失时返回 `null`，不编造位置；`locate(bitmap, target, text)` 识别失败也返回 `null`（由调用方交还用户或让模型改坐标/重识别）。
- 结果只进当次工具调用，不写记忆/日志；OCR 文本同样按不可信外部内容处理。

## 3. OEM 引导与配对阶段提示

- `ShellGrantHints` 按 `VendorFamily` 分支：`Oplus`（ColorOS/OxygenOS/realme UI）提示开发者选项「禁止权限监控」与侧载「受限设置」；`Vivo`（OriginOS/Funtouch）提示「USB 调试（安全设置）」、权限监控与受限设置；`Xiaomi` 保留「USB 调试（安全设置）」；其余给通用提示。
- `pairingHints()` 在配对阶段由 `ScreenCaptureGuide` 主动展示（不再只在授权失败后才出现）；`keepAliveHints()` 给出各族的自启动/后台耗电手动步骤；`ReminderOemGuidance` 继续按同一厂商族给出提醒的电池/自启动/通知/精确闹钟步骤（见 `plans` 页的指引弹窗）。
- 手动保活指引只写系统标准设置页 Intent（应用详情、电池优化、通知频道、精确闹钟授权），不硬编码 OEM 组件，也不声称"自启动已开启"（系统没有公开可检测 API）。

## 4. 平板（iQOO Pad2 / 宽屏）

- 双区（对话 / 干事）在宽屏复用 `AdaptiveLayout` 640/840 dp 与铰链分栏：Chat 为侧栏会话列表，Work 为 `WorkSidebar` + 内容（`WorkScreen`）；侧栏顶部是 `ZoneSwitch`。
- 本次 P6 未新增专属平板档案：通用宽屏逻辑已覆盖 Pad2 横竖屏；`ScreenCaptureGuide` 与 `WorkScreen` 在宽屏下用 `widthIn(max = ...)`/现有栅格避免超长行。真机需复核分屏、键盘、手势条与铰链。

## 5. 需要真机验证的点

1. ColorOS：无障碍树受限页面、自绘/WebView/游戏页的 T0/T1/T2 表现；`takeScreenshot` 被限或黑帧时 T2 兜底；受限设置/禁止权限监控/自启动/后台耗电引导是否与实际系统路径一致。
2. OriginOS（Pad2）：横竖屏、分屏、键盘弹出时底部双 Tab 隐藏与 Insets；后台高耗电/自启动步骤。
3. `FLAG_SECURE` 测试页：T0/T1/T2/T3 都拿不到画面，直接交还用户。
4. MediaProjection：首次/每次同意、拒绝、从系统栏停止共享、隐私对话期间拒绝启动；单帧后服务确实停止（无长驻通知）。
5. OCR：中文/英文标签的精确/包含匹配与低置信度提示；无视觉模型时定位失败能明确交还用户。
