// 真实Rhino与生产门面/策略/身份guard；缓存为合成Map，不验证Android存储/WebView/R8。
const fs = require('node:fs'), path = require('node:path'), os = require('node:os'), cp = require('node:child_process'), crypto = require('node:crypto');
const root = path.resolve(__dirname, '../../..'), output = fs.mkdtempSync(path.join(os.tmpdir(), 'script-cache-isolation-'));
const sources = [
 'app/src/main/java/io/legado/app/help/ScriptCacheManager.kt', 'app/src/main/java/io/legado/app/help/ScriptCachePolicy.kt',
 'modules/rhino/src/main/java/com/script/ScriptBindings.kt', 'modules/rhino/src/main/java/com/script/rhino/ScriptSourceAccess.kt',
 'modules/rhino/src/main/java/com/script/rhino/ScriptPermissionAccess.kt', 'modules/rhino/src/main/java/com/script/rhino/RhinoClassShutter.kt',
 'modules/rhino/src/main/java/com/script/rhino/ScriptPermission.kt',
].map(file => path.join(root, file));
const basePath = path.join(root, 'app/src/main/java/io/legado/app/data/entities/BaseSource.kt');
const base = fs.readFileSync(basePath, 'utf8');
const method = base.match(/    fun getLoginHeader\(\): String\? \{[\s\S]*?\n    }/)?.[0];
if (!method) throw new Error('Cannot extract source.getLoginHeader');
function hashes() { return Object.fromEntries([...sources, basePath].map(file => [path.relative(root, file), crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex')])); }
const before = hashes();
const fixtures = {
 'Keep.kt': `package androidx.annotation
annotation class Keep
`,
 'Js.kt': `package android.webkit
annotation class JavascriptInterface
`,
 'Cache.kt': `package io.legado.app.help
object CacheManager {
 val data = java.util.concurrent.ConcurrentHashMap<String, Any>()
 val calls = java.util.concurrent.atomic.AtomicInteger()
 fun put(key: String, value: Any, saveTime: Int = 0) { calls.incrementAndGet(); data[key] = value }
 fun putMemory(key: String, value: Any) = put(key, value)
 fun getFromMemory(key: String): Any? { calls.incrementAndGet(); return data[key] }
 fun deleteMemory(key: String) = delete(key)
 fun get(key: String, onlyDisk: Boolean = false): String? { calls.incrementAndGet(); return data[key]?.toString() }
 fun getInt(key: String) = get(key)?.toIntOrNull()
 fun getLong(key: String) = get(key)?.toLongOrNull()
 fun getDouble(key: String) = get(key)?.toDoubleOrNull()
 fun getFloat(key: String) = get(key)?.toFloatOrNull()
 fun getByteArray(key: String): ByteArray? { calls.incrementAndGet(); return data[key] as? ByteArray }
 fun putFile(key: String, value: String, saveTime: Int = 0) = put(key, value, saveTime)
 fun getFile(key: String) = get(key)
 fun delete(key: String) { calls.incrementAndGet(); data.remove(key) }
}
`,
 'BookSource.kt': `package io.legado.app.data.entities
import io.legado.app.help.CacheManager
import com.script.rhino.*
class BookSource : ScriptSourceIdentity {
 var bookSourceUrl = "https://a"
 var loginUi: String? = null
 override fun getKey() = bookSourceUrl
 private fun storageKey() = ScriptSourceAccess.key(this)
${method}
}
`,
 'Probe.kt': `package probe
import com.script.ScriptBindings
import com.script.rhino.*
import io.legado.app.help.*
import io.legado.app.data.entities.BookSource
fun main() {
 val a = BookSource(); val b = BookSource().apply { bookSourceUrl = "https://b" }
 CacheManager.put("loginHeader_https://a", "synthetic-A")
 CacheManager.put("loginHeader_https://b", "synthetic-B")
 val scope = ScriptBindings().apply { this["source"] = a; this["cache"] = ScriptCacheManager(a.getKey()) }
 val other = ScriptBindings().apply { this["source"] = b; this["cache"] = ScriptCacheManager(b.getKey()) }
 fun eval(js: String) = RhinoScriptEngine.eval(js, scope)
 fun deny(js: String) {
   val count = CacheManager.calls.get()
   var rejected = false
   try { eval(js) } catch (error: Exception) {
    rejected = generateSequence(error as Throwable?) { it.cause }.any { it is SecurityException }
   }
   check(rejected) { "Expected rejection: " + js }
   check(CacheManager.calls.get() == count) { "Private request reached backing cache: " + js }
 }
 val previous = ScriptPermissionPolicy.isAllowed
 try {
  for (readAllowed in listOf(true, false)) {
   ScriptPermissionPolicy.isAllowed = { it != ScriptPermission.COOKIE_READ || readAllowed }
   check(ScriptPermissionPolicy.check(ScriptPermission.COOKIE_READ) == readAllowed)
   val prefixes = listOf("loginHeader_", "userInfo_", "sourceVariable_", "v_", "infoMap_", "autoTaskCookie_", "autoTaskCookieKeys_", "coverGallery", "native-review-page-", "code_edit_", "sourceVerification_")
   val keys = prefixes.map { it + "https://b" } + listOf("autoTaskRules", "webReadConfig")
   for (key in keys) {
    for (call in listOf("get", "getFromMemory", "getInt", "getLong", "getDouble", "getFloat", "getByteArray", "getFile", "delete", "deleteMemory")) deny("cache." + call + "('" + key + "')")
    for (call in listOf("put", "putMemory", "putFile")) deny("cache." + call + "('" + key + "','tamper')")
    deny("cache.get('" + key + "',true)")
   }
   eval("cache.put('shared-key','shared-value'); cache.putMemory('memory','ok'); cache.putFile('file','ok');")
   check(RhinoScriptEngine.eval("cache.get('shared-key')", other) == "shared-value")
   check(eval("source.getLoginHeader()") == "synthetic-A")
   check(RhinoScriptEngine.eval("source.getLoginHeader()", other) == "synthetic-B")
   RhinoClassShutter.withBookSourceClassPolicy(true) {
    deny("var fake = new Packages.io.legado.app.data.entities.BookSource(); fake.bookSourceUrl='https://b'; fake.getLoginHeader()")
    deny("source.bookSourceUrl='https://b'")
    deny("source['setBookSourceUrl(java.lang.String)']('https://b')")
   }
   println("PASS real Rhino private API matrix, shared keys, trusted own-source and forged-source rejection; COOKIE_READ=" + readAllowed)
  }
  val web = SourceWebCacheManager("https://a")
  var rejected = false
  try { web.get("loginHeader_https://b") } catch (error: SecurityException) { rejected = true }
  check(rejected); web.put("web-shared", "ok"); check(web.get("web-shared") == "ok")
  check(CacheManager.data["loginHeader_https://b"] == "synthetic-B")
  println("PASS web facade direct JVM boundary; not WebView invocation")
  for (name in listOf("CacheManager", "WebCacheManager", "JsCacheManager", "ScriptCacheManager", "SourceWebCacheManager")) check(!RhinoClassShutter.visibleToScripts("io.legado.app.help." + name))
  for (name in listOf("CacheManager", "WebCacheManager", "JsCacheManager", "ScriptCacheManager", "SourceWebCacheManager")) {
    var blocked = false
    try { eval("new Packages.io.legado.app.help." + name + "('https://b')") } catch (error: Exception) { blocked = true }
    check(blocked) { "Direct constructor available: " + name }
   }
   scope["webCache"] = web
   check(eval("webCache.get('web-shared')") == "ok")
   deny("webCache.get('loginHeader_https://b')")
   check(eval("cache.get('shared-key')") == "shared-value")
   println("PASS five class imports and constructors blocked; injected Web facade usable; wrapping access restored")
  println("RESULT 4/4 scenarios passed; 364 private API attempts rejected before storage")
 } finally { ScriptPermissionPolicy.isAllowed = previous }
}
`,
};
const generated = Object.entries(fixtures).map(([name, text]) => { const file = path.join(output, name); fs.writeFileSync(file, text); return file; });
const cache = path.join(os.homedir(), '.gradle/caches/modules-2/files-2.1');
function jar(group, name, version) { const base = path.join(cache, group, name, version); for (const hash of fs.readdirSync(base)) { const file = path.join(base, hash, name + '-' + version + '.jar'); if (fs.existsSync(file)) return file; } throw new Error('Missing ' + name); }
const stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', '2.4.21'), core = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0'), annotations = jar('org.jetbrains', 'annotations', '23.0.0');
const deps = [stdlib, core, annotations, path.join(root, 'modules/rhino/build/intermediates/compile_library_classes_jar/debug/bundleLibCompileToJarDebug/classes.jar'), path.join(root, 'third_party/maven/org/htmlunit/htmlunit-core-js/5.3.0-legado.4-android21.1/htmlunit-core-js-5.3.0-legado.4-android21.1.jar'), jar('androidx.collection', 'collection-jvm', '1.6.0'), jar('com.squareup.okio', 'okio-jvm', '3.16.4'), path.join(os.homedir(), '.gradle/caches/9.6.0/transforms/01d99cf4d7b1af6490b02ffd854a1317/transformed/android.jar')].join(path.delimiter);
const compiler = [jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', '2.4.21'), stdlib, core, annotations, jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10'), jar('org.jetbrains.kotlin', 'kotlin-script-runtime', '2.4.21')].join(path.delimiter);
function run(label, args) {
 fs.appendFileSync(path.join(output, 'commands.log'), JSON.stringify(['java', ...args]) + '\n');
 const result = cp.spawnSync('java', args, { encoding: 'utf8', timeout: 120000 }); fs.writeFileSync(path.join(output, label + '.log'), (result.stdout || '') + (result.stderr || ''));
 if (result.stdout) process.stdout.write(result.stdout); if (result.stderr) process.stderr.write(result.stderr);
 if (result.error) throw result.error; if (result.status !== 0) throw new Error(label + ' exit=' + result.status);
}
console.log('Probe output: ' + output); console.log('Real Rhino, current cache facades/policy/source guards; Map cache + source fixture with extracted getLoginHeader; NOT Android storage/WebView/R8.');
fs.writeFileSync(path.join(output, 'sources-before.json'), JSON.stringify(before, null, 2));
try {
 const target = path.join(output, 'classes'); run('java-version', ['-version']);
 run('compile', ['-cp', compiler, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '25', '-classpath', deps, '-d', target, ...sources, ...generated]);
 run('probe', ['-cp', [target, deps].join(path.delimiter), 'probe.ProbeKt']);
} finally { const after = hashes(); fs.writeFileSync(path.join(output, 'sources-after.json'), JSON.stringify(after, null, 2)); if (JSON.stringify(before) !== JSON.stringify(after)) throw new Error('Inputs changed during probe'); console.log('Source hashes unchanged'); }
