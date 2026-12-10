// REL-E93D3：读取失败必须可见并可重试；空结果仍是正常空态。
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.resolve(__dirname, '../../..');
const read = (relative) => fs.readFileSync(path.join(root, relative), 'utf8');
const base = read('app/src/main/java/io/legado/app/ui/source/BaseContentSearchDialog.kt');
const replaceVm = read('app/src/main/java/io/legado/app/ui/replace/ReplaceRuleContentSearchViewModel.kt');
const replaceDialog = read('app/src/main/java/io/legado/app/ui/replace/ReplaceRuleContentSearchDialog.kt');
const speakVm = read('app/src/main/java/io/legado/app/ui/book/read/config/SpeakEngineContentSearchViewModel.kt');
const speakDialog = read('app/src/main/java/io/legado/app/ui/book/read/config/SpeakEngineContentSearchDialog.kt');
const tests = [
  ['错误文案是合法单行Kotlin表达式', () => {
    const line = base.split(/\r?\n/).find(line => line.includes('label.text ='));
    assert.equal(line.trim(), 'label.text = "读取或查询失败：${error.localizedMessage.orEmpty()}" + System.lineSeparator() + "点击重试"');
  }],
  ['替换规则读取先注册失败回调再启动', () => {
    assert.match(replaceVm, /executeLazy\s*\{[\s\S]*?\.onSuccess\s*\{[\s\S]*?\.onError\s*\{\s*onError\(it\)[\s\S]*?\.start\(\)/);
  }],
  ['朗读引擎读取先注册失败回调再启动', () => {
    assert.match(speakVm, /executeLazy\s*\{[\s\S]*?\.onSuccess\s*\{[\s\S]*?\.onError\s*\{\s*onError\(it\)[\s\S]*?\.start\(\)/);
  }],
  ['两个搜索对话框都把读取错误接入可见错误态', () => {
    assert.match(replaceDialog, /loadSourceItems\(allSources, ::showLoadError, callback\)/);
    assert.match(speakDialog, /loadSourceItems\(allSources, ::showLoadError, callback\)/);
    assert.match(replaceDialog, /viewModel\.loadRules\(allSources, onError\)/);
    assert.match(speakDialog, /viewModel\.loadEngines\(onError\)/);
  }],
  ['基类区分空成功与读取失败并提供重试', () => {
    assert.match(base, /catch \(error: kotlinx\.coroutines\.CancellationException\)/);
    assert.match(base, /catch \(error: Exception\)[\s\S]*?showErrorState\(error\) \{ doSearch\(query\) \}/);
    assert.match(base, /if \(allSourceItems\.isEmpty\(\)\)[\s\S]*?showResults\(emptyList\(\)\)/);
    assert.match(base, /label\.setOnClickListener \{ retry\(\) \}/);
  }],
  ['读取回调受代次与视图生命周期保护', () => {
    assert.match(base, /generation != loadGeneration \|\| view == null/);
    assert.match(base, /onDestroyView\(\)[\s\S]*?loadGeneration\+\+[\s\S]*?searchGeneration\+\+[\s\S]*?searchJob\?\.cancel\(\)/);
  }],
];
let failed = 0;
for (const [name, run] of tests) {
  try { run(); console.log(`PASS ${name}`); }
  catch (error) { failed++; console.error(`FAIL ${name}: ${error.message.split('\n')[0]}`); }
}
assert.equal(failed, 0, `${failed} contract checks failed`);
