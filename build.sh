#!/usr/bin/env bash
# 简化版国家 DRG（CHS-DRG 思路）住院病例分组服务 —— 零第三方依赖构建脚本
# 要求 JDK 17+；不依赖 Maven/Gradle、不联网。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [[ -z "${JAVA_HOME:-}" ]]; then
  for c in /opt/homebrew/opt/openjdk@17 /opt/homebrew/opt/openjdk@21 /usr/lib/jvm/default-java /usr; do
    if [[ -x "$c/bin/javac" ]]; then JAVA_HOME="$c"; break; fi
  done
fi
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"
if [[ ! -x "$JAVAC" ]]; then
  echo "未找到 javac，请安装 JDK 17 或更高版本，或设置 JAVA_HOME。" >&2
  exit 1
fi

BUILD="$ROOT/build/classes"
rm -rf "$ROOT/build"
mkdir -p "$BUILD"
find "$ROOT/src/main/java" -name '*.java' > "$ROOT/build/sources.txt"
"$JAVAC" -encoding UTF-8 -source 17 -target 17 -Xlint:all -d "$BUILD" @"$ROOT/build/sources.txt"
cp -R "$ROOT/src/main/resources/." "$BUILD/"
echo "BUILD OK -> $BUILD"
"$JAVA" -version 2>&1 | head -1
