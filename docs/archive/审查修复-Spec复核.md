# 审查修复 Spec 独立复核

## 2026-12-10 设备复验最终证据

整组 runner 首次复验在 `app/build/device-audit-resume-Kycwr3/` 出现18/19，缺失书源的 footer 错误终态断言失败；随后该方法独立复跑 `app/build/audit-explore-rerun.log:18-20` 为 **OK (1 test)**，再按原顺序整组复跑 `app/build/audit-device-final-run.log:1824-1833` 为 **OK (19 tests)**，runner exit0，安装成功。最终通过支持该真实Activity错误与显式重试场景，但首次失败说明执行有不稳定性，不能视为多轮稳定性证明。既有10满足/4部分满足计数保持；仍保留 Release R8/API28、真实60秒超时、完整网络组合与滚动帧性能等缺口。

## 2026-12-10 前一次真机接续复核（历史结果）

本节覆盖后文历史时点的“尚未安装/Android未运行”描述。恢复上次日志确认主应用和测试包均已安装Success；修复测试支架后，本轮设备BRQ_AN00实跑`app/build/device-audit-resume-UZHE1c/instrumentation.log:282`为 **OK (19 tests)**，执行器exit0。详细范围见[真机验证记录](审查修复-真机验证记录.md)。

- SEC-6C847：真实BookSource/Room缓存/Android加密、COOKIE_READ两态及真实WebView桥已通过；Android只读包装器对URL赋值是忽略，已核对源key与同源头不变，伪造源仍以SecurityException拒绝。Release R8及同源原生网络请求/备份仍未组合验证，继续部分满足。
- COR-C830A/COR-CDB91：真实Room生成DAO的127条同时间戳分页、精确删除、强制统计失败后回滚已通过；不再把Room事务包装未运行列为当前缺口。连续Room失效到VM/UI全链路仍未覆盖。
- PRF-00325：真实BookRepository+Room批量准备后消费50行，实际书籍SELECT为1次；撤销“没有真实SQL计数”的旧缺口，完整UI预取/网络并发取消/帧耗时仍待测，继续部分满足。
- PRF-6E048：50张真实WebView封面共108000000字节，新缓存保留10800000字节，预算12582912字节，严重压力后0；最近项命中且未回收外部持有位图。此为缓存保留量，测试本身持有50张位图，不能声称进程堆下降90%。渲染p95=2147ms不代表滚动帧耗时；GC/帧率/基线命中率未测，继续部分满足。
- REL-D417D：真实Activity缺源错误终态及重试已过；Debug禁用60000ms超时，尚不能升级真实超时链验收，继续部分满足。
- 其他已过设备场景：首页任务完成与替换清理、两搜索VM真实读取及主线程回调、RSS局部绑定、权限请求分类及回调清理、上传文件目标边界、真实删除DAO。设备测试没有覆盖原tests所有UI组合。

补充：目标Gradle回归20项全通过，覆盖缓存预算5、私有键策略2、元数据Loader2、Pager6、RSS绑定5；XML无跳过。RSS失败支架修复保留原断言，生产逻辑未变。它不补齐上述设备/网络/性能缺口。

综上仍维持 **10满足、4部分满足**；新增真机证据收窄缺口，不能据19项通过关闭全部14项修复验收。code-review技能本轮调用不可用，人工按Spec复核，未冒称技能运行成功。


> 对象：`.logistics/runs/20261210-013816-03430a-master/verdict.json` 的 14 项 finding，逐项对照 brief/evidence/fix/tests。2026-12-10 二次读取当前工作区更新。本报告仅评价 Spec；“满足”表示静态实现覆盖行为契约，不等于 Android 编译或设备验收通过。本复核者未运行测试、Gradle、打包、安装、提交或推送；本轮仅获准修改此报告，不修改源码。

## 当前结论

**满足 10 项、部分满足 4 项、不满足 0 项、无法确认 0 项。** 三项初审问题的当前状态已经变化：内容查询普通字符串跨行语法问题已消失；首页 `updateModule` 已接入模块/Tab 取消与代次失效；缓存凭据替代入口已接入可信对象身份保护，不能再把旧实现的静态调用链写成当前仍可绕过。缓存项保留“部分满足”是因为真实 Android 凭据/权限组合验证仍缺证据，不是仍断言初审绕过成立。

已读 `CLAUDE.md`、`docs/project-rules/README.md`、coroutine/repository/api/testing 规则，以及 compose 总纲、state-events、performance、testing、migration-review。以下路径均相对仓库根目录，行号以二复核读取快照为准；并发编辑后可能移动。

## 逐项结果与证据

### COR-075A4 — 满足（静态实现及局部任务链证据）

- `app/src/main/java/io/legado/app/ui/main/homepage/HomepageViewModel.kt:138-155`：首屏和分页任务统一登记，LAZY 先登记再启动，完成按 `remove(key, job)` 清理，旧任务不能移除新任务。
- 同文件 `:693` 附近：分页启动前占 loading、推进模块代次，成功/失败只更新同代；`:918` 附近刷新使旧代次失效、取消任务。排行榜同时校验模块代次与 Tab 代次。
- **二复核修正**：同文件 `:1508-1541` 的真实 `updateModule` 已在保存成功后 `nextLoadGeneration(globalId)`，取消模块及 `${globalId}_tab_` 任务，清除旧内容，再通知配置变化。`:478-481` 和 `:754-756` 在挂起读取配置返回后也检查代次，防止读取旧配置后重新发起任务。初审“配置替换未失效”不再成立。
- 测试：`app/src/test/java/io/legado/app/ui/main/homepage/ModuleLoadGenerationsTest.kt` 已写过期成功/失败、模块与 Tab 身份测试；`app/src/test/homepage-load-contract.cjs:7-28` 包含真实宿主配置失效及挂起配置读取检查。接续根会话亲跑homepage-task-probe，6/6通过：真实任务表/startLoad和保存后失效片段、100次同步完成、替代任务清理及旧URL晚到成功/失败均有运行证据。输出目录为C:/Users/minis/AppData/Local/Temp/homepage-task-SQ8JG8/；配置保存、网络与平台为桩，仍建议补完整宿主分页与刷新集成，Android未运行。

### COR-E6462 — 满足（静态实现及局部 JVM 证据）

- `app/src/main/java/io/legado/app/domain/model/ReadTimelinePager.kt:37-58`：筛选/模式刷新同步递增代次、取消首屏及分页、替换不可变查询身份；launch 前占位阻止连续重复加载。
- 同文件 `:62-80`：旧查询结果不发布，失败/finally 还检查 `requestToken`，**二复核新增保护**使同一代的旧元数据任务不能清掉下一页 loading。`app/src/test/java/io/legado/app/ui/book/readRecord/ReadTimelinePagerTest.kt:86-113` 覆盖该 overlap。
- `app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordViewModel.kt` 搜索/日期/模式入口同步刷新；`app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordScreen.kt:379,434` 附近有首屏/分页错误和显式重试。
- 最新 DTO 迁移后 `app/build/timeline-pager-probe/run-hdee5x33/timeline-tests.log:6` 已独立读取到 `OK (7 tests)`：真实生产 Pager/领域模型及原 Pager4项、合并3项测试，无 ReadRecordSession 实体替身。涵盖旧 A 分页晚于 B、同查询失效、失败重试、同代元数据 overlap、精确成员和设备/作者/间隔边界。该次源文件前后 hash 文件12项一致。不能据此声称 Room/Compose/ViewModel 宿主集成通过；建议补日期及模式接线测试。

### COR-CDB91 — 满足（静态实现）

- `app/src/main/java/io/legado/app/domain/model/ReadTimelineSession.kt:4-48`：已迁移为完整字段的纯领域 ReadTimelineRecord，显示模型携带全部原始成员，同设备/书名/作者才合并；Repository 在 `app/src/main/java/io/legado/app/data/repository/ReadRecordRepository.kt:170-179` 映射实体字段，UI 传整行，VM 通过 deleteTimelineSessions 删除其 members。DTO迁移后7项Pager/合并测试日志已读取，覆盖ID/设备/书名/作者/结束时间/字数等成员字段保留。
- 最新 `app/src/main/java/io/legado/app/data/repository/ReadRecordRepository.kt:398-403` 仅提取精确成员ID并委托DAO；`app/src/main/java/io/legado/app/data/dao/ReadRecordDao.kt:229-288` 的具体 `@Transaction deleteSessionsAndRebuild` 承接无效ID过滤、去重、500条分批重读/删除、真实设备/书名/作者分组、逐日重建与总计更新。已静态核对迁移前后语义：仍以库内身份/日期为准，不按显示区间扩大范围，删尽移除统计，非空汇总以0为下限。Room生成事务包装及回滚仍未运行验证。
- `app/src/test/java/io/legado/app/data/repository/ReadRecordRepositoryTest.kt:484,528` 已写其他设备保留、重复成员、相邻未合并行保留及删尽后的空统计。未执行真实事务回滚与 DAO 抛错测试；VM 删除失败用户反馈仍需补充验证，建议后续覆盖失败后的列表及统计一致性。

### COR-D5B12 — 满足（静态实现）

- `app/src/main/java/io/legado/app/data/repository/ReadRecordRepository.kt:149` 会话 Flow 转失效通知，没有按行数去重；`app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordViewModel.kt:218-251` 订阅每次会话失效，清仓库元数据代次并刷新分页。观察失败有日志、可见错误与显式重订阅入口，不做无限自动重试。
- Pager 的 generation/requestToken 防止失效前旧分页及旧收尾恢复已删除行。二复核确认已移除 VM 章节/封面字符串缓存，旧挂起读取不再回填已清空的 VM 缓存。
- 局部 Pager 测试覆盖同查询失效拒绝旧页，但 Fake DAO 的一次性 `flowOf` 不能证明真实 Room 连续失效；建议补删除/批删/新增/合并/等量更新的真实 Room→VM→列表和统计链路。此限制不表述为已跑通过。

### COR-C830A — 满足（静态实现及真实 SQLite SQL 证据）

- `app/src/main/java/io/legado/app/data/dao/ReadRecordDao.kt:178-190`：`ORDER BY startTime DESC, id DESC`，条件为时间小于或同时间且 ID 更小；`app/src/main/java/io/legado/app/domain/model/ReadTimelinePager.kt:50` 从最后一个原始成员生成复合游标。
- `app/src/main/java/io/legado/app/data/repository/ReadRecordRepository.kt:156-167` 用 require 强制时间和 ID 成对，首屏均为空，拒绝半游标，并将实体完整映射到领域快照。
- **新增已读取证据**：`app/build/read-timeline-sql-probe/run-td8qa758/probe.log:9-20` 为11场景全部通过，退出0；127条同时间戳分页 `[50,50,27,0]`，203条混合时间戳 `[50,50,50,50,3,0]`，100条整页后空页，以及空表、书名/作者搜索、日期、组合筛选和无匹配。逐场景断言完整ID集合、恰好一次、复合排序及空终页。探针严格提取生产 @Query 原SQL而非重写筛选器，SQL SHA256为 `17d102cd08f7cc057284a3dac5f68efb34c178ab6e21eaceb55f10c5adaffa60`；前后DAO/实体摘要一致，当前DAO读取到的查询逻辑一致。
- 范围：Python3.12.14/SQLite3.53.1内存库、最小字段表及本机localtime；不是 Android/Room 生成DAO、迁移、Flow或最低Android SQLite版本验证。这些仍建议后续补充，不把本探针称为Room通过。

### SEC-6C847 — 部分满足（初审替代入口已修复，Android 验证仍缺）

- `app/src/main/java/io/legado/app/help/ScriptCachePolicy.kt:9-22` 统一拒绝私有键；`app/src/main/java/io/legado/app/help/ScriptCacheManager.kt:12-95` 将内存/磁盘/数值/字节/写删入口全部经过策略，WebView 门面只暴露字符串。Rhino 原始缓存类黑名单见 `modules/rhino/src/main/java/com/script/rhino/RhinoClassShutter.kt:122-127`。
- **最终源码复核**：`modules/rhino/src/main/java/com/script/rhino/ScriptSourceAccess.kt:19-40,56-74` 仅允许非脚本宿主绑定，使用弱引用对象身份快照，脚本构造的同 URL 对象不继承授权；新增 bindHost 在脚本上下文显式拒绝再登记，绑定对象的源身份字段写入也被拒绝。`modules/rhino/src/main/java/com/script/ScriptBindings.kt:48-56` 在宿主 source 注入时登记；`modules/rhino/src/main/java/com/script/rhino/ScriptPermissionAccess.kt:60-70` 覆盖属性赋值及 setter 调用。
- `app/src/main/java/io/legado/app/data/entities/BaseSource.kt:73,146-180,232-300` 的登录头、登录信息、变量读写删均改用 `storageKey()`；`:369-370` 在宿主 eval 建绑定前调用 bindHost(this)，再取存储key，脚本嵌套调用因 bindHost 拒绝，正常宿主入口能建立可信身份。因此初审 new BookSource/改 URL/getLoginHeader 的静态绕过链不再成立。原生登录/备份保留旧存储键，脚本普通共享键仍保持原语义。
- 已读取 `modules/rhino/src/test/java/com/script/rhino/ScriptSourceAccessTest.kt`、`ScriptSourceEvalTest.kt:10-24`：真实 Rhino/生产绑定器测试可信同源、脚本构造、嵌套再登记、属性及显式 setter；其 BookSource 是 JVM 替身，只验证边界，不包含 Android 缓存、加密或 Cookie。`app/src/test/source-identity-contract.cjs:20-68` 还提取部分生产方法用于合成缓存探针。
- `docs/archive/审查修复-安全证据.md:35-49` 已更新并报告 source-identity-probe 的 `OK (4 tests)` 及源码契约成功，描述可信同源、伪造/变更身份和嵌套登记拒绝；本复核者已独立核对当前源码及测试，但未取得原始运行日志和该次输入hash，故该次4项列为owner文档记录。接续根会话本轮已另外亲跑source-identity-probe的4项真实Rhino局部测试及源存储契约，exit0；这不是初审者亲跑，也不补齐Android凭据组合门禁。
- 缺口：上述局部证据不能等同真实 Android BaseSource 两源凭据、COOKIE_READ 关闭、WebView/R8 及同源原生网络登录组合验收。建议补这些原 tests；未执行的部分不得写通过。

### SEC-C26A2 — 满足（静态实现）

- `app/src/main/java/io/legado/app/model/localBook/BookFileTarget.kt:11-35` 拒绝空白、点路径、分隔符、控制字符、绝对及驱动器路径，验证 canonical target 完整父目录等于根目录。
- `app/src/main/java/io/legado/app/model/localBook/LocalBook.kt:437-458` 在 SAF 查找/创建及文件输出前校验；合法名称不改写，同名覆盖保持；`app/src/main/java/io/legado/app/web/HttpServer.kt:86-95` 仍先认证再解析 multipart。
- `app/src/test/java/io/legado/app/model/localBook/BookFileTargetTest.kt` 已写非法名、外部文件保护、合法覆盖及 canonical 目标测试。HTTP 401、SAF Provider 未实测；一般目录并发替换 TOCTOU 窗口仍按安全证据文档列为限制，不夸大为已验证完整文件系统沙箱。

### REL-D417D — 部分满足

- `app/src/main/java/io/legado/app/help/coroutine/Coroutine.kt:235-248` 以本层 timeout-null 加 TimedResult 装箱区分自身超时/合法 null/父取消，自身超时转 TimeoutException 进入 error；finally 保留许可释放。
- `app/src/main/java/io/legado/app/ui/book/explore/ExploreShowViewModel.kt:264-296` 发错误；`app/src/main/java/io/legado/app/ui/book/explore/ExploreShowActivity.kt:63` 接到 controller；`app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowController.kt:328-336` 清 loading/设错误并保留显式重试链。
- 最新 `app/src/test/java/io/legado/app/help/coroutine/CoroutineTest.kt:23-88` 已补自身超时许可归还和父Scope主动cancel：先确认body进入且availablePermits=0，结束后availablePermits=1、tryAcquire成功、onFinally=1、success=0；父取消还验证task/parent取消、completion为CancellationException、onError=0。旧的三项仍覆盖自身超时、父超时、null。
- 已独立读取 `C:/Users/minis/AppData/Local/Temp/coroutine-timeout-6N8OKp/junit.log:7` 的 `OK (5 tests)` 以及前后3项一致输入hash；JUnitCore发现全部原测试，真实Coroutine.kt未改，只替身printOnDebug日志扩展。不再把许可/主动取消测试列为缺失，不承诺取消后的挂起finally能完成。
- 接续新增explore-timeout-chain-probe，4/4通过：真实Coroutine+完整Controller、动态提取VM初始化/重试方法，虚拟时间保持生产60000ms阈值，验证footer终态、保存参数重试、父取消及旧源拒绝。它使用读取/LiveData/Compose替身和Main调度接缝；完整真实VM的loadSourceData、Android LiveData/Activity生命周期及真实请求链路仍未验证，故继续部分满足。精确证据见异步可靠性文档末节。

### REL-E93D3 — 满足（静态实现及局部读取/状态证据）

- `app/src/main/java/io/legado/app/ui/replace/ReplaceRuleContentSearchViewModel.kt:16-31`、`app/src/main/java/io/legado/app/ui/book/read/config/SpeakEngineContentSearchViewModel.kt:16-23` 用 executeLazy 先注册成功/错误再启动，失败不再 callback(emptyList)。两个 Dialog 传递错误回调。
- `app/src/main/java/io/legado/app/ui/source/BaseContentSearchDialog.kt:729-754` 仅成功设置 sourcesLoaded，带视图/加载代次保护；`:979-1001` 提供可见错误与点击重试。**当前 :998 使用合法字符串 + System.lineSeparator()，初审跨真实换行普通字符串已被修复，不能再作为现状阻断。**
- 接续根会话亲跑content-search-contract的6项契约及content-search-read-probe的18项读取行为：完整真实BaseViewModel、两搜索VM和Coroutine，平台/DAO为桩，覆盖原异常、空集、非空、重试和父取消。另新增content-search-state-probe，从当前基类原样提取11个方法、15个字段和SourceFieldItem；11/11运行通过，覆盖双代次、销毁后的晚到成功/失败、源重读及点击重试。目录C:/Users/minis/AppData/Local/Temp/content-search-state-SVGwH4/保留提取代码、编译和运行日志及一致源码摘要。它不是完整Android Dialog编译、真实视图生命周期/事件分发、TextWatcher/防抖或绘制验收；这些限制继续保留。

### MNT-C9A87 — 满足（静态行为迁移）

- `app/src/main/java/io/legado/app/data/entities/Book.kt:427` 附近已无原 delete 方法；最新 `app/src/main/java/io/legado/app/domain/usecase/DeleteBookUseCase.kt:11-15` 仅接收 bookUrl:String，匹配当前书先清会话再删数据，Gateway亦为String边界，无Entity依赖。
- `app/src/main/java/io/legado/app/data/repository/BookDeletionRepository.kt:8-10` 构造注入 DAO，在数据层构造只带主键的Book用于删除；`app/src/main/java/io/legado/app/help/book/BookDeletion.kt:11-16` 从实体提取URL组装；`app/src/main/java/io/legado/app/ui/book/info/BookInfoViewModel.kt:618,753` 覆盖换源和删除。
- 已独立读取 `app/build/book-deletion-probe/run-zn1ewgff/domain-tests.log:6`（5项通过）和 `repository-tests.log:11`（2项通过）；前后hash8项一致。domain使用生产源码无实体替身，repository/组装使用最小Book/DAO/appDb/ReadBook替身，验证当前/非当前/空会话、失败及调用顺序。不能据此声称真实Room主键删除或设备阅读/换源回归通过，建议后续完成。

### MNT-F2D5D — 满足（静态实现）

- `app/src/main/java/io/legado/app/ui/rss/article/BaseRssArticlesAdapter.kt:29-100` 集中 payload、标题/日期、sourceOriginOption、空图及成功失败显隐和点击。
- `app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter1.kt:23-24` 保留 image_rss_article；`RssArticlesAdapter2.kt:23-24` 和 `RssArticlesAdapter4.kt:23-24` 保留 transparent_placeholder，各自 ViewBinding 保留。
- `app/src/test/java/io/legado/app/ui/rss/article/RssArticleBinderTest.kt` 已写 read/title、空图片、加载成功/失败和占位差异；建议补三样式列表复用/点击/网格切换设备回归，未声称运行通过。

### MNT-A6C1F — 满足（静态实现）

- `app/src/main/java/io/legado/app/lib/permission/Request.kt:67-85` 删除 SDK<M 私有分流，`:234-240` 保留 TYPE_REQUEST_SETTING=2 等协议常量；私有 toSetting 消失。
- `app/src/test/java/io/legado/app/lib/permission/RequestRoutingContractTest.kt:8-10` 检查协议和私有方法删除，不是完整权限路由测试。建议按原 tests 补 API28/新版本普通、通知、悬浮窗、电池权限设备回归及回调清理验证。

### PRF-6E048 — 部分满足

- `app/src/main/java/io/legado/app/help/glide/HtmlCoverCache.kt:5-43` 实际字节预算为堆上限 1/32、最多24MiB，超大项不缓存，裁剪/清空递增代次。
- `app/src/main/java/io/legado/app/help/glide/HtmlCoverRenderer.kt:40-75,91-98` 用 allocationByteCount，模板键包含实际内容，拒绝失效旧渲染回填；`app/src/main/java/io/legado/app/App.kt:84-91` 转发内存压力。渲染尺寸和取消/销毁保持。
- 根会话已亲跑真实HtmlCoverCache与BookFileTarget原JUnit，合计9项通过，验证局部预算/代次及路径校验。缺口：无真机50本实际分配、基线/新实现命中率、p95帧耗时和GC对比；`docs/archive/审查修复-封面缓存证据.md:11-13` 记录的Gradle在KSP失败、单测未执行是历史事件；不覆盖本轮非Gradle辅助类JUnit通过结果。建议完成测量再宣称性能验收；当前仅能认预算机制。

### PRF-00325 — 部分满足

- `app/src/main/java/io/legado/app/data/repository/BookRepository.kt:18-32` 页级批量读取并按name/author精确过滤，同实体提供章节/封面；`app/src/main/java/io/legado/app/data/repository/ReadRecordMetadataLoader.kt:19-64` 有空结果缓存、代次隔离、同键串行复用及共享四许可。
- 续跑修正：Pager现先调用onPrepare批量准备本页书籍，返回后复核generation，再发布列表；onPage只做封面补全。旧“先发布后批量准备”实测可能退化为50次DAO，已修复接线窗口；二复核 `app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordViewModel.kt:436-440` 已去掉VM字符串缓存，避免旧异步返回回填旁路缓存。
- `app/src/test/java/io/legado/app/data/repository/ReadRecordMetadataLoaderTest.kt:17-70` 覆盖50键一次回调、四路峰值、同键及空值失效；最新 DTO 版 `app/build/timeline-pager-probe/run-hdee5x33/metadata-tests.log:6` 已独立读取 `OK (2 tests)`。探针实际编译生产 Loader/Key 和原测试，只替身 Book 的三个所需字段；统计的是Fake回调而非真实SQL，不据此宣称SQL目标已达成。
- 缺口：实际UI消费/预取启动顺序下“≤2次”SQL未计数，封面网络并发/取消失效未做真实链路验证，p95帧耗时未测；建议补SQL trace及受控取消测试，不据静态批量机制声称运行性能提升。

## 并发组文件交付的独立验证限制

首页与时间线并发组已有工作区交付，本报告已直接读取真实文件，不因根会话未亲自编辑而当作缺失。真实 updateModule 和 Pager 二次变化均已复核；根会话是否编辑不是代码正确性的证据。Git状态不能证明作者或最终集成归属，存在文件也不等于编译、Room/Compose、WebView/R8、HTTP/SAF或真机验收通过。

已独立读取最新 DTO 版 `app/build/timeline-pager-probe/run-hdee5x33/` 下的 `timeline-tests.log:6`（Pager4项+合并3项通过）、`cache-tests.log:6`（2项策略通过）、`metadata-tests.log:6`（2项Loader通过），并核对前后hash12项内容一致。该版使用真实Pager/领域快照/Loader/Key/Policy，不再替身ReadRecordSession；仅Loader使用最小Book替身。另独立读取删除探针 `app/build/book-deletion-probe/run-zn1ewgff/` 的5项domain+2项repository成功日志及前后8项一致hash，以及真实SQLite SQL探针 `app/build/read-timeline-sql-probe/run-td8qa758/` 的11case成功日志、提取SQL及前后摘要。均不能覆盖Android/Room/完整VM/设备性能，本复核者未重复执行这些探针。根会话另报告本轮重跑首页helper4项+契约10项、搜索6项、发现契约5项、协程3项全部exit0；本复核者未独立读取这些最新运行日志，故单列为转交结果，不升级为独立运行证据。身份探针owner文档已报告4项通过，原始日志未取得，按上文证据级别记录。DAO事务迁移最终文件已独立核对：Repo构造不再注入transaction、删除只委托DAO，Fake `ReadRecordRepositoryTest.kt:559-563` 调用默认算法并明确不保证Room回滚；接续根会话新增完整源码read-record-repository-probe，原RepositoryTest21项全部通过，真实DAO默认删除方法由Fake直接委托；仅AppConst/AppLog为平台桩，Room生成包装/回滚仍未运行。迁移后owner报告 `app/build/timeline-pager-probe/run-4l938sot/` 仍11项通过，本复核者已读其7+2+2日志，明确不包含DAO/Repo。另协程新增5项日志及源码前后hash已独立读取，许可/主动取消缺口已撤销。汇总按14项重新计数为10/4/0/0；旧语法/配置/身份替代链阻断不再列为现状。

根会话补充的工程检查结果（本复核者未重跑）：`node scripts/help-doc-sync.mjs --verify` exit0，20 rules/63 refs；全工作区 `git -c core.whitespace=cr-at-eol diff --check` exit2，仍有17处尾空格（Explore5、Homepage11、Base1），保留接手格式未归一化。不能把局部报告/文件的检查成功表述为全工作区检查通过。

Logistics 基线仍是 complete:false，未重跑。最终仍有Android/Room集成、安全权限组合和真机性能验证缺口，不能将本报告当14项整体验收完成证明。

## 接续根会话执行补充（2026-12-10）

根会话本轮实际复跑时间线11项、删除7项、原SQL 11场景、源身份4项、发现Controller3项，以及搜索18项、许可3项、首页任务链6项和各接线契约。所有命令与路径、失败恢复、替身范围见同目录《审查修复-接续验证记录.md》。此前初审者“未执行”的语句按历史阶段理解，不表述为这些测试目前仍未运行。Standards已撤销规范/Gateway及基类测试设计缺口，但Spec仍为10满足、4部分满足：真实Android安全组合、发现页超时到UI、真机封面性能及真实元数据SQL/网络测量尚缺。两报告不合并，不将局部通过扩写为14项整体验收完成。

## 未完成验证续跑补充：PRF-00325

2026-12-10实际ADB设备列表为空，未运行安装/Gradle/设备验收。新增完整BookRepository+Loader的计数/取消探针发现：批量优先为1次DAO、单行抢先为2次、所有行抢先为50次。当前已将VM批量准备移到Pager发布前的onPrepare，封面搜索保留发布后；准备前后代次校验和失败重试不变。新增2项Pager测试后，时间线探针13项通过（run-ep0z8fi5）；最终真实Pager/Repository/Loader+动态提取VM回调组合6/6通过（book-metadata-repository-kf3dWw），50行发布后消费仅1次DAO。计数来自DAO/网络替身，不是真实SQLite或设备性能。完整命令、红绿灯、Standards与Spec两维审查见《审查修复-元数据发布顺序证据.md》。PRF-00325继续部分满足，真实SQL trace/网络/p95尚未完成。

## SEC-6C847 注入门面与权限组合追加 Spec 复核

真实Rhino组合实测发现原黑名单把宿主cache实例过滤为null，普通共享缓存兼容契约未成立；当前已修正为只允许窄门面实例包装及成员解析的临时类访问，保持五个实现类的直接导入/构造拒绝。加强探针必须捕获SecurityException原因链且拒绝前后底层存储调用数不变，已先红后绿。最终script-cache-isolation-Q3UIRq为4/4场景exit0：COOKIE_READ开启/关闭下364次私有缓存API请求拒绝、普通跨源共享和可信同源头读取保留、伪源与改身份拒绝；另覆盖Web门面注入/直接调用及五类构造失败。身份原4项回归亦exit0。该结果使用当前生产门面/guard源码与真实Rhino，但引擎包装器来自既有模块jar、存储为Map、BookSource仅提取getLoginHeader；不等于Android加密/WebView/R8/原生网络登录验证。SEC-6C847仍部分满足，10满足/4部分满足计数保持。详细红绿灯、日志路径及边界见《审查修复-安全证据.md》末节。

设备条件更新：本轮adb已连接BRQ_AN00，先前设备为空属于历史记录。只读拉取现装debug包并检查33个DEX，缺少缓存门面/新Loader/Pager类；包最后更新2026-12-08 17:30:38，早于本轮修复。当前缺少与工作区修复匹配的设备包，不能用旧安装关闭安全、超时或性能验收；未运行Gradle、打包安装，未改手机数据。精确APK摘要及元数据路径见安全证据末节。
