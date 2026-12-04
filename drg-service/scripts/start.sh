#!/usr/bin/env bash
# 启动 DRG 分组服务
# 用法: ./scripts/start.sh [端口] [规则目录]
set -euo pipefail

PORT="${1:-18901}"
RULE_DIR="${2:-data/rules}"

# 优先使用 JAVA_HOME，其次尝试 Homebrew JDK21
if [ -z "${JAVA_HOME:-}" ]; then
  if [ -x /opt/homebrew/opt/openjdk@21/bin/java ]; then
    export JAVA_HOME=/opt/homebrew/opt/openjdk@21
  fi
fi
export PATH="$JAVA_HOME/bin:$PATH"

cd "$(dirname "$0")/.."

if [ ! -d build/classes/java/main ]; then
  echo "[start] 首次运行，先编译..."
  gradle --offline --no-daemon -q compileJava || gradle --no-daemon -q compileJava
fi

exec java -Ddrg.rule.dir="$RULE_DIR" \
     -cp build/classes/java/main \
     com.yibao.drg.server.DrgServer "$PORT"
