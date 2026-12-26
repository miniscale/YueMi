#!/usr/bin/env bash
set -euo pipefail

# runner 关停时后续 step 可能不再执行，在构建期间只记录资源统计，不打印进程参数。
df -h .
if command -v free >/dev/null; then
  free -h -s 60 &
  monitor=$!
  trap 'kill "$monitor" 2>/dev/null || true' EXIT
fi

# Kotlin 默认会另起一个继承 Gradle 堆上限的 JVM。共用堆时为编译器类多留元空间，
# 并限制单机 worker，避免 R8 和 lintVital 同时争用内存；不同变体仍在独立机器并行。
./gradlew "$@" --build-cache --no-daemon --no-parallel --max-workers=1 \
  -Pkotlin.compiler.execution.strategy=in-process \
  '-Dorg.gradle.jvmargs=-Xms256m -Xmx6g -XX:MaxMetaspaceSize=1g -XX:+UseParallelGC -Dfile.encoding=UTF-8'
