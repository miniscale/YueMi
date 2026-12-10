#!/usr/bin/env bash
set -euo pipefail
# 缓存编译器和 JUnit 局部验证；不拉依赖，不覆盖 Room/Android 集成。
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
reflect=$(pick_jar org.jetbrains.kotlin kotlin-reflect 2.2.21)
script_runtime=$(pick_jar org.jetbrains.kotlin kotlin-script-runtime 2.4.21)
annotations=$(pick_jar org.jetbrains annotations 23.0.0)
coroutines=$(pick_jar org.jetbrains.kotlinx kotlinx-coroutines-core-jvm 1.11.0)
junit=$(pick_jar junit junit 4.13.2)
hamcrest=$(pick_jar org.hamcrest hamcrest-core 1.3)
compiler_cp="$compiler;$stdlib;$reflect;$script_runtime;$annotations;$coroutines"
test_cp="$stdlib;$junit;$hamcrest;$annotations"
repo_cp="$test_cp;$reflect;$coroutines"
for artifact in mockk-jvm mockk-dsl-jvm mockk-core-jvm mockk-agent-api-jvm mockk-agent-jvm; do
    repo_cp="$repo_cp;$(pick_jar io.mockk "$artifact" 1.14.13)"
done
repo_cp="$repo_cp;$(pick_jar net.bytebuddy byte-buddy 1.18.2);$(pick_jar net.bytebuddy byte-buddy-agent 1.18.2);$(pick_jar org.objenesis objenesis 3.4)"
mkdir -p app/build/book-deletion-probe
run_dir=$(mktemp -d "$(pwd)/app/build/book-deletion-probe/run-XXXXXXXX")
mkdir -p "$run_dir/domain" "$run_dir/repository"
# 替身只保留实际删除入口；Book 的 bookUrl 默认值/可变性及 DAO 的 vararg 签名与生产一致。
cat > "$run_dir/Book.kt" <<'KOTLIN'
package io.legado.app.data.entities
// 最小 JVM 替身；不覆盖 Room 主键解析、Android 或完整实体行为。
data class Book(var bookUrl: String = "")
KOTLIN
cat > "$run_dir/BookDao.kt" <<'KOTLIN'
package io.legado.app.data.dao
import io.legado.app.data.entities.Book
interface BookDao { fun delete(vararg book: Book) }
KOTLIN
cat > "$run_dir/AppDb.kt" <<'KOTLIN'
package io.legado.app.data
import io.legado.app.data.dao.BookDao
class ProbeDatabase(val bookDao: BookDao)
lateinit var appDb: ProbeDatabase
KOTLIN
cat > "$run_dir/ReadBook.kt" <<'KOTLIN'
package io.legado.app.model
import io.legado.app.data.entities.Book
object ReadBook { var book: Book? = null }
KOTLIN
domain_sources=(
    app/src/main/java/io/legado/app/domain/gateway/BookDeletionGateway.kt
    app/src/main/java/io/legado/app/domain/usecase/DeleteBookUseCase.kt
    app/src/test/java/io/legado/app/domain/usecase/DeleteBookUseCaseTest.kt
)
repo_sources=(
    app/src/main/java/io/legado/app/data/repository/BookDeletionRepository.kt
    app/src/main/java/io/legado/app/help/book/BookDeletion.kt
    app/src/test/java/io/legado/app/data/repository/BookDeletionRepositoryTest.kt
)
reference_sources=(
    app/src/main/java/io/legado/app/data/entities/Book.kt
    app/src/main/java/io/legado/app/data/dao/BookDao.kt
)
run_logged() {
    printf '%q ' "$@" | tee -a "$run_dir/commands.log"
    printf '\n' | tee -a "$run_dir/commands.log"
    "$@"
}
finish() {
    local result=$?
    sha256sum "${domain_sources[@]}" "${repo_sources[@]}" "${reference_sources[@]}" > "$run_dir/sources-after.sha256"
    if ! cmp -s "$run_dir/sources-before.sha256" "$run_dir/sources-after.sha256"; then
        printf 'Inputs changed concurrently; rerun required.\n' >&2
        result=3
    fi
    printf 'Probe exit: %s; artifacts: %s\n' "$result" "$run_dir"
    exit "$result"
}
printf 'Probe artifacts: %s\nDomain: real sources, no Book/DAO substitutes on classpath.\nRepository/composition: real sources + minimal JVM substitutes; NOT Android/Room integration.\n' "$run_dir"
sha256sum "${domain_sources[@]}" "${repo_sources[@]}" "${reference_sources[@]}" > "$run_dir/sources-before.sha256"
trap finish EXIT
java -version 2>&1 | tee "$run_dir/java-version.log"
run_logged java -cp "$compiler_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 25 -classpath "$test_cp" \
    -d "$run_dir/domain" "${domain_sources[@]}" 2>&1 | tee "$run_dir/domain-compile.log"
run_logged java -cp "$(cygpath -w "$run_dir/domain");$test_cp" org.junit.runner.JUnitCore \
    io.legado.app.domain.usecase.DeleteBookUseCaseTest 2>&1 | tee "$run_dir/domain-tests.log"
repo_cp="$(cygpath -w "$run_dir/domain");$repo_cp"
run_logged java -cp "$compiler_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 25 -classpath "$repo_cp" \
    -d "$run_dir/repository" "$run_dir/Book.kt" "$run_dir/BookDao.kt" "$run_dir/AppDb.kt" "$run_dir/ReadBook.kt" \
    "${repo_sources[@]}" 2>&1 | tee "$run_dir/repository-compile.log"
run_logged java -cp "$(cygpath -w "$run_dir/repository");$repo_cp" org.junit.runner.JUnitCore \
    io.legado.app.data.repository.BookDeletionRepositoryTest 2>&1 | tee "$run_dir/repository-tests.log"
printf 'PASS: domain (no entity dependency) and repository tests; composition compiled.\n'
