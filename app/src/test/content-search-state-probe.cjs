// 搜索基类局部运行探针：提取当前生产方法和字段，不复制代次/重试算法；平台视图为最小桩。
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const cp = require('node:child_process');
const crypto = require('node:crypto');
const root = path.resolve(__dirname, '../../..');
const input = path.join(root, 'app/src/main/java/io/legado/app/ui/source/BaseContentSearchDialog.kt');
const raw = fs.readFileSync(input);
const source = raw.toString('utf8');
const before = crypto.createHash('sha256').update(raw).digest('hex');
const output = fs.mkdtempSync(path.join(os.tmpdir(), 'content-search-state-'));
function member(prefix) {
  const begin = source.indexOf(`    ${prefix}`);
  const end = source.indexOf('\n    }', begin);
  if (begin < 0 || end < 0 || source.indexOf(`    ${prefix}`, begin + 1) >= 0) throw new Error(`Cannot uniquely extract ${prefix}`);
  return source.slice(begin, end + '\n    }'.length);
}
const methods = [
  'override fun onDestroyView(', 'private fun loadSources(', 'private fun doSearch(',
  'private fun filterItemsBySearchScope(', 'protected fun showResults(', 'private fun showErrorState(',
  'protected fun showLoadError(', 'private fun showInitialState(', 'private fun showEmptyState(',
  'private fun showLoadingState(', 'private fun hideLoadingState(',
].map(member);
const names = ['searchJob', 'currentSearchTerm', 'expandedGroups', 'searchAllSources', 'searchScopeMode',
  'selectedSourceUrl', 'selectedSourceGroup', 'allSourceItems', 'loadGeneration', 'searchGeneration',
  'loadError', 'errorView', 'sourcesLoaded', 'lastResults', 'selectedTab'];
const fields = names.map(name => {
  const matches = source.match(new RegExp(`^    (?:private|protected) (?:var|val) ${name}(?:[ : =])[^\\r\\n]*`, 'gm'));
  if (matches?.length !== 1) throw new Error(`Cannot uniquely extract field ${name}`);
  return matches[0];
});
const model = source.slice(source.indexOf('data class SourceFieldItem(')).trim();
if (!model.startsWith('data class SourceFieldItem(') || !model.endsWith(')')) throw new Error('Cannot extract SourceFieldItem');
const tag = source.match(/^        private const val TAG = "[^"]+"/m)?.[0];
if (!tag) throw new Error('Cannot extract production TAG');
const files = {
  'AppLog.kt': `package io.legado.app.constant
object AppLog {
    val errors = mutableListOf<Throwable>()
    fun put(message: String, error: Throwable) { errors.add(error) }
}
`,
  'Probe.kt': `@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package probe
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import io.legado.app.constant.AppLog

// 视图只保留本轮方法实际使用的属性；不模拟Android绘制/事件分发/约束布局。
open class View {
    companion object { const val GONE = 8; const val VISIBLE = 0 }
    var visibility = GONE
    val id = 1
    var isFocusable = false
    private var onClick: ((View) -> Unit)? = null
    fun setOnClickListener(listener: (View) -> Unit) { onClick = listener }
    fun click() { check(visibility == VISIBLE); onClick!!.invoke(this) }
}
class TextView(val context: Any) : View() {
    var text: CharSequence = ""
    var gravity = 0
    fun setPadding(a: Int, b: Int, c: Int, d: Int) = Unit
}
open class ViewGroup : View() {
    val children = mutableListOf<View>()
    fun addView(view: View, params: Any) { children.add(view) }
}
class Recycler : View() { fun scrollToPosition(index: Int) { check(index == 0) } }
object Gravity { const val CENTER = 17 }
class ConstraintLayout {
    class LayoutParams(a: Int, b: Int) {
        companion object { const val PARENT_ID = 0 }
        var topToBottom = 0; var bottomToBottom = 0; var startToStart = 0; var endToEnd = 0
    }
}
fun View.gone() { visibility = View.GONE }
fun View.visible() { visibility = View.VISIBLE }
class Binding {
    val root: View = ViewGroup()
    val initialStateLayout = View(); val emptyStateLayout = View()
    val recyclerView = Recycler(); val resultCountText = TextView(Unit)
    val rotateLoading = View(); val searchEditText = TextView(Unit)
}
class Adapter {
    var grouped: Map<String, List<SourceFieldItem>> = emptyMap()
    fun setData(value: Map<String, List<SourceFieldItem>>) { grouped = value }
}
enum class SearchScopeMode { ALL, SINGLE_SOURCE, GROUP }
open class Parent {
    var view: View? = View()
    open fun onDestroyView() { view = null }
}
class ScopeOwner(val lifecycleScope: CoroutineScope)
data class Pending(val error: (Throwable) -> Unit, val success: (List<SourceFieldItem>) -> Unit)
${model}
class Host : Parent() {
    companion object {
${tag}
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val viewLifecycleOwner = ScopeOwner(scope)
    private val platformBinding = Binding()
    var bindingAccesses = 0
    private val binding: Binding get() {
        bindingAccesses++
        check(view != null) { "Production method touched a destroyed view" }
        return platformBinding
    }
    private val adapter = Adapter()
    val requests = mutableListOf<Pending>()
    var searchBody: suspend (String, List<SourceFieldItem>) -> List<SourceFieldItem> = { _, items -> items }
${fields.join('\n')}
    private fun getDialogTitle() = "内容搜索"
    private fun requireContext(): Any = Unit
    private fun dpToPx(value: Int) = value
    private fun loadSourceItems(all: Boolean, onError: (Throwable) -> Unit, callback: (List<SourceFieldItem>) -> Unit) {
        requests.add(Pending(onError, callback))
    }
    private suspend fun performSearch(query: String, items: List<SourceFieldItem>) = searchBody(query, items)
${methods.join('\n')}
    fun load() = loadSources()
    fun search(query: String) { platformBinding.searchEditText.text = query; doSearch(query) }
    fun query(value: String) { platformBinding.searchEditText.text = value }
    fun initial() = showInitialState()
    fun retry() { errorView!!.click() }
    fun loaded() = sourcesLoaded
    fun items() = allSourceItems
    fun results() = lastResults
    fun errorText() = errorView?.text?.toString()
    fun labels() = (platformBinding.root as ViewGroup).children.size
    fun shown(): String = when {
        platformBinding.rotateLoading.visibility == View.VISIBLE -> "loading"
        errorView?.visibility == View.VISIBLE -> "error"
        platformBinding.emptyStateLayout.visibility == View.VISIBLE -> "empty"
        platformBinding.initialStateLayout.visibility == View.VISIBLE -> "initial"
        platformBinding.recyclerView.visibility == View.VISIBLE -> "results"
        else -> "searching"
    }
}
fun item(value: String) = SourceFieldItem(value, value, "tab", "Tab", "field", "Field", value)
fun pump(scheduler: TestCoroutineScheduler, until: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    do {
        scheduler.runCurrent()
        if (until()) return
        check(System.nanoTime() < deadline) { "Timed out waiting for controlled Main / real IO" }
        Thread.yield()
    } while (true)
}
fun settle(host: Host, scheduler: TestCoroutineScheduler) = pump(scheduler) {
    host.scope.coroutineContext[Job]!!.children.none()
}
fun preload(host: Host) { host.load(); host.requests.last().success(listOf(item("seed"))) }
fun lateSearch(host: Host, scheduler: TestCoroutineScheduler, failure: Boolean, destroy: Boolean, reload: Boolean = false) {
    preload(host)
    val entered = CountDownLatch(1)
    val release = CompletableDeferred<Unit>()
    val bodyFinished = AtomicBoolean(false)
    val oldError = IllegalStateException("old search error")
    host.searchBody = { query, _ ->
        if (query == "old") withContext(NonCancellable) {
            entered.countDown(); release.await(); bodyFinished.set(true)
            if (failure) throw oldError
            listOf(item("old"))
        } else listOf(item(query))
    }
    try {
        host.search("old"); scheduler.runCurrent()
        check(entered.await(10, TimeUnit.SECONDS)) { "Old request did not enter IO" }
        if (destroy) host.onDestroyView()
        else if (reload) host.load()
        else {
            host.search("new")
            pump(scheduler) { host.results().map { it.value } == listOf("new") }
        }
        val accesses = host.bindingAccesses
        release.complete(Unit)
        settle(host, scheduler)
        check(bodyFinished.get()) { "Late branch was not actually released" }
        check(AppLog.errors.isEmpty()) { "Late error became visible" }
        if (destroy) check(host.bindingAccesses == accesses) { "Late callback touched destroyed binding" }
        else if (reload) {
            check(host.shown() == "loading" && !host.loaded())
            host.requests.last().success(emptyList())
            check(host.shown() == "empty" && host.loaded())
        } else check(host.shown() == "results" && host.results().single().value == "new")
    } finally { release.complete(Unit) }
}
fun main() {
    val tests = listOf<Pair<String, (Host, TestCoroutineScheduler) -> Unit>>(
        "load failure retains error; repeated retry reuses label; success is empty state" to { host, _ ->
            host.query("needle"); host.load()
            check(host.shown() == "loading" && !host.loaded())
            val original = IllegalStateException("DAO unavailable")
            host.requests[0].error(original)
            check(host.shown() == "error" && !host.loaded() && host.items().isEmpty())
            check(AppLog.errors.single() === original)
            check(host.errorText()!!.contains("DAO unavailable") && host.errorText()!!.contains(System.lineSeparator()))
            host.initial(); check(host.shown() == "error")
            host.retry(); check(host.requests.size == 2 && host.shown() == "loading")
            host.requests[1].error(original); check(host.labels() == 1)
            host.retry(); check(host.requests.size == 3 && host.shown() == "loading")
            host.requests[2].success(emptyList())
            check(host.loaded() && host.shown() == "empty" && host.results().isEmpty())
        },
        "normal empty read is success without error" to { host, _ ->
            host.query("needle"); host.load(); host.requests.single().success(emptyList())
            check(host.loaded() && host.shown() == "empty" && AppLog.errors.isEmpty())
        },
        "old read success and failure cannot replace newer read" to { host, _ ->
            host.load(); host.load()
            val latest = listOf(item("latest"))
            host.requests[1].success(latest)
            host.requests[0].success(listOf(item("obsolete")))
            host.requests[0].error(IllegalStateException("obsolete"))
            check(host.items() === latest && host.shown() == "initial" && host.loaded())
            check(AppLog.errors.isEmpty())
        },
        "destroy and recreate reject old read callbacks without binding access" to { host, _ ->
            host.load(); host.onDestroyView()
            val accesses = host.bindingAccesses
            host.requests[0].success(listOf(item("obsolete"))); host.requests[0].error(IllegalStateException("obsolete"))
            check(host.bindingAccesses == accesses && AppLog.errors.isEmpty())
            host.view = View(); host.load(); host.requests[1].success(listOf(item("current")))
            host.requests[0].success(listOf(item("obsolete")))
            check(host.items().single().value == "current" && host.loaded())
        },
        "search failure retries same query and recovers results" to { host, scheduler ->
            preload(host)
            val original = IllegalStateException("search failed")
            var attempt = 0
            host.searchBody = { query, _ -> check(query == "needle"); if (++attempt == 1) throw original; listOf(item("match")) }
            host.search("needle"); settle(host, scheduler)
            check(host.shown() == "error" && AppLog.errors.single() === original)
            host.retry(); settle(host, scheduler)
            check(host.shown() == "results" && host.results().single().value == "match" && attempt == 2)
            check(host.requests.size == 1)
        },
        "old search success cannot replace newer query" to { host, scheduler -> lateSearch(host, scheduler, false, false) },
        "old search failure cannot replace newer query" to { host, scheduler -> lateSearch(host, scheduler, true, false) },
        "destroy during search suppresses late success" to { host, scheduler -> lateSearch(host, scheduler, false, true) },
        "destroy during search suppresses late failure" to { host, scheduler -> lateSearch(host, scheduler, true, true) },
        "source reload invalidates active search success" to { host, scheduler -> lateSearch(host, scheduler, false, false, true) },
        "source reload invalidates active search failure" to { host, scheduler -> lateSearch(host, scheduler, true, false, true) },
    )
    var passed = 0
    for ((name, test) in tests) {
        val scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        val host = Host()
        AppLog.errors.clear()
        try { test(host, scheduler); passed++; println("PASS " + name) }
        finally { host.scope.cancel(); scheduler.runCurrent(); Dispatchers.resetMain() }
    }
    check(passed == 11)
    println("RESULT " + passed + "/11 tests passed")
}
`,
};
const cache = path.join(os.homedir(), '.gradle/caches/modules-2/files-2.1');
function jar(group, artifact, version) {
  const base = path.join(cache, group, artifact, version);
  for (const hash of fs.readdirSync(base)) {
    const file = path.join(base, hash, `${artifact}-${version}.jar`);
    if (fs.existsSync(file)) return file;
  }
  throw new Error(`Missing cached jar: ${artifact} ${version}`);
}
const stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', '2.4.21');
const core = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0');
const test = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-test-jvm', '1.11.0');
const annotations = jar('org.jetbrains', 'annotations', '23.0.0');
const dependencies = [stdlib, core, test, annotations].join(path.delimiter);
const compilerCp = [jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', '2.4.21'), stdlib, core, annotations,
  jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10'), jar('org.jetbrains.kotlin', 'kotlin-script-runtime', '2.4.21')].join(path.delimiter);
const generated = Object.entries(files).map(([name, text]) => {
  const file = path.join(output, name); fs.writeFileSync(file, text); return file;
});
fs.writeFileSync(path.join(output, 'extraction.json'), JSON.stringify({ input, before, methods: methods.length, fields: names }, null, 2));
function run(label, args) {
  fs.appendFileSync(path.join(output, 'commands.log'), JSON.stringify(['java', ...args]) + '\n');
  const result = cp.spawnSync('java', args, { encoding: 'utf8', timeout: 120000 });
  fs.writeFileSync(path.join(output, label + '.log'), (result.stdout || '') + (result.stderr || ''));
  if (result.stdout) process.stdout.write(result.stdout);
  if (result.stderr) process.stderr.write(result.stderr);
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error(`${label} exited with ${result.status}`);
}
console.log(`Probe output: ${output}`);
console.log('Scope: 11 unmodified production methods + 15 state fields + SourceFieldItem; real coroutines; stub platform views/lifecycle/load/search IO');
console.log('Not a full Android Dialog compile, lifecycle-owner integration, TextWatcher/debounce, layout or device UI test');
try {
  run('java-version', ['-version']);
  const target = path.join(output, 'classes');
  run('compile', ['-cp', compilerCp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '25', '-classpath', dependencies, '-d', target, ...generated]);
  run('probe', ['-cp', [target, dependencies].join(path.delimiter), 'probe.ProbeKt']);
} finally {
  const after = crypto.createHash('sha256').update(fs.readFileSync(input)).digest('hex');
  fs.writeFileSync(path.join(output, 'hashes.json'), JSON.stringify({ input, before, after }, null, 2));
  if (before !== after) throw new Error('Source changed concurrently; rerun required');
  console.log('Source hash unchanged');
}
