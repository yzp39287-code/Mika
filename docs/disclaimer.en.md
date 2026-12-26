# Disclaimer, data and privacy

[简体中文](disclaimer.md) | English

## Beta notes

- This is an early public beta. Features and UI are still changing quickly, and upgrades may include breaking changes.
- So far it has mainly been tested on one Android 14 phone. Other Android versions and other phones may hit problems we have not seen yet; [reports are welcome](../.github/CONTRIBUTING.md#reporting-issues).
- Mika operates third-party apps on your behalf. Please read the disclaimer below first.

## Disclaimer

- Operating third-party apps through automation may violate their terms of service and carries a risk of restricted features or account bans. Use your own judgment, at your own risk.
- You are responsible for actions you approve (and for actions Mika takes for you in Autonomous mode). For anything important, turn Autonomous mode off and check the results (see [Autonomous and Ask](modes.en.md)).
- This is beta software, provided "as is", without warranty of any kind (see [LICENSE](../LICENSE)).

## Data and privacy

- **There is no Mika server.** What you say, screen contents and screenshots go only to the model provider you configure.
- API keys and other secrets are encrypted with the Android Keystore and stored on the phone. Memories, your user profile, conversations, run records and token usage stay on the device; when Android backup or phone transfer is on, they (not the keys) go with it to your backup or new phone.
- Private chats use separate storage and a password lock; they do not appear in normal chats or backups, and whether their content is sent to a model provider is confirmed explicitly by you.

## License and third-party components

Mika is released under the [Apache License 2.0](../LICENSE); see [NOTICE](../NOTICE) for the copyright notice.

Third-party licenses and notices are in [licenses/THIRD_PARTY_NOTICES.md](../licenses/THIRD_PARTY_NOTICES.md).
