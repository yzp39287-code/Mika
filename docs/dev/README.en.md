# Developer docs

[简体中文](README.md) | English

For people who want to read or change the code, or add knowledge. For building and opening PRs, read the [contributing guide](../../.github/CONTRIBUTING.md) first. User docs are [one level up](../README.en.md).

> The slim personal edition removed browser, sandbox runtime, messaging channels, MCP / remote access, AI calls / voice, mini apps, plugins, proactive notification learning and Root / Shizuku. Only docs for the retained parts are listed here.

## Read first

| Doc | What it covers |
| --- | --- |
| [architecture.md](architecture.md) | The overall structure as the code stands, with class names and file paths: main loop, tools, phone control, workspace, models, knowledge and skills, prompts (Chinese) |
| [capabilities.md](capabilities.md) | Capability modules: general tools, phone control, phone data, read-only calendar, device files, self tools, workspace (Chinese) |
| [ui.md](ui.md) | UI and visibility: page table, navigation, chat zone, work zone, notifications, settings, app language (Chinese) |

## Writing knowledge and skills

| Doc | What it covers |
| --- | --- |
| [knowledge-format.en.md](knowledge-format.en.md) ([简体中文](knowledge-format.md)) | Format of built-in app knowledge (`APP.md`), website knowledge (`SITE.md`) and skills (`SKILL.md`) |

## Topic notes

| Doc | What it covers |
| --- | --- |
| [phone-data.md](phone-data.md) | Retained phone data reads: device, apps, usage, system settings, clipboard and more; calendar is read-only (Chinese) |
| [main-screen.md](main-screen.md) | Taking over an app on the user's screen and handing it back when done (Chinese) |
| [app-access.md](app-access.md) | App access rules, user-initiated sharing and the limits of the standard phone tools (Chinese) |
| [foldables.md](foldables.md) | Foldable layout rules, hinge avoidance, state continuity and device acceptance (Chinese) |
| [persona.md](persona.md) | Named custom instructions (persona): prompt position, storage, per-chat binding and safety boundaries (Chinese) |
| [account-signin.md](account-signin.md) | Signing in to model providers with an account (no key), and what is deliberately left out (Chinese) |
| [chatgpt-signin-check.md](chatgpt-signin-check.md) | Walking through "Sign in with ChatGPT" on a computer with the app's own code, before trying it on a phone (Chinese) |
| [model-groups.md](model-groups.md) | Model groups: several models for one role, picked by a strategy, falling over to the next on failure (Chinese) |
| [adb-logs.md](adb-logs.md) | Reading full run logs from a USB-connected phone with the Mika Logs build (Chinese) |
| [release.md](release.md) | Cutting a release: version bump, signed APKs, GitHub release (Chinese) |

## Elsewhere in the repo

- [`docs/experience/README.md`](../experience/README.md): project experience notes — signals, mechanisms and verification status for classes of issues we hit (Chinese).
- Contribution and repo rules are in the [contributing guide](../../.github/CONTRIBUTING.md); the mechanical checks live in `core/src/test/kotlin/com/wangzan101/mika/core/RepoRulesTest.kt`.
