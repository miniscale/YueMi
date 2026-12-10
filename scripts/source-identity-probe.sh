#!/usr/bin/env bash
set -euo pipefail
cache_root=/c/Users/minis/.gradle/caches/modules-2/files-2.1
pick_jar() { local jar; for jar in $cache_root/$1/$2/$3/*/$2-$3.jar; do test -f "$jar" || exit 2; cygpath -w "$jar"; return; done; }
compiler=$(pick_jar org.jetbrains.kotlin kotlin-compiler-embeddable 2.4.21)
stdlib=$(pick_jar org.jetbrains.kotlin kotlin-stdlib 2.4.21)
reflect=$(pick_jar org.jetbrains.kotlin kotlin-reflect 1.6.10)
script_runtime=$(pick_jar org.jetbrains.kotlin kotlin-script-runtime 2.4.21)
annotations=$(pick_jar org.jetbrains annotations 23.0.0)
coroutines=$(pick_jar org.jetbrains.kotlinx kotlinx-coroutines-core-jvm 1.11.0)
junit=$(pick_jar junit junit 4.13.2)
hamcrest=$(pick_jar org.hamcrest hamcrest-core 1.3)
compiler_cp="$compiler;$stdlib;$reflect;$script_runtime;$annotations;$coroutines"
module_jar=$(cygpath -w modules/rhino/build/intermediates/compile_library_classes_jar/debug/bundleLibCompileToJarDebug/classes.jar)
core_js=$(cygpath -w third_party/maven/org/htmlunit/htmlunit-core-js/5.3.0-legado.4-android21.1/htmlunit-core-js-5.3.0-legado.4-android21.1.jar)
collection=$(pick_jar androidx.collection collection-jvm 1.6.0)
okio=$(pick_jar com.squareup.okio okio-jvm 3.16.4)
android_jar=$(cygpath -w /c/Users/minis/.gradle/caches/9.6.0/transforms/01d99cf4d7b1af6490b02ffd854a1317/transformed/android.jar)
test_cp="$stdlib;$junit;$hamcrest;$annotations;$module_jar;$core_js;$collection;$okio;$coroutines;$android_jar"
mkdir -p app/build/source-identity-probe
node app/src/test/source-identity-contract.cjs
java -cp "$compiler_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 25 -classpath "$test_cp" -d app/build/source-identity-probe modules/rhino/src/main/java/com/script/rhino/ScriptSourceAccess.kt modules/rhino/src/main/java/com/script/rhino/ScriptPermissionAccess.kt modules/rhino/src/main/java/com/script/rhino/RhinoClassShutter.kt modules/rhino/src/main/java/com/script/ScriptBindings.kt modules/rhino/src/test/java/com/script/rhino/ScriptSourceAccessTest.kt modules/rhino/src/test/java/com/script/rhino/ScriptSourceEvalTest.kt modules/rhino/src/test/java/io/legado/app/data/entities/BookSource.kt
java -cp "$(cygpath -w app/build/source-identity-probe);$test_cp" org.junit.runner.JUnitCore com.script.rhino.ScriptSourceAccessTest com.script.rhino.ScriptSourceEvalTest
