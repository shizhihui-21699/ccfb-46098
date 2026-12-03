#!/usr/bin/env bash
# 运行 DRG 分组服务 CLI / HTTP 服务。
# 用法:
#   ./run.sh selftest                运行内置规则自检
#   ./run.sh demo                    运行内置演示病例
#   ./run.sh group samples/case01_stroke_mcc.json
#   ./run.sh batch samples/cases     批量分组目录下所有 JSON
#   ./run.sh serve 8080              启动 HTTP 服务
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [[ -z "${JAVA_HOME:-}" ]]; then
  for c in /opt/homebrew/opt/openjdk@17 /opt/homebrew/opt/openjdk@21 /usr/lib/jvm/default-java; do
    if [[ -x "$c/bin/java" ]]; then JAVA_HOME="$c"; break; fi
  done
fi
JAVA="$JAVA_HOME/bin/java"
CP="$ROOT/build/classes"
if [[ ! -d "$CP" ]]; then
  "$ROOT/build.sh"
fi
exec "$JAVA" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
  -cp "$CP" com.medical.drg.cli.DrgCli "$@"
