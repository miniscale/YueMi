// 内容搜索读取 JVM 探针：完整编译真实 VM/BaseViewModel/Coroutine；产物仅写系统 temp。
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const cp = require('node:child_process');
const crypto = require('node:crypto');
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
const kotlin = '2.4.21';
const stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', kotlin);
const core = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0');
const test = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-test-jvm', '1.11.0');
const annotations = jar('org.jetbrains', 'annotations', '23.0.0');
const compiler = jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', kotlin);
const reflect = jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10');
const runtime = jar('org.jetbrains.kotlin', 'kotlin-script-runtime', kotlin);
const dependencies = [stdlib, core, test, annotations].join(path.delimiter);
const compilerCp = [compiler, stdlib, reflect, runtime, core, annotations].join(path.delimiter);
const output = fs.mkdtempSync(path.join(os.tmpdir(), 'content-search-read-'));
const sources = [
  'base/BaseViewModel.kt',
  'help/coroutine/Coroutine.kt',
  'help/coroutine/ActivelyCancelException.kt',
  'ui/replace/ReplaceRuleContentSearchViewModel.kt',
  'ui/book/read/config/SpeakEngineContentSearchViewModel.kt',
].map(file => path.join(root, 'app/src/main/java/io/legado/app', file));
function hashes() {
  return Object.fromEntries(sources.map(file => [path.relative(root, file), crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex')]));
}
const before = hashes();
fs.writeFileSync(path.join(output, 'sources-before.json'), JSON.stringify(before, null, 2));
const stubs = {
  'Context.kt': `package android.content
open class Context { val filesDir: java.io.File get() = error("File export is outside this read probe") }
`,
  'Application.kt': `package android.app
open class Application : android.content.Context()
`,
  'App.kt': `package io.legado.app
class App : android.app.Application()
`,
  'Lifecycle.kt': `package androidx.lifecycle
import kotlinx.coroutines.*
open class AndroidViewModel(private val application: android.app.Application) {
    val probeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Suppress("UNCHECKED_CAST")
    fun <T : android.app.Application> getApplication(): T = application as T
}
val AndroidViewModel.viewModelScope: CoroutineScope get() = probeScope
`,
  'Entities.kt': `package io.legado.app.data.entities
class ReplaceRule(val id: Long)
class HttpTTS(val id: Long)
`,
  'Database.kt': `package io.legado.app.data
import io.legado.app.data.entities.*
class ReplaceRuleDao {
    var readAll: () -> List<ReplaceRule> = { error("Unexpected all rules read") }
    var readEnabled: () -> List<ReplaceRule> = { error("Unexpected enabled rules read") }
    val all: List<ReplaceRule> get() = readAll()
    val allEnabled: List<ReplaceRule> get() = readEnabled()
    fun findByIds(vararg ids: Long): List<ReplaceRule> = error("Export is outside this probe")
}
class HttpTTSDao {
    var readAll: () -> List<HttpTTS> = { error("Unexpected engines read") }
    val all: List<HttpTTS> get() = readAll()
}
class Database {
    val replaceRuleDao = ReplaceRuleDao()
    val httpTTSDao = HttpTTSDao()
}
val appDb = Database()
`,
  'Utils.kt': `package io.legado.app.utils
object FileUtils {
    fun delete(path: String): Unit = error("Export is outside this probe")
    fun createFileWithReplace(path: String): java.io.File = error("Export is outside this probe")
}
object GSON
fun GSON.writeToOutputStream(out: java.io.OutputStream, value: Any?): Unit = error("Export is outside this probe")
val Throwable.stackTraceStr: String get() = toString()
fun android.content.Context.toastOnUi(message: String): Unit = error("Unexpected export toast: " + message)
fun Throwable.printOnDebug() { println("DEBUG " + javaClass.name + ": " + message) }
`,
  'Probe.kt': `@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package probe
import androidx.lifecycle.*
import io.legado.app.App
import io.legado.app.data.appDb
import io.legado.app.data.entities.*
import io.legado.app.ui.replace.ReplaceRuleContentSearchViewModel
import io.legado.app.ui.book.read.config.SpeakEngineContentSearchViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class Observation<T> {
    val errors = mutableListOf<Throwable>()
    val values = mutableListOf<List<T>>()
    var callbackOffMain = false
    private val owner = Thread.currentThread()
    fun error(t: Throwable) { callbackOffMain = callbackOffMain || Thread.currentThread() !== owner; errors.add(t) }
    fun success(value: List<T>) { callbackOffMain = callbackOffMain || Thread.currentThread() !== owner; values.add(value) }
    fun silent() { check(errors.isEmpty() && values.isEmpty()) { "Unexpected callback: errors=" + errors + ", values=" + values } }
}
class Reader<T>(val name: String, val vm: AndroidViewModel, val item: T,
    val install: (() -> List<T>) -> Unit,
    val load: (Observation<T>) -> Unit)

// Main 回调由虚拟调度器推进；真实 BaseViewModel 默认 IO 不改写，用 DAO 闸门控制其交错。
fun settle(vm: AndroidViewModel, scheduler: TestCoroutineScheduler) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    do {
        scheduler.runCurrent()
        if (vm.probeScope.coroutineContext[Job]!!.children.none()) return
        check(System.nanoTime() < deadline) { "Timed out waiting for real IO and controlled Main" }
        Thread.yield()
    } while (true)
}
fun await(latch: CountDownLatch) { check(latch.await(10, TimeUnit.SECONDS)) { "DAO gate timed out" } }
fun <T> exercise(reader: Reader<T>, scheduler: TestCoroutineScheduler, scenario: String) {
    val seen = Observation<T>()
    val calls = AtomicInteger()
    fun install(body: () -> List<T>) { reader.install { calls.incrementAndGet(); body() } }
    when (scenario) {
        "DAO failure preserves original exception and never reports empty success" -> {
            val original = IllegalStateException(reader.name + " DAO failed")
            install { throw original }
            reader.load(seen)
            seen.silent()
            settle(reader.vm, scheduler)
            check(seen.errors.size == 1 && seen.errors.single() === original)
            check(seen.values.isEmpty()) { "Failure disguised as success" }
            check(calls.get() == 1)
        }
        "empty DAO result reports success only" -> {
            install { emptyList() }
            reader.load(seen)
            seen.silent()
            settle(reader.vm, scheduler)
            check(seen.errors.isEmpty() && seen.values.size == 1 && seen.values.single().isEmpty())
            check(calls.get() == 1)
        }
        "nonempty result preserves list and entity identity" -> {
            val expected = listOf(reader.item)
            install { expected }
            reader.load(seen)
            settle(reader.vm, scheduler)
            check(seen.errors.isEmpty() && seen.values.size == 1)
            check(seen.values.single() === expected && seen.values.single().single() === reader.item)
            check(calls.get() == 1)
        }
        "retry after failure succeeds in same parent scope" -> {
            val original = IllegalArgumentException("retry failure")
            install { if (calls.get() == 1) throw original else listOf(reader.item) }
            reader.load(seen)
            settle(reader.vm, scheduler)
            check(seen.errors.size == 1 && seen.errors.single() === original && seen.values.isEmpty())
            check(reader.vm.probeScope.isActive)
            reader.load(seen)
            settle(reader.vm, scheduler)
            check(calls.get() == 2 && seen.errors.size == 1 && seen.values.size == 1)
            check(seen.values.single().single() === reader.item)
        }
        "parent cancellation before dispatch is silent and skips DAO" -> {
            install { listOf(reader.item) }
            reader.load(seen)
            reader.vm.probeScope.cancel()
            settle(reader.vm, scheduler)
            check(calls.get() == 0)
            seen.silent()
        }
        "parent cancellation during DAO suppresses late failure" -> {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            install {
                entered.countDown()
                await(release)
                throw IllegalStateException("DAO failure after parent cancellation")
            }
            try {
                reader.load(seen)
                scheduler.runCurrent()
                await(entered)
                seen.silent()
                reader.vm.probeScope.cancel()
            } finally { release.countDown() }
            settle(reader.vm, scheduler)
            check(calls.get() == 1)
            seen.silent()
        }
        else -> error("Unknown scenario")
    }
    check(!seen.callbackOffMain) { "Callback did not run on controlled Main thread" }
}
fun main() {
    val scheduler = TestCoroutineScheduler()
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
    var passed = 0
    var total = 0
    val failures = mutableListOf<String>()
    val scenarios = listOf(
        "DAO failure preserves original exception and never reports empty success",
        "empty DAO result reports success only",
        "nonempty result preserves list and entity identity",
        "retry after failure succeeds in same parent scope",
        "parent cancellation before dispatch is silent and skips DAO",
        "parent cancellation during DAO suppresses late failure"
    )
    fun <T> run(reader: Reader<T>, scenario: String) {
        total++
        try {
            exercise(reader, scheduler, scenario)
            passed++
            println("PASS " + reader.name + ": " + scenario)
        } catch (t: Throwable) {
            failures.add(reader.name + ": " + scenario + ": " + t)
            t.printStackTrace()
        } finally {
            reader.vm.probeScope.cancel()
            settle(reader.vm, scheduler)
        }
    }
    try {
        for (scenario in scenarios) {
            for (allRules in listOf(true, false)) {
                // 非目标读取分支直接失败，确保 allRules 选择不可被误测通过。
                appDb.replaceRuleDao.readAll = { error("Wrong allRules=true branch") }
                appDb.replaceRuleDao.readEnabled = { error("Wrong allRules=false branch") }
                val vm = ReplaceRuleContentSearchViewModel(App())
                run(Reader("replace allRules=" + allRules, vm, ReplaceRule(7),
                    { body -> if (allRules) appDb.replaceRuleDao.readAll = body else appDb.replaceRuleDao.readEnabled = body },
                    { observation -> vm.loadRules(allRules, observation::error, observation::success) }), scenario)
            }
            val vm = SpeakEngineContentSearchViewModel(App())
            run(Reader("speak engines", vm, HttpTTS(9),
                { body -> appDb.httpTTSDao.readAll = body },
                { observation -> vm.loadEngines(observation::error, observation::success) }), scenario)
        }
    } finally { Dispatchers.resetMain() }
    println("RESULT " + passed + "/" + total + " tests passed")
    check(total == 18 && failures.isEmpty()) { failures.joinToString("; ") }
}
`,
};
const generated = Object.entries(stubs).map(([name, text]) => {
  const file = path.join(output, name);
  fs.writeFileSync(file, text);
  return file;
});
function run(label, args) {
  fs.appendFileSync(path.join(output, 'commands.log'), JSON.stringify(['java', ...args]) + '\n');
  const result = cp.spawnSync('java', args, { encoding: 'utf8', timeout: 120000 });
  fs.writeFileSync(path.join(output, `${label}.log`), (result.stdout || '') + (result.stderr || ''));
  if (result.stdout) process.stdout.write(result.stdout);
  if (result.stderr) process.stderr.write(result.stderr);
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error(`${label} exited with ${result.status}`);
}
console.log(`Probe output: ${output}`);
console.log('Kotlin 2.4.21; coroutines core/test 1.11.0; cached jars only; no Gradle');
console.log('Scope: real full BaseViewModel, both full content-search ViewModels, Coroutine and ActivelyCancelException');
console.log('Limits: stub Android/lifecycle/DAO/entities/export utilities; controlled Main + gated real IO; no Android UI/Room/export integration');
console.log('Context7 quota exhausted upstream; verified by actual local compilation and execution, no documentation retry');
const target = path.join(output, 'classes');
try {
  run('java-version', ['-version']);
  run('compile', ['-cp', compilerCp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '25', '-classpath', dependencies, '-d', target, ...sources, ...generated]);
  run('probe', ['-cp', [target, dependencies].join(path.delimiter), 'probe.ProbeKt']);
} finally {
  const after = hashes();
  fs.writeFileSync(path.join(output, 'sources-after.json'), JSON.stringify(after, null, 2));
  if (JSON.stringify(before) !== JSON.stringify(after)) throw new Error('Sources changed concurrently; rerun required');
  console.log('Source hashes unchanged');
}
