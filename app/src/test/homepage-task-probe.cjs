// 独立首页任务探针：提取真实任务表和 startLoad，只在系统 temp 写 Kotlin 编译产物。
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
  throw new Error(`Missing cached jar: ${artifact} ${version}`);
}

const homepagePath = path.join(root, 'app/src/main/java/io/legado/app/ui/main/homepage/HomepageViewModel.kt');
const homepage = fs.readFileSync(homepagePath, 'utf8');
// 按类成员缩进截取函数，避免复制实现后探针与生产代码脱节；结构变化时明确失败。
const tables = homepage.match(/^    private val loadJobs = ConcurrentHashMap<String, Coroutine<Unit>>\(\)\s*$/gm);
const starts = [...homepage.matchAll(/^    private fun startLoad\([^\n]+\{\s*$/gm)];
if (tables?.length !== 1 || starts.length !== 1) {
  throw new Error('Expected exactly one Coroutine<Unit> loadJobs table and startLoad function');
}
const startIndex = starts[0].index;
const endIndex = homepage.indexOf('\n    }', startIndex);
if (endIndex < 0) throw new Error('Cannot locate startLoad closing member brace');
const startLoad = homepage.slice(startIndex, endIndex + '\n    }'.length);
const tag = homepage.match(/^        private const val TAG = "[^"]+"/m)?.[0];
if (!tag) throw new Error('Cannot extract real HomepageViewModel TAG');

function member(prefix) {
  const begin = homepage.indexOf(`    ${prefix}`);
  const end = homepage.indexOf('\n    }', begin);
  if (begin < 0 || end < 0) throw new Error(`Cannot extract ${prefix}`);
  return homepage.slice(begin, end + '\n    }'.length);
}
const updateModule = member('fun updateModule(');
const savedInvalidation = updateModule.match(/^            nextLoadGeneration\(globalId\)[\s\S]*?^            _moduleContentStates\.update \{ it - globalId \}/m)?.[0];
const generationTable = homepage.match(/^    private val loadGenerations = ModuleLoadGenerations\(\)/m)?.[0];
const generationHelpers = homepage.match(/^    private fun (?:nextLoadGeneration|isCurrentLoad)\([^\n]+\n        loadGenerations\.[^\r\n]+/gm);
const loadModule = member('private fun loadModule(');
const successGuard = loadModule.match(/^ +if \(!isCurrentLoad\(module.id, generation\)\) return@onSuccess/m)?.[0].trim();
const failureGuard = loadModule.match(/^ +if \(!isCurrentLoad\(module.id, generation\)\) return@onFailure/m)?.[0].trim();
const cancellationGuard = loadModule.match(/^ +if \(e is kotlinx.coroutines.CancellationException\) throw e/m)?.[0].trim();
if (!savedInvalidation || !generationTable || generationHelpers?.length !== 2 || !successGuard || !failureGuard || !cancellationGuard) {
  throw new Error('Cannot extract real save invalidation and load generation guards');
}

// 与 coroutine-timeout-probe.cjs 相同的缓存 jar 编译路径，不启动 Gradle、不下载依赖。
const kotlin = '2.4.21';
const stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', kotlin);
const coroutines = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0');
const coroutinesTest = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-test-jvm', '1.11.0');
const compiler = jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', kotlin);
const annotations = jar('org.jetbrains', 'annotations', '23.0.0');
const reflect = jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10');
const scriptRuntime = jar('org.jetbrains.kotlin', 'kotlin-script-runtime', kotlin);
const dependencies = [stdlib, coroutines, coroutinesTest, annotations].join(path.delimiter);
const compilerCp = [compiler, stdlib, reflect, scriptRuntime, coroutines, annotations].join(path.delimiter);
const output = fs.mkdtempSync(path.join(os.tmpdir(), 'homepage-task-'));
const sources = {
  'Debug.kt': `package io.legado.app.utils
fun Throwable.printOnDebug() { println("DEBUG " + this::class.java.name + ": " + message) }
`,
  'AppLog.kt': `package io.legado.app.constant
object AppLog {
    val entries = mutableListOf<Pair<String, Throwable>>()
    fun put(message: String, throwable: Throwable) { entries.add(message to throwable) }
}
`,
  'Probe.kt': `@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package probe
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.constant.AppLog
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import io.legado.app.ui.main.homepage.ModuleLoadGenerations
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

sealed interface HomepageEffect {
    data class ShowSnackbar(val message: String) : HomepageEffect
}
// 只记录 tryEmit 调用，不模拟 SharedFlow 的订阅与丢弃语义。
class EffectSink {
    val emitted = mutableListOf<HomepageEffect>()
    fun tryEmit(effect: HomepageEffect): Boolean { emitted.add(effect); return true }
}
class TaskHost {
    companion object {
${tag}
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val _effects = EffectSink()
${tables[0]}
    // 与 BaseViewModel.executeLazy 相同的 LAZY 转发，只替换 Android viewModelScope。
    private fun <T> executeLazy(
        context: CoroutineContext,
        block: suspend CoroutineScope.() -> T
    ): Coroutine<T> = Coroutine.async(scope, context, CoroutineStart.LAZY, Dispatchers.Main, block = block)
${startLoad}
    fun load(key: String, block: suspend CoroutineScope.() -> Unit) = startLoad(key, block)
    fun task(key: String) = loadJobs[key]
    fun size() = loadJobs.size

${generationTable}
${generationHelpers.join('\n')}
    private val _moduleContentStates = MutableStateFlow<Map<String, String>>(emptyMap())
    val savedUrls = mutableMapOf<String, String>()
    val attemptedWrites = mutableListOf<String>()
    val acceptedWrites = mutableListOf<String>()
    fun content(moduleId: String) = _moduleContentStates.value[moduleId]
    fun seedContent(moduleId: String, value: String) { _moduleContentStates.update { it + (moduleId to value) } }
    fun saveConfiguration(globalId: String, newUrl: String) {
        // 模拟持久化已成功；以下失效/取消/清内容段逐字取自真实 updateModule。
        savedUrls[globalId] = newUrl
${savedInvalidation}
    }
    fun loadSavedUrl(moduleId: String, release: CompletableDeferred<Unit>, fail: Boolean = false): Coroutine<Unit> {
        val module = ProbeModule(moduleId, savedUrls.getValue(moduleId))
        val generation = nextLoadGeneration(module.id)
        return startLoad(module.id) {
            // 故意把提交也包在不可取消区，确保旧请求真正尝试写入，不能仅靠取消通过测试。
            withContext(NonCancellable) {
                kotlin.runCatching {
                    release.await()
                    if (fail) throw IllegalStateException("old URL failed: " + module.url)
                    module.url
                }.onSuccess { value ->
                    attemptedWrites.add("success:" + module.url)
                    ${successGuard}
                    _moduleContentStates.update { it + (module.id to value) }
                    acceptedWrites.add("success:" + module.url)
                }.onFailure { e ->
                    attemptedWrites.add("failure:" + module.url)
                    ${cancellationGuard}
                    ${failureGuard}
                    _moduleContentStates.update { it + (module.id to "ERROR:" + module.url) }
                    acceptedWrites.add("failure:" + module.url)
                }
            }
        }
    }
}
data class ProbeModule(val id: String, val url: String)

fun main() {
    val scheduler = TestCoroutineScheduler()
    Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
    var passed = 0
    val failures = mutableListOf<String>()
    fun test(name: String, body: (TaskHost) -> Unit) {
        AppLog.entries.clear()
        val host = TaskHost()
        try {
            body(host)
            check(AppLog.entries.isEmpty()) { "Unexpected task errors: " + AppLog.entries }
            check(host._effects.emitted.isEmpty()) { "Unexpected snackbar effects" }
            passed++
            println("PASS " + name)
        } catch (t: Throwable) {
            failures.add(name + ": " + t)
            t.printStackTrace()
            println("FAIL " + name)
        } finally {
            host.scope.cancel()
            scheduler.runCurrent()
        }
    }
    try {
        test("synchronous completion leaves no registered task (100 runs)") { host ->
            repeat(100) {
                var ran = false
                val job = host.load("sync") { ran = true }
                check(ran && job.isCompleted) { "Task did not finish synchronously" }
                check(host.size() == 0) { "Completed task retained in table" }
            }
        }
        test("immediate old cancellation cleanup preserves replacement") { host ->
            val old = host.load("same") { awaitCancellation() }
            check(host.task("same") === old)
            var oldCompletionRan = false
            old.invokeOnCompletion { oldCompletionRan = true }
            val replacement = host.load("same") { awaitCancellation() }
            check(old.isCancelled && old.isCompleted && oldCompletionRan)
            check(host.task("same") === replacement && replacement.isActive) {
                "Old completion removed replacement"
            }
            replacement.cancel()
            check(replacement.isCompleted && host.size() == 0)
        }
        test("delayed old cancellation cleanup preserves replacement") { host ->
            val cleanupStarted = CompletableDeferred<Unit>()
            val releaseCleanup = CompletableDeferred<Unit>()
            val old = host.load("same") {
                try { awaitCancellation() } finally {
                    withContext(NonCancellable) {
                        cleanupStarted.complete(Unit)
                        releaseCleanup.await()
                    }
                }
            }
            try {
                val replacement = host.load("same") { awaitCancellation() }
                check(cleanupStarted.isCompleted && old.isCancelled && !old.isCompleted) {
                    "Delayed cancellation interleaving was not exercised"
                }
                check(host.task("same") === replacement)
                releaseCleanup.complete(Unit)
                scheduler.runCurrent()
                check(old.isCompleted)
                check(host.task("same") === replacement && replacement.isActive) {
                    "Delayed completion removed replacement"
                }
                replacement.cancel()
                check(replacement.isCompleted && host.size() == 0)
            } finally {
                releaseCleanup.complete(Unit)
            }
        }
        test("exception reaches AppLog and snackbar and clears task table") { host ->
            val failure = IllegalStateException("homepage-task-probe failure")
            val job = host.load("broken") { throw failure }
            check(job.isCompleted && host.size() == 0) { "Failed task retained in table" }
            check(AppLog.entries.size == 1 && AppLog.entries.single().second === failure) {
                "Original exception not observable in AppLog"
            }
            check(AppLog.entries.single().first.contains("broken")) { "Log lost task key" }
            check(host._effects.emitted == listOf(HomepageEffect.ShowSnackbar("模块加载失败: " + failure.message))) {
                "Failure snackbar missing or duplicated"
            }
            AppLog.entries.clear()
            host._effects.emitted.clear()
        }
        for (oldFails in listOf(false, true)) {
            test("saved new URL rejects late old URL " + if (oldFails) "failure" else "success") { host ->
                val moduleId = "module"
                val oldUrl = "https://old.invalid/explore"
                val newUrl = "https://new.invalid/explore"
                val oldRelease = CompletableDeferred<Unit>()
                val newRelease = CompletableDeferred<Unit>()
                host.savedUrls[moduleId] = oldUrl
                host.seedContent(moduleId, "cached old content")
                val old = host.loadSavedUrl(moduleId, oldRelease, oldFails)
                val tab = host.load(moduleId + "_tab_0") { awaitCancellation() }
                val unrelated = host.load("unrelated") { awaitCancellation() }
                try {
                    check(old.isActive && host.content(moduleId) == "cached old content")
                    host.saveConfiguration(moduleId, newUrl)
                    check(old.isCancelled && !old.isCompleted) { "Old request must remain pending after cancellation" }
                    check(tab.isCancelled && tab.isCompleted) { "Old tab request was not cancelled" }
                    check(host.task(moduleId) == null && host.task(moduleId + "_tab_0") == null)
                    check(host.content(moduleId) == null) { "Save did not clear cached old content" }
                    check(unrelated.isActive && host.task("unrelated") === unrelated)
                    val replacement = host.loadSavedUrl(moduleId, newRelease)
                    newRelease.complete(Unit)
                    scheduler.runCurrent()
                    check(replacement.isCompleted && host.content(moduleId) == newUrl)
                    oldRelease.complete(Unit)
                    scheduler.runCurrent()
                    val oldAttempt = (if (oldFails) "failure:" else "success:") + oldUrl
                    check(old.isCompleted && oldAttempt in host.attemptedWrites) { "Old result did not reach generation guard" }
                    check(host.acceptedWrites == listOf("success:" + newUrl)) { "Stale result was accepted" }
                    check(host.content(moduleId) == newUrl) { "Old URL overwrote new content" }
                    unrelated.cancel()
                    check(host.size() == 0)
                } finally {
                    oldRelease.complete(Unit)
                    newRelease.complete(Unit)
                }
            }
        }
    } finally {
        Dispatchers.resetMain()
    }
    println("RESULT " + passed + "/6 tests passed")
    check(failures.isEmpty()) { failures.joinToString("; ") }
}
`
};
const files = [];
for (const [name, text] of Object.entries(sources)) {
  const file = path.join(output, name);
  fs.writeFileSync(file, text);
  files.push(file);
}
const target = path.join(output, 'classes');
function run(args) {
  const result = cp.spawnSync('java', args, { encoding: 'utf8', stdio: 'inherit', timeout: 120000 });
  if (result.error) throw result.error;
  if (result.status !== 0) process.exit(result.status || 1);
}
console.log(`Probe output: ${output}`);
console.log(`Extracted unmodified startLoad and Coroutine<Unit> loadJobs from ${homepagePath}`);
console.log('Kotlin 2.4.21; coroutines core/test 1.11.0; cached jars only; no Gradle');
run(['-version']);
run(['-cp', compilerCp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', dependencies, '-d', target,
  path.join(root, 'app/src/main/java/io/legado/app/help/coroutine/Coroutine.kt'),
  path.join(root, 'app/src/main/java/io/legado/app/help/coroutine/ActivelyCancelException.kt'),
  path.join(root, 'app/src/main/java/io/legado/app/ui/main/homepage/ModuleLoadGenerations.kt'), ...files]);
run(['-cp', [target, dependencies].join(path.delimiter), 'probe.ProbeKt']);
