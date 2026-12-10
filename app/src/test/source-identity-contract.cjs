const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.resolve(__dirname, '../../..');
const base = fs.readFileSync(path.join(root, 'app/src/main/java/io/legado/app/data/entities/BaseSource.kt'), 'utf8');
assert.match(base, /interface BaseSource : JsExtensions, com\.script\.rhino\.ScriptSourceIdentity/);
assert.match(base, /private fun storageKey\(\): String = com\.script\.rhino\.ScriptSourceAccess\.key\(this\)/);
for (const prefix of ['loginHeader_', 'userInfo_', 'sourceVariable_', 'v_']) {
  const calls = base.split('\n').filter(line => line.includes('CacheManager.') && line.includes(prefix));
  assert.ok(calls.length > 0, prefix);
  for (const line of calls) assert.ok(line.includes('${storageKey()}'), line);
}
const evalBody = base.slice(base.indexOf('private fun evalJSInternal('));
assert.ok(evalBody.indexOf('val sourceKey = storageKey()') < evalBody.indexOf('buildScriptBindings'));
assert.match(evalBody, /ScriptCacheManager\(sourceKey\)/);
assert.match(base, /CookieStore\.replaceCookie\(storageKey\(\), it\)/);
assert.match(base, /CookieStore\.removeCookie\(storageKey\(\)\)/);
console.log('PASS source storage contract: login header/info read-write-delete, variables, nested eval');

// 从生产文件提取未改写的方法体，在 JVM 替身缓存上实际执行；不模拟 Android 加密和 Cookie 行为。
function method(name) {
  const start = base.indexOf('    fun ' + name + '(');
  assert.ok(start >= 0, name);
  const open = base.indexOf('{', start);
  let depth = 1, end = open + 1;
  for (; depth; end++) { if (base[end] === '{') depth++; if (base[end] === '}') depth--; }
  return base.slice(start, end);
}
const fixture = `package com.script.rhino
import org.junit.Assert.*
import org.junit.Test
object CacheManager {
    val values = HashMap<String, String>()
    fun get(key: String) = values[key]
    fun put(key: String, value: String) { values[key] = value }
    fun delete(key: String) { values.remove(key) }
}
interface ProductionSourceMethods : ScriptSourceIdentity {
    private fun storageKey() = ScriptSourceAccess.key(this)
${['getLoginHeader', 'removeLoginInfo', 'setVariable', 'putVariable', 'getVariable'].map(method).join('\n')}
}
class ProductionSourceMethodsTest {
    class Source(var url: String) : ProductionSourceMethods { override fun getKey() = url }
    @Test fun realMethodsRejectForgedReadsAndWritesAndKeepNativeKeys() {
        val victim = Source("victim")
        CacheManager.put("loginHeader_victim", "secret")
        victim.putVariable("original")
        assertEquals("secret", victim.getLoginHeader())
        val cx = org.htmlunit.corejs.javascript.Context.enter() as RhinoContext
        val previous = cx.allowScriptRun
        try {
            ScriptSourceAccess.bind(victim)
            cx.allowScriptRun = true
            assertEquals("secret", victim.getLoginHeader())
            val fake = Source("victim")
            assertThrows(SecurityException::class.java) { fake.getLoginHeader() }
            assertThrows(SecurityException::class.java) { fake.removeLoginInfo() }
            assertThrows(SecurityException::class.java) { fake.putVariable("tampered") }
            assertThrows(SecurityException::class.java) { fake.setVariable(null) }
            assertEquals("original", victim.getVariable())
            victim.putVariable("own")
            assertEquals("own", victim.getVariable())
        } finally { cx.allowScriptRun = previous; org.htmlunit.corejs.javascript.Context.exit() }
    }
}
`;
fs.mkdirSync(path.join(root, 'app/build/source-identity-probe'), { recursive: true });
fs.writeFileSync(path.join(root, 'app/build/source-identity-probe/ProductionSourceMethodsTest.kt'), fixture);
