#!/usr/bin/env bash
set -euo pipefail

# runner 关停时后续 step 可能不再执行，在构建期间只记录资源统计，不打印进程参数。
df -h .
if command -v free >/dev/null; then
  free -h -s 60 &
  monitor=$!
  trap 'kill "$monitor" 2>/dev/null || true' EXIT
fi

# 单个 worker 仍可能启动独立的 Lint JVM，和 R8 用过的堆叠加。让 Kotlin、R8、
# Lint 在 JDK 25 上串行复用同一个堆；不同变体仍在独立机器并行。
./gradlew "$@" --build-cache --no-daemon --no-parallel --max-workers=1 \
  -Pkotlin.compiler.execution.strategy=in-process \
  -Pandroid.experimental.runLintInProcess=true \
  '-Dorg.gradle.jvmargs=-Xms256m -Xmx6g -XX:MaxMetaspaceSize=1g -XX:+UseParallelGC -Dfile.encoding=UTF-8'
