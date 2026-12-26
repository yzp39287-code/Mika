# 开发文档

简体中文 | [English](README.en.md)

写给想读代码、改代码、补知识的人。怎么构建、怎么提 PR，先看[贡献指南](../../.github/CONTRIBUTING.zh-CN.md)。用户文档在[上一级](../README.md)。

> 个人精简版删掉了浏览器、沙箱运行时、消息渠道、MCP / 远程、AI 电话 / 语音、小应用、插件、通知主动学习、Root / Shizuku 等模块；这里只列保留部分对应的文档。

## 先读

| 文档 | 讲什么 |
| --- | --- |
| [architecture.md](architecture.md) | 按代码现状写的整体结构，带类名和文件路径：主循环、工具、手机操作、工作区、模型、知识与技能、提示词 |
| [capabilities.md](capabilities.md) | 能力模块：通用工具、手机操作、手机数据、只读日历、设备文件、自身工具、工作区 |
| [ui.md](ui.md) | 界面与可见性：页面表、导航、对话区、干事区、通知、设置、界面语言 |

## 写知识和技能

| 文档 | 讲什么 |
| --- | --- |
| [knowledge-format.md](knowledge-format.md)（[English](knowledge-format.en.md)） | 内置 App 知识（`APP.md`）、网站知识（`SITE.md`）和技能（`SKILL.md`）的格式 |

## 专题说明

| 文档 | 讲什么 |
| --- | --- |
| [phone-data.md](phone-data.md) | 保留的手机数据读取：设备、应用、使用时长、系统设置、剪贴板等；日历只读 |
| [main-screen.md](main-screen.md) | 接手用户屏幕上的 App、做完放回用户屏幕 |
| [app-access.md](app-access.md) | 应用访问规则、主动分享授权与标准手机工具的限制边界 |
| [foldables.md](foldables.md) | 折叠屏布局规则、铰链避让、状态连续性与设备验收 |
| [persona.md](persona.md) | 人格（可命名的自定义指令）：提示词位置、存储、对话绑定与安全边界 |
| [account-signin.md](account-signin.md) | 用账号登录模型服务商（不填 Key）的设计，以及明确不做的部分 |
| [chatgpt-signin-check.md](chatgpt-signin-check.md) | 上手机之前，在电脑上用 App 同一套代码走一遍「用 ChatGPT 登录」 |
| [model-groups.md](model-groups.md) | 模型组：一个用途配多个模型，按策略选用、失败时换下一个 |
| [adb-logs.md](adb-logs.md) | 用 Mika Logs 检查包在 USB 连接的手机上读取完整运行日志 |
| [release.md](release.md) | 发版：改版本号、出签名包、发布到 GitHub |

## 仓库里别处的开发文档

- [`docs/experience/README.md`](../experience/README.md)：项目经验，排查过的几类问题各有什么信号、是什么机制、验证到什么程度。
- 贡献与仓库规则见 [贡献指南](../../.github/CONTRIBUTING.zh-CN.md)；仓库规则的机械检查在 `core/src/test/kotlin/com/wangzan101/mika/core/RepoRulesTest.kt`。
