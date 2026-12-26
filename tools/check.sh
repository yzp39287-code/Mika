#!/usr/bin/env bash
# CI 和本地共用的检查命令：CI 的每个 job 调一段，本地不带参数跑全部。
#   tools/check.sh            # 全部
#   tools/check.sh core app   # 只跑这几段：core | app
# 需要：core、app 要 JDK 17；app 另要 Android SDK。个人精简版不再有 Go/沙箱/CLI 契约检查。
set -euo pipefail
cd "$(dirname "$0")/.."

core() {
  ./gradlew :core:test --stacktrace
}

app() {
  # assembleDebug 验证单测碰不到的打包路径；设备测试只编译、不运行。
  ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin --stacktrace
  # 存量问题冻结在 app/lint-baseline.xml，只拦新增的错误级问题。
  ./gradlew :app:lintDebug --stacktrace
}

steps=("$@")
[ ${#steps[@]} -eq 0 ] && steps=(core app)
for s in "${steps[@]}"; do
  case "$s" in
    core|app) echo "== $s"; "$s" ;;
    *) echo "未知的检查段：$s（可选 core、app）" >&2; exit 2 ;;
  esac
done
