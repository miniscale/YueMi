#!/usr/bin/env bash
set -euo pipefail
# 仅使用本地缓存编译真实分页器、会话定义和原测试；实体替身不覆盖 Room/Android 集成。
cd "$(dirname "${BASH_SOURCE[0]}")/.."
cache_root=/c/Users/minis/.gradle/caches/modules-2/files-2.1
pick_jar() {
    local jar
    for jar in "$cache_root/$1/$2/$3"/*/"$2-$3.jar"; do
        if test -f "$jar"; then cygpath -w "$jar"; return; fi
    done
    printf 'Missing cached jar: %s/%s/%s\n' "$1" "$2" "$3" >&2
    return 2
}
compiler=$(pick_jar org.jetbrains.kotlin kotlin-compiler-embeddable 2.4.21)
stdlib=$(pick_jar org.jetbrains.kotlin kotlin-stdlib 2.4.21)
reflect=$(pick_jar org.jetbrains.kotlin kotlin-reflect 1.6.10)
script_runtime=$(pick_jar org.jetbrains.kotlin kotlin-script-runtime 2.4.21)
annotations=$(pick_jar org.jetbrains annotations 23.0.0)
coroutines=$(pick_jar org.jetbrains.kotlinx kotlinx-coroutines-core-jvm 1.11.0)
coroutines_test=$(pick_jar org.jetbrains.kotlinx kotlinx-coroutines-test-jvm 1.11.0)
junit=$(pick_jar junit junit 4.13.2)
hamcrest=$(pick_jar org.hamcrest hamcrest-core 1.3)
compiler_cp="$compiler;$stdlib;$reflect;$script_runtime;$annotations;$coroutines"
test_cp="$stdlib;$coroutines;$coroutines_test;$junit;$hamcrest;$annotations"
mkdir -p app/build/timeline-pager-probe
run_dir=$(mktemp -d "$(pwd)/app/build/timeline-pager-probe/run-XXXXXXXX")
mkdir -p "$run_dir/classes"
# 时间线只编译真实领域 DTO，不再提供 ReadRecordSession 实体或替身。
# 仅保留真实 Loader 与测试读取的三个 Book 字段，默认值和可变性与真实实体一致。
cat > "$run_dir/Book.kt" <<'KOTLIN'
package io.legado.app.data.entities

// 局部 JVM 最小实体替身：不覆盖完整 Book、数据库映射或 Android 行为。
data class Book(
    var name: String = "",
    var author: String = "",
    var durChapterTitle: String? = null
)
KOTLIN
sources=(
    app/src/main/java/io/legado/app/domain/model/ReadTimelinePager.kt
    app/src/main/java/io/legado/app/domain/model/ReadTimelineSession.kt
    app/src/test/java/io/legado/app/ui/book/readRecord/ReadTimelinePagerTest.kt
    app/src/test/java/io/legado/app/ui/book/readRecord/ReadRecordTimelineTest.kt
    app/src/main/java/io/legado/app/help/ScriptCachePolicy.kt
    app/src/test/java/io/legado/app/help/ScriptCachePolicyTest.kt
    app/src/main/java/io/legado/app/data/repository/ReadRecordMetadataLoader.kt
    app/src/main/java/io/legado/app/domain/model/ReadRecordBookKey.kt
    app/src/main/java/io/legado/app/domain/gateway/ReadRecordMetadataGateway.kt
    app/src/test/java/io/legado/app/data/repository/ReadRecordMetadataLoaderTest.kt
)
entity_sources=(
    app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordSession.kt
    app/src/main/java/io/legado/app/data/entities/Book.kt
)
# 保留每次执行的输入摘要与完整命令，避免并发源码更新后证据无法定位。
run_logged() {
    printf '%q ' "$@" | tee -a "$run_dir/commands.log"
    printf '\n' | tee -a "$run_dir/commands.log"
    "$@"
}
printf 'Probe artifacts: %s\nEntity mode: minimal JVM substitutes; NOT Android/Room integration\n' "$run_dir"
sha256sum "${sources[@]}" "${entity_sources[@]}" > "$run_dir/sources-before.sha256"
java -version 2>&1 | tee "$run_dir/java-version.log"
run_logged java -cp "$compiler_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 25 -classpath "$test_cp" \
    -d "$run_dir/classes" "$run_dir/Book.kt" "${sources[@]}" \
    2>&1 | tee "$run_dir/compile.log"
run_logged java -cp "$(cygpath -w "$run_dir/classes");$test_cp" org.junit.runner.JUnitCore \
    io.legado.app.ui.book.readRecord.ReadTimelinePagerTest \
    io.legado.app.ui.book.readRecord.ReadRecordTimelineTest \
    2>&1 | tee "$run_dir/timeline-tests.log"
run_logged java -cp "$(cygpath -w "$run_dir/classes");$test_cp" org.junit.runner.JUnitCore \
    io.legado.app.help.ScriptCachePolicyTest \
    2>&1 | tee "$run_dir/cache-tests.log"
run_logged java -cp "$(cygpath -w "$run_dir/classes");$test_cp" org.junit.runner.JUnitCore \
    io.legado.app.data.repository.ReadRecordMetadataLoaderTest \
    2>&1 | tee "$run_dir/metadata-tests.log"
sha256sum "${sources[@]}" "${entity_sources[@]}" > "$run_dir/sources-after.sha256"
if ! cmp -s "$run_dir/sources-before.sha256" "$run_dir/sources-after.sha256"; then
    printf 'Inputs changed concurrently during probe; rerun required.\n' >&2
    exit 3
fi
printf 'PASS: timeline pager, script cache policy and metadata loader test classes; input hashes unchanged.\n'
