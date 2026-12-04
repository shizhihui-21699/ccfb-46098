#!/usr/bin/env bash
# 命令行演示：打印 7 个典型病例的分组结果与决策链路
set -euo pipefail
cd "$(dirname "$0")/.."

if [ -z "${JAVA_HOME:-}" ] && [ -x /opt/homebrew/opt/openjdk@21/bin/java ]; then
  export JAVA_HOME=/opt/homebrew/opt/openjdk@21
fi
export PATH="$JAVA_HOME/bin:$PATH"

gradle --offline --no-daemon -q compileJava || gradle --no-daemon -q compileJava
exec java -cp build/classes/java/main com.yibao.drg.DemoMain "${1:-data/rules}"
