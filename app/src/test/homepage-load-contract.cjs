// COR-075A4：宿主接线契约；实际代次行为由 Kotlin 测试覆盖。
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = fs.readFileSync('app/src/main/java/io/legado/app/ui/main/homepage/HomepageViewModel.kt', 'utf8').replace(/\r\n/g, '\n');
const section = (start, end) => vm.slice(vm.indexOf(start), vm.indexOf(end, vm.indexOf(start)));
const tests = [
 ['惰性任务使用项目execute链并在启动前登记清理', () => {
   const start = section('    private fun startLoad(', '    private val refreshGenerations');
   assert.ok(start.includes('executeLazy('));
   assert.ok(!start.includes('viewModelScope.launch'));
   assert.ok(start.indexOf('invokeOnCompletion') < start.indexOf('job.start()'));
   assert.ok(start.indexOf('loadJobs.put') < start.indexOf('job.start()'));
   assert.ok(start.includes('.onError'));
 }],
 ['加载入口在挂起读取后拒绝过期配置', () => {
   assert.ok(vm.includes('val generation = loadGenerations.current(ui.globalId)'));
   assert.ok(vm.includes('module != null && isCurrentLoad(ui.globalId, generation)'));
   const refresh = section('    fun refreshButtonGroup(', '    fun onKindUrlClick(');
   assert.ok(refresh.includes('val generation = loadGenerations.current(globalId)'));
   assert.ok(refresh.includes('if (isCurrentLoad(globalId, generation)) loadModule(module)'));
 }],
 ['配置替换失效旧模块和Tab任务并清除内容', () => {
   const update = section('    fun updateModule(', '    /**');
   assert.ok(update.includes('nextLoadGeneration(globalId)'), '配置替换必须递增模块代次');
   assert.ok(update.includes('key == globalId') && update.includes('key.startsWith("${globalId}_tab_")'), '必须同时取消模块与Tab任务');
   assert.ok(update.includes('loadJobs.remove(key)?.cancel()'), '必须取消匹配的在途任务');
   assert.ok(update.includes('_moduleContentStates.update { it - globalId }'), '必须清除旧配置内容');
   assert.ok(update.indexOf('nextLoadGeneration(globalId)') < update.indexOf('_moduleContentStates.update { it - globalId }'), '先失效再清内容');
   assert.ok(update.indexOf('gateway.upsertAll') < update.indexOf('_moduleContentStates.update { it - globalId }'), '保存成功后才清内容');
 }],
 ['分页入口不能在未登记协程中查询再启动旧页', () => assert.doesNotMatch(section('    fun loadMoreRankingTab(', '    /**'), /viewModelScope\.launch|gateway\.getById|rssSourceDao/)],
 ['排行榜 DAO 在登记任务的异常边界内', () => assert.match(section('    private fun loadRankingTab(', '    fun loadMoreRankingTab('), /startLoad\(jobKey\)\s*\{\s*kotlin\.runCatching\s*\{\s*val module = gateway\.getById[\s\S]*?rssSourceDao\.getByKey/)],
 ['排行榜初始化不能在登记前查 DAO', () => assert.doesNotMatch(section('        if (rankingCategoryPairs != null', '        startLoad(module.id)'), /rssSourceDao/)],
 ['任务清理由 startLoad 唯一持有', () => assert.equal((vm.match(/invokeOnCompletion/g) || []).length, 1)],
 ['刷新延迟后校验刷新身份', () => assert.match(vm, /delay\(400\)[\s\S]*?refreshGenerations\.isCurrent\("refresh", refreshGeneration\)/)],
 ['空刷新目标主动结束', () => assert.match(vm, /if \(targetIds\.isEmpty\(\)\)\s*\{\s*_isRefreshing\.value = false/)],
 ['Tab选择不再在未登记协程查询', () => assert.doesNotMatch(section('    fun selectRankingTab(', '    // ==================== 多分类'), /viewModelScope\.launch|gateway\.getById|rssSourceDao/)],
];
let failed = 0;
for (const [name, run] of tests) {
 try { run(); console.log(`PASS ${name}`); }
 catch (error) { failed++; console.error(`FAIL ${name}: ${error.message.split('\n')[0]}`); }
}
assert.equal(failed, 0, `${failed} contract checks failed`);
