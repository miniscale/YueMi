#!/usr/bin/env bash
set -euo pipefail
# 独立编译真实生产辅助类与JUnit测试，不依赖Android打包/KSP。
cache_root=/c/Users/minis/.gradle/caches/modules-2/files-2.1
pick_jar() { local jar; for jar in $cache_root/$1/$2/$3/*/$2-$3.jar; do test -f "$jar" || exit 2; cygpath -w "$jar"; return; done; }
compiler=$(pick_jar org.jetbrains.kotlin kotlin-compiler-embeddable 2.4.21)
stdlib=$(pick_jar org.jetbrains.kotlin kotlin-stdlib 2.4.21)
reflect=$(pick_jar org.jetbrains.kotlin kotlin-reflect 1.6.10)
script_runtime=$(pick_jar org.jetbrains.kotlin kotlin-script-runtime 2.4.21)
annotations=$(pick_jar org.jetbrains annotations 23.0.0)
coroutines=$(pick_jar org.jetbrains.kotlinx kotlinx-coroutines-core-jvm 1.11.0)
collection=$(pick_jar androidx.collection collection-jvm 1.6.0)
junit=$(pick_jar junit junit 4.13.2)
hamcrest=$(pick_jar org.hamcrest hamcrest-core 1.3)
compiler_cp="$compiler;$stdlib;$reflect;$script_runtime;$annotations;$coroutines"
test_cp="$stdlib;$collection;$junit;$hamcrest;$annotations"
mkdir -p app/build/audit-repair-probe
java -cp "$compiler_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 25 -classpath "$test_cp" -d app/build/audit-repair-probe \
 app/src/main/java/io/legado/app/help/glide/HtmlCoverCache.kt \
 app/src/main/java/io/legado/app/model/localBook/BookFileTarget.kt \
 app/src/test/java/io/legado/app/help/HtmlCoverCacheTest.kt \
 app/src/test/java/io/legado/app/model/localBook/BookFileTargetTest.kt
java -cp "$(cygpath -w app/build/audit-repair-probe);$test_cp" org.junit.runner.JUnitCore \
 io.legado.app.help.glide.HtmlCoverCacheTest io.legado.app.model.localBook.BookFileTargetTest
