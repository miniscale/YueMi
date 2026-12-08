// 约束窗口抽取的调用时序、列表特有行为和 LeakCanary 坐标。
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../../..');
const read = name => fs.readFileSync(path.join(root, name), 'utf8');
const base = 'app/src/main/java/io/legado/app/lib/prefs/';
for (const name of ['EditTextPreferenceDialog', 'ListPreferenceDialog', 'MultiSelectListPreferenceDialog']) {
  const text = read(base + name + '.kt');
  assert.match(text, /super\.onStart\(\)\s*dialog\?\.window\?\.applyPreferenceEInkStyle\(\)/, name + ' must use shared Window assembly after super');
  assert.equal(text.includes('WindowManager.LayoutParams.FLAG_DIM_BEHIND'), false);
  assert.match(text, /decorView\?\.post/);
  for (const button of ['NEGATIVE', 'POSITIVE', 'NEUTRAL']) assert.ok(text.includes('getButton(AlertDialog.BUTTON_' + button + ')?.setTextColor(accentColor)'));
  if (name !== 'EditTextPreferenceDialog') assert.match(text, /listView\?\.forEach\s*\{\s*it\.applyTint\(accentColor\)/);
}
const helper = read(base + 'PreferenceDialogWindow.kt');
for (const token of ['if (!AppConfig.isEInkMode) return', 'clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)', 'attr.dimAmount = 0.0f', 'attr.windowAnimations = 0', 'R.color.transparent', 'Gravity.TOP', 'Gravity.BOTTOM', '2.dpToPx()', 'R.drawable.bg_eink_border_dialog']) assert.ok(helper.includes(token), token);
const catalog = read('gradle/libs.versions.toml');
assert.match(catalog, /leakcanary = "2\.14"/);
assert.match(catalog, /leakcanary-android = \{ module = "com\.squareup\.leakcanary:leakcanary-android", version\.ref = "leakcanary" \}/);
const build = read('app/build.gradle');
assert.match(build, /debugImplementation\(libs\.leakcanary\.android\)/);
assert.equal((build.match(/leakcanary/g) || []).length, 1);
console.log('PASS preference lifecycle/list tint and debug-only LeakCanary 2.14 source contracts');
