// 直接编译生产 helper，以轻量 Android 替身对照原来的窗口装配行为；不启动 Gradle。
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { spawnSync } = require('node:child_process');
const root = path.resolve(__dirname, '../../..');
const cache = path.join(os.homedir(), '.gradle/caches/modules-2/files-2.1');
function jar(group, artifact, version) {
  const dir = path.join(cache, group, artifact, version);
  for (const hash of fs.readdirSync(dir)) {
    for (const name of fs.readdirSync(path.join(dir, hash))) {
      if (name.endsWith('.jar') && !name.endsWith('-sources.jar') && !name.endsWith('-javadoc.jar')) return path.join(dir, hash, name);
    }
  }
  throw Error('Missing cached jar: ' + artifact);
}
const cp = [
  ['org.jetbrains.kotlin', 'kotlin-reflect', '2.2.10'],
  ['org.jetbrains.kotlin', 'kotlin-compiler-embeddable', '2.4.21'],
  ['org.jetbrains.kotlin', 'kotlin-stdlib', '2.4.21'],
  ['org.jetbrains.kotlin', 'kotlin-script-runtime', '2.4.21'],
  ['org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0'],
  ['org.jetbrains', 'annotations', '23.0.0']
].map(args => jar(...args)).join(path.delimiter);
const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'preference-window-test-'));
function run(args) {
  const result = spawnSync('java', args, { encoding: 'utf8', timeout: 30000 });
  process.stdout.write(result.stdout || ''); process.stderr.write(result.stderr || '');
  if (result.status !== 0) throw Error('JVM probe failed: ' + result.status);
}
try {
  const files = {
    'Window.kt': `package android.view
object Gravity { const val TOP = 48; const val BOTTOM = 80 }
object WindowManager { class LayoutParams(var gravity: Int, var dimAmount: Float = 0.6f, var windowAnimations: Int = 123) { companion object { const val FLAG_DIM_BEHIND = 2 } } }
class View { var background = -1; var padding = listOf(9, 8, 7, 6); fun setBackgroundResource(value: Int) { background = value }; fun setPadding(a: Int, b: Int, c: Int, d: Int) { padding = listOf(a,b,c,d) } }
class Window(gravity: Int) { var attributes = WindowManager.LayoutParams(gravity); val decorView = View(); var flags = 6; var background = -2; fun clearFlags(value: Int) { flags = flags and value.inv() }; fun setBackgroundDrawableResource(value: Int) { background = value } }
`,
    'R.kt': `package io.legado.app
object R { object color { const val transparent = 1 }; object drawable { const val bg_eink_border_bottom = 2; const val bg_eink_border_top = 3; const val bg_eink_border_dialog = 4 } }
`,
    'Config.kt': `package io.legado.app.help.config
object AppConfig { var isEInkMode = false }
`,
    'Dp.kt': `package io.legado.app.utils
var density = 1f
fun Int.dpToPx(): Int = (this * density).toInt()
`,
    'Probe.kt': `package io.legado.app.lib.prefs
import android.view.*
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.*
fun snapshot(w: Window): List<Any> = listOf(w.flags, w.attributes.gravity, w.attributes.dimAmount, w.attributes.windowAnimations, w.background, w.decorView.background, w.decorView.padding)
fun main() {
  var cases = 0
  for (eink in listOf(false, true)) for (gravity in listOf(Gravity.TOP, Gravity.BOTTOM, 17, Gravity.TOP or 1)) for (scale in listOf(1f, 2.5f)) {
    AppConfig.isEInkMode = eink
    density = scale
    val actual = Window(gravity)
    val expected = Window(gravity)
    // 保留原 onStart 装配作为行为基准，包括对组合 gravity 的 else 处理。
    if (AppConfig.isEInkMode) {
      expected.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
      val attr = expected.attributes
      attr.dimAmount = 0.0f
      attr.windowAnimations = 0
      expected.attributes = attr
      expected.setBackgroundDrawableResource(R.color.transparent)
      when (attr.gravity) {
        Gravity.TOP -> expected.decorView.setBackgroundResource(R.drawable.bg_eink_border_bottom)
        Gravity.BOTTOM -> expected.decorView.setBackgroundResource(R.drawable.bg_eink_border_top)
        else -> {
          val padding = 2.dpToPx()
          expected.decorView.setPadding(padding, padding, padding, padding)
          expected.decorView.setBackgroundResource(R.drawable.bg_eink_border_dialog)
        }
      }
    }
    actual.applyPreferenceEInkStyle()
    check(snapshot(actual) == snapshot(expected)) { "Mismatch eink=$eink gravity=$gravity density=$scale" }
    actual.applyPreferenceEInkStyle()
    check(snapshot(actual) == snapshot(expected)) { "Repeated onStart changed style" }
    cases++
  }
  println("PASS preference production helper: $cases EInk/gravity/density cases and repeated onStart")
}
`
  };
  const sources = Object.entries(files).map(([name, content]) => {
    const file = path.join(temp, name); fs.writeFileSync(file, content); return file;
  });
  const output = path.join(temp, 'classes');
  run(['-cp', cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', cp, '-d', output,
    path.join(root, 'app/src/main/java/io/legado/app/lib/prefs/PreferenceDialogWindow.kt'), ...sources]);
  run(['-cp', cp + path.delimiter + output, 'io.legado.app.lib.prefs.ProbeKt']);
  // 行为替身不证明平台 API 签名，额外对真实 Android SDK 编译同一个生产 helper。
  const sdk = process.env.ANDROID_HOME || path.join(os.homedir(), 'AppData/Local/Android/Sdk');
  const androidJar = process.env.ANDROID_JAR || path.join(sdk, 'platforms/android-37.0/android.jar');
  if (!fs.existsSync(androidJar)) throw Error('Missing Android SDK jar: set ANDROID_JAR');
  run(['-cp', cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', cp + path.delimiter + androidJar, '-d', path.join(temp, 'sdk-classes'),
    path.join(root, 'app/src/main/java/io/legado/app/lib/prefs/PreferenceDialogWindow.kt'),
    ...sources.filter(file => !['Window.kt', 'Probe.kt'].includes(path.basename(file)))]);
  console.log('PASS preference production helper: compilation against real Android SDK');
} finally { fs.rmSync(temp, { recursive: true, force: true }); }
