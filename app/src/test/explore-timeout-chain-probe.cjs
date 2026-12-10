// 真实Coroutine/Controller + 原样提取VM初始化/重试；平台LiveData与读取为桩，虚拟时间执行60秒超时。
const fs = require('node:fs'), path = require('node:path'), os = require('node:os'), cp = require('node:child_process'), crypto = require('node:crypto');
const root = path.resolve(__dirname, '../../..');
const vmPath = path.join(root, 'app/src/main/java/io/legado/app/ui/book/explore/ExploreShowViewModel.kt');
const source = fs.readFileSync(vmPath, 'utf8');
function member(prefix) {
  const begin = source.indexOf('    ' + prefix), end = source.indexOf('\n    }', begin);
  if (begin < 0 || end < 0) throw new Error('Cannot extract ' + prefix);
  return source.slice(begin, end + 6);
}
const init = member('fun initData(sourceUrl:'), retry = member('fun retryExplore(');
const controller = path.join(root, 'app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowController.kt');
const prod = [controller, 'help/coroutine/Coroutine.kt', 'help/coroutine/ActivelyCancelException.kt'].map(file => path.isAbsolute(file) ? file : path.join(root, 'app/src/main/java/io/legado/app', file));
const activity = path.join(root, 'app/src/main/java/io/legado/app/ui/book/explore/ExploreShowActivity.kt');
if (!fs.readFileSync(activity, 'utf8').includes('viewModel.errorLiveData.observe(this) { controller.onFooterError(it) }')) throw new Error('Production Activity error bridge changed');
function hashes() { return Object.fromEntries([...prod, vmPath, activity].map(file => [path.relative(root, file), crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex')])); }
const before = hashes(), output = fs.mkdtempSync(path.join(os.tmpdir(), 'explore-timeout-chain-'));
const files = {
  'Clock.kt': `package android.os
object SystemClock { fun elapsedRealtime(): Long = 10000L }
`,
  'State.kt': `package androidx.compose.runtime
import kotlin.reflect.KProperty
class MutableState<T>(var value: T)
fun <T> mutableStateOf(value: T) = MutableState(value)
fun mutableIntStateOf(value: Int) = MutableState(value)
operator fun <T> MutableState<T>.getValue(owner: Any?, property: KProperty<*>) = value
operator fun <T> MutableState<T>.setValue(owner: Any?, property: KProperty<*>, newValue: T) { value = newValue }
`,
  'Resources.kt': `package io.legado.app
object BuildConfig { const val DEBUG = false }
object R { object string { const val empty = 1 } }
`,
  'Context.kt': `package splitties.init
object appCtx { fun getString(id: Int) = "empty" }
`,
  'Book.kt': `package io.legado.app.data.entities
data class SearchBook(val origin: String = "source", val bookUrl: String = "book")
`,
  'Kind.kt': `package io.legado.app.data.entities.rule
data class ExploreKind(val url: String?, val title: String, val type: Type = Type.url) { enum class Type { url } }
`,
  'Utils.kt': `package io.legado.app.utils
val Throwable.stackTraceStr: String get() = javaClass.name + ": " + message
fun Throwable.printOnDebug() = Unit
`,
  'Log.kt': `package io.legado.app.constant
object AppLog { val errors = mutableListOf<Throwable>(); fun put(message: String, error: Throwable) { errors.add(error) } }
`,
  'VM.kt': `package io.legado.app.ui.book.explore
import io.legado.app.BuildConfig
import io.legado.app.constant.AppLog
import io.legado.app.utils.stackTraceStr
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.ExploreKind
import kotlinx.coroutines.*
class Signal {
    val values = mutableListOf<String>()
    var observer: (String) -> Unit = {}
    fun postValue(value: String) { values.add(value); observer(value) }
}
class ExploreShowViewModel(val scope: CoroutineScope) {
    companion object { private const val TAG = "AppTag.ExploreShowViewModel" }
    val errorLiveData = Signal()
    private var loadGeneration = 0
    private var initializationPending = false
    private var initializationSourceUrl: String? = null
    private var initializationExploreUrl: String? = null
    val loads = mutableListOf<Pair<String?, String?>>()
    var read: suspend () -> Unit = { awaitCancellation() }
    var success: () -> Unit = {}
    var requests = 0
    // 调度接缝：只把生产默认IO替换为受控Main，真实Coroutine和60000ms阈值保持。
    private fun executeLazy(block: suspend CoroutineScope.() -> Unit): Coroutine<Unit> =
        Coroutine.async(scope, Dispatchers.Main, CoroutineStart.LAZY, Dispatchers.Main, null, block)
    private suspend fun loadSourceData(sourceUrl: String?, url: String?, generation: Int) {
        loads.add(sourceUrl to url); read()
        if (generation != loadGeneration) return
        initializationPending = false; success()
    }
${init}
${retry}
    fun explore() { requests++ }
    fun explore(page: Int) {}
    fun refreshCurrent() {}
    fun clearPreloadCache() {}
    fun invalidateInFlightLoads() { loadGeneration++ }
    fun skipPage(page: Int) {}
    fun getBookShelfState(book: SearchBook) = Unit
    fun switchCategory(newUrl: String, exploreName: String?, preload: Boolean, allKinds: List<ExploreKind>) {}
}
`,
  'Probe.kt': `@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package probe
import io.legado.app.ui.book.explore.ExploreShowViewModel
import io.legado.app.ui.book.explore.compose.*
import io.legado.app.data.entities.SearchBook
import io.legado.app.constant.AppLog
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import java.util.concurrent.TimeoutException
fun main() = runTest {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    var passed = 0
    suspend fun scenario(name: String, body: suspend (ExploreShowViewModel, ExploreShowController, CoroutineScope) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val vm = ExploreShowViewModel(scope)
        val actions = ExploreShowActions({}, { _, _ -> }, { _, _ -> }, {}, {}, {}, {}, persistLayoutMode = {}, persistColumnGrid = {}, persistColumnWaterfall = {}, persistShowCategoryTab = {}, persistPreloadMode = {}, persistShowBlockProgress = {})
        val args = ExploreShowInitArgs("发现", "", EXPLORE_LAYOUT_GRID, 4, 4, true, 0, false)
        val controller = ExploreShowController(vm, actions, args, scope)
        vm.errorLiveData.observer = { controller.onFooterError(it) }
        vm.success = { controller.upData(listOf(SearchBook())) }
        AppLog.errors.clear()
        try { body(vm, controller, scope); passed++; println("PASS " + name) }
        finally { scope.cancel(); runCurrent() }
    }
    try {
        scenario("production 60000ms init timeout reaches footer and explicit retry reloads saved inputs") { vm, controller, _ ->
            controller.requestLoadNext(forceLoad = true)
            vm.initData("source-A", "kind-A"); runCurrent()
            advanceTimeBy(59999); runCurrent(); check(controller.footer.isLoading && vm.errorLiveData.values.isEmpty())
            advanceTimeBy(1); runCurrent()
            check(!controller.footer.isLoading && controller.footer.isError && !controller.footer.hasMore)
            check(AppLog.errors.single() is TimeoutException && vm.errorLiveData.values.size == 1)
            val count = vm.loads.size
            controller.reportViewport(0, 0, 0, 0); runCurrent(); check(vm.loads.size == count)
            vm.read = {}
            controller.requestLoadNext(forceLoad = true); runCurrent()
            check(vm.loads == listOf("source-A" to "kind-A", "source-A" to "kind-A"))
            check(!controller.footer.isLoading && !controller.footer.isError && controller.booksCount == 1)
        }
        scenario("parent cancellation before timeout never emits business error") { vm, controller, scope ->
            vm.initData("source", null); runCurrent(); scope.cancel(); advanceTimeBy(60000); runCurrent()
            check(vm.errorLiveData.values.isEmpty() && AppLog.errors.isEmpty())
        }
        scenario("old initialization timeout cannot replace newer successful source") { vm, controller, _ ->
            vm.initData("old", null); runCurrent()
            vm.read = {}; vm.initData("new", "new-kind"); runCurrent()
            advanceTimeBy(60000); runCurrent()
            check(vm.errorLiveData.values.isEmpty() && AppLog.errors.isEmpty())
            check(!controller.footer.isError && controller.booksCount == 1)
        }
        scenario("initial read exception is visible and retry re-enters initialization") { vm, controller, _ ->
            val original = IllegalStateException("source DAO failed")
            vm.read = { throw original }; vm.initData("source", null); runCurrent()
            check(controller.footer.isError && AppLog.errors.single() === original)
            vm.read = {}; controller.requestLoadNext(forceLoad = true); runCurrent()
            check(vm.loads.size == 2 && !controller.footer.isError && controller.booksCount == 1)
        }
        check(passed == 4); println("RESULT 4/4 tests passed")
    } finally { Dispatchers.resetMain() }
}
`,
};
const generated = Object.entries(files).map(([name, text]) => { const file = path.join(output, name); fs.writeFileSync(file, text); return file; });
const cache = path.join(os.homedir(), '.gradle/caches/modules-2/files-2.1');
function jar(group, name, version) { const base = path.join(cache, group, name, version); for (const hash of fs.readdirSync(base)) { const file = path.join(base, hash, name + '-' + version + '.jar'); if (fs.existsSync(file)) return file; } throw new Error('Missing ' + name); }
const stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', '2.4.21'), core = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0'), test = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-test-jvm', '1.11.0'), annotations = jar('org.jetbrains', 'annotations', '23.0.0');
const deps = [stdlib, core, test, annotations].join(path.delimiter);
const compiler = [jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', '2.4.21'), stdlib, core, annotations, jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10'), jar('org.jetbrains.kotlin', 'kotlin-script-runtime', '2.4.21')].join(path.delimiter);
function run(label, args) {
  fs.appendFileSync(path.join(output, 'commands.log'), JSON.stringify(['java', ...args]) + '\n');
  const result = cp.spawnSync('java', args, { encoding: 'utf8', timeout: 120000 });
  fs.writeFileSync(path.join(output, label + '.log'), (result.stdout || '') + (result.stderr || ''));
  if (result.stdout) process.stdout.write(result.stdout); if (result.stderr) process.stderr.write(result.stderr);
  if (result.error) throw result.error; if (result.status !== 0) throw new Error(label + ' exit=' + result.status);
}
console.log('Probe output: ' + output);
console.log('Real Coroutine+Controller; extracted VM init/retry; virtual Main replaces IO; stub source load and LiveData. NOT Android LiveData/Activity/VM integration.');
fs.writeFileSync(path.join(output, 'sources-before.json'), JSON.stringify(before, null, 2));
try {
  const target = path.join(output, 'classes'); run('java-version', ['-version']);
  run('compile', ['-cp', compiler, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '25', '-classpath', deps, '-d', target, ...prod, ...generated]);
  run('probe', ['-cp', [target, deps].join(path.delimiter), 'probe.ProbeKt']);
} finally {
  const after = hashes(); fs.writeFileSync(path.join(output, 'sources-after.json'), JSON.stringify(after, null, 2));
  if (JSON.stringify(before) !== JSON.stringify(after)) throw new Error('Sources changed during probe'); console.log('Source hashes unchanged');
}
