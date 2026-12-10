// REL-D417D：补充行为测试之外，守住 Android 宿主上的错误出口和初始化重试接线。
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.resolve(__dirname, '../../..');
const vm = fs.readFileSync(path.join(root, 'app/src/main/java/io/legado/app/ui/book/explore/ExploreShowViewModel.kt'), 'utf8');
const controller = fs.readFileSync(path.join(root, 'app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowController.kt'), 'utf8');
const tests = [
  ['初始化有可见错误出口并在注册后启动', () => assert.match(vm, /executeLazy\s*\{\s*loadSourceData[\s\S]*?\.onError\s*\{[\s\S]*?errorLiveData\.postValue[\s\S]*?\.start\(\)/)],
  ['缺少书源或URL不能静默返回', () => assert.doesNotMatch(vm, /if \(source == null \|\| url == null\) return/)],
  ['默认分类解析错误不能被替换为空列表', () => assert.doesNotMatch(vm, /getOrDefault\(emptyList\(\)\)/)],
  ['重试可以重新初始化', () => assert.match(vm, /fun retryExplore\(\)[\s\S]*?initData\(/)],
  ['错误重试通过VM恢复入口', () => assert.match(controller, /forceLoad && footer\.isError[\s\S]*?viewModel\.retryExplore\(\)/)],
];
let failed = 0;
for (const [name, run] of tests) {
  try { run(); console.log(`PASS ${name}`); }
  catch (error) { failed++; console.error(`FAIL ${name}: ${error.message.split('\n')[0]}`); }
}
assert.equal(failed, 0, `${failed} contract checks failed`);
