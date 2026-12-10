// 局部 JVM 探针：编译真实 Controller，以最小平台桩验证错误终态；不替代 Android/Compose 集成测试。
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const cp = require('node:child_process');
const root = path.resolve(__dirname, '../../..');
const cache = path.join(os.homedir(), '.gradle/caches/modules-2/files-2.1');
function jar(group, artifact, version) {
  const base = path.join(cache, group, artifact, version);
  for (const hash of fs.readdirSync(base)) {
    const file = path.join(base, hash, `${artifact}-${version}.jar`);
    if (fs.existsSync(file)) return file;
  }
  throw new Error(`Missing ${artifact} ${version}`);
}
const kotlin = '2.4.21';
const stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', kotlin);
const coroutines = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0');
const compiler = jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', kotlin);
const annotations = jar('org.jetbrains', 'annotations', '23.0.0');
const output = fs.mkdtempSync(path.join(os.tmpdir(), 'explore-terminal-'));
const sources = {
  'Clock.kt': `package android.os
object SystemClock { fun elapsedRealtime(): Long = 10000L }`,
  'State.kt': `package androidx.compose.runtime
import kotlin.reflect.KProperty
class MutableState<T>(var value: T)
fun <T> mutableStateOf(value: T) = MutableState(value)
fun mutableIntStateOf(value: Int) = MutableState(value)
operator fun <T> MutableState<T>.getValue(owner: Any?, property: KProperty<*>) = value
operator fun <T> MutableState<T>.setValue(owner: Any?, property: KProperty<*>, newValue: T) { value = newValue }`,
  'Resources.kt': `package io.legado.app
object R { object string { const val empty = 1 } }`,
  'Context.kt': `package splitties.init
object appCtx { fun getString(id: Int) = "empty" }`,
  'Book.kt': `package io.legado.app.data.entities
data class SearchBook(val origin: String = "source", val bookUrl: String = "book")`,
  'Kind.kt': `package io.legado.app.data.entities.rule
data class ExploreKind(val url: String?, val title: String, val type: Type = Type.url) { enum class Type { url } }`,
  'VM.kt': `package io.legado.app.ui.book.explore
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.ExploreKind
class ExploreShowViewModel {
 var retries = 0; var requests = 0
 fun retryExplore() { retries++ }
 fun explore() { requests++ }
 fun explore(page: Int) {}
 fun refreshCurrent() {}
 fun clearPreloadCache() {}
 fun invalidateInFlightLoads() {}
 fun skipPage(page: Int) {}
 fun getBookShelfState(book: SearchBook) = Unit
 fun switchCategory(newUrl: String, exploreName: String?, preload: Boolean, allKinds: List<ExploreKind>) {}
}`,
  'Probe.kt': `package probe
import io.legado.app.ui.book.explore.ExploreShowViewModel
import io.legado.app.ui.book.explore.compose.*
import io.legado.app.data.entities.SearchBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
fun main() {
 val vm = ExploreShowViewModel()
 val actions = ExploreShowActions({}, { _, _ -> }, { _, _ -> }, {}, {}, {}, {}, persistLayoutMode = {}, persistColumnGrid = {}, persistColumnWaterfall = {}, persistShowCategoryTab = {}, persistPreloadMode = {}, persistShowBlockProgress = {})
 val args = ExploreShowInitArgs("发现", "", EXPLORE_LAYOUT_GRID, 4, 4, true, 0, false)
 val controller = ExploreShowController(vm, actions, args, CoroutineScope(Dispatchers.Unconfined))
 controller.onFooterError("initialization failed")
 check(!controller.footer.isLoading && controller.footer.isError && !controller.footer.hasMore)
 controller.reportViewport(0, 0, 0, 0)
 check(vm.requests == 0 && vm.retries == 0)
 println("PASS failure terminal prevents viewport retry")
 controller.requestLoadNext(forceLoad = true)
 check(controller.footer.isLoading && !controller.footer.isError && vm.retries == 1 && vm.requests == 0)
 println("PASS explicit retry enters initialization recovery")
 controller.onFooterError("timeout")
 controller.upData(listOf(SearchBook()))
 check(!controller.footer.isLoading && !controller.footer.isError && controller.footer.hasMore && controller.booksCount == 1)
 println("PASS success clears prior failure and restores pagination")
}
`,
};
const files = [];
for (const [name, text] of Object.entries(sources)) {
  const file = path.join(output, name);
  fs.writeFileSync(file, text);
  files.push(file);
}
const dependencies = [stdlib, coroutines, annotations].join(path.delimiter);
const reflect = jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10');
const scriptRuntime = jar('org.jetbrains.kotlin', 'kotlin-script-runtime', kotlin);
const compilerCp = [compiler, stdlib, reflect, scriptRuntime, coroutines, annotations].join(path.delimiter);
const target = path.join(output, 'classes');
function run(args) {
  const result = cp.spawnSync('java', args, { encoding: 'utf8', stdio: 'inherit' });
  if (result.error) throw result.error;
  if (result.status !== 0) process.exit(result.status || 1);
}
run(['-cp', compilerCp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', dependencies, '-d', target, path.join(root, 'app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowController.kt'), ...files]);
run(['-cp', [target, dependencies].join(path.delimiter), 'probe.ProbeKt']);
console.log(`Probe output: ${output}`);
