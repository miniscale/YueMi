# 审查修复 Standards 独立复核

## 2026-12-10 本轮 lint/设备结果补记

本轮本地复核了两个测试类的 `@SuppressLint("RestrictedApi")` 使用范围，以及 `NetworkResponseSection.kt` 中将资源字符串在 Composable 内预取后传给点击闭包的改动；debuglog 目录内 `getString(` 检索为0处，`app/lint-baseline.xml` 无工作区差异。测试 APK 安装成功；一次整组运行出现18/19，随后单独重跑发现页方法为OK (1 test)，再按原顺序整组重跑为OK (19 tests)，证据见[真机验证记录](审查修复-真机验证记录.md)。这说明前次失败具有不稳定性，仍建议关注该测试的顺序/设备状态敏感性。人工 Standards 检查未发现 lint 修复改动本身新增的规范阻断；未据不稳定失败改生产逻辑或扩展现有未提交 Explore 变更。此为人工复核，code-review 与 diagnosing-bugs 技能当前不可用，未声称运行。

## 2026-12-10 真机接续 Standards 复核

本轮未改生产算法；四个runBlocking仪器测试显式Unit以满足JUnit的void契约。Android缓存身份测试按实际NativeBaseSource只读包装语义检查URL/key和同源凭据不变，未取消私有缓存读写删及伪造源的SecurityException原因链断言。测试仍恢复权限/模板，Room用独立内存库，不写用户书籍数据。前一次设备执行实跑19项全部通过，证据为`app/build/device-audit-resume-UZHE1c/instrumentation.log:282`；最新整组执行及独立发现页复现另见本报告开头及[真机验证记录](审查修复-真机验证记录.md)。旧文的“未安装/Android未运行”仅保留其历史时点含义。

补充单测：五个目标类共20项Gradle回归通过（XML均0跳过/0失败/0错误），日志`app/build/audit-resume-unit-pass.log`，exit0。RSS原五项用例完整保留；修正nullable matcher、扩展函数参数、TextUtils平台桩及visibility状态，mock在After恢复。未修改生产Binder。帮助映射自检exit0（20 rules/63 refs），全工作区差异检查仍有历史17处尾空格，未进行无关格式化。

人工复核本轮测试修正未发现新增Standards阻断，原14符合保持。独立Spec仍保留4项部分满足；不能用设备用例数量替代R8、真实超时链和滚动性能验收。code-review及diagnosing-bugs技能调用不可用，不声称运行过技能。


> 复核对象：当前工作区中 `.logistics/runs/20261210-013816-03430a-master/verdict.json` 的 14 个 finding。2026-12-10 二次复核，覆盖 requestToken、移除 ViewModel 字符串缓存、复合游标参数校验及源身份 guard 的新增差异。只评价项目编码规范、架构边界、测试设计与文档同步、注释和维护性，不评价需求满足程度。初审者仅更新本报告、未运行测试；接续根会话追加的专属runner及实际结果另见末节，不编辑生产源码，不运行Gradle、构建、安装或提交。

## 结论与计数

当前静态结论：**符合 14 项、部分符合 0 项、不符合 0 项、未能审查 0 项，共 14 项**。此计数包含末次复读确认的领域 DTO/Gateway、DAO 事务、协程规范、帮助文档与更新日志同步。REL-E93D3追加提取真实基类方法的11项运行态回归后，测试设计缺口已补齐；两个VM另有18项读取行为证据。不把局部桩环境通过扩大为Android界面验收。

“符合”表示已审阅差异没有发现本项明确的 Standards 问题，不表示编译、JUnit、Room、设备或 E2E 已通过。“部分符合”必须有具体规范/测试设计/文档问题，不能仅因没有设备验证而降级。独立初审者当时未运行测试；接续根会话实际重跑与追加探针见末节和《审查修复-接续验证记录.md》。

初版报告表格与汇总数量不一致，本次从以下逐项结果重新计数。撤回“ReadRecordMetadataLoader 内部使用 Book 就是 Entity 泄漏”的错误表述：该类为 data/repository 内部实现，实体使用合理；真正需要约束的是新增跨层公开签名和调用依赖。

## 规范依据

- `CLAUDE.md:100-106`：按环境灵活测试、验证结果须真实、Standards 与 Spec 分开。
- `CLAUDE.md:121`：新增日志采用 `AppTag.<类名>`；`:125-128`：源码解释性注释为简体中文，复杂类与特殊 API 用 KDoc 说明。
- `docs/project-rules/repository-rules.md:31-45`：UI/ViewModel → Gateway → Repository → DAO；Entity 不出 data 层。`:65-66`：多表事务在 DAO 层，不在 Repository 手拼；`:70-74`：按触碰范围迁移存量调用。
- `docs/project-rules/coroutine-rules.md:55-58`：继承 BaseViewModel 的一次性任务使用 execute 链，Compose 非 BaseViewModel 例外；`:64-66`：先注册回调再启动。
- `docs/project-rules/compose/state-events.md:35-36`：流异常转为状态，变更操作捕获异常并提供可见出口。
- `docs/project-rules/testing.md:19`：修改状态机需有对应测试；测试存在、源码正则契约、替身行为测试和真实运行验收需区分。
- `docs/help-doc-sync/map.json:36-38,60-62`：localBook 与 help/book 改动命中帮助同步映射。
- `docs/project-rules/update-log-rules.md:8-9,35`：用户可见变更在同批提交/发布前维护更新日志。

## 逐项结论

### COR-075A4 — 符合（异步组末次修正）

末次修正：`app/src/main/java/io/legado/app/ui/main/homepage/HomepageViewModel.kt:139,151-160` 的任务表及 startLoad 返回值已改为项目 `Coroutine<Unit>`；`executeLazy(context = Dispatchers.Main, block = block)` 注册 onError 后，按包装实例登记及挂接完成清理，最后 start。符合协程规范 §2.1/§2.5，撤回旧快照裸 launch 的不符合意见。显式 Main 保留现有状态操作，块内既有 IO 边界未被移除。

独立只读复核已核对 BaseViewModel.executeLazy 及 Coroutine 的实际签名；cancel/isActive/invokeOnCompletion/start 均为包装类现有 API。取消继续传播，身份匹配完成清理不误删替代任务。新增兜底错误使用 AppTag.HomepageViewModel 消息前缀。

测试与未验证：ModuleLoadGenerationsTest 覆盖代次值；homepage-load-contract.cjs 检查源码接线。它们不能证明宿主真实刷新与旧分页的完整协程时序。未运行测试或设备验证；这一限制与上述源码违规分开。

### COR-E6462 — 符合

末次复读确认 `app/src/main/java/io/legado/app/domain/model/ReadTimelinePager.kt:11-27` 及 `ReadTimelineSession.kt:3-21` 已使用纯 `ReadTimelineRecord` DTO；Repository 在 `ReadRecordRepository.kt:156-171` 负责 Entity→DTO 映射，领域分页 API 不再暴露 data entity。requestToken 仍在错误/finally 路径校验请求身份。旧实体边界意见撤回。

接续根会话亲跑时间线11项通过，目录app/build/timeline-pager-probe/run-udkwh95d/；真实Android/Room集成未运行，不扩大为全量构建通过。

### COR-CDB91 — 符合

末次复读确认领域展示模型已改为纯 `ReadTimelineRecord` DTO；`ReadRecordRepository.kt:398-403` 仅把领域成员 ID 委托给 DAO。`ReadRecordDao.kt:225-279` 的 `@Transaction suspend deleteSessionsAndRebuild` 负责过滤/去重、500 分批重读删除、按库内身份日期重建明细及书籍总计。Repository 已删除 `appDb.withTransaction` 和 transaction 构造注入，事务边界符合 repository-rules §3.4。旧实体边界及 Repository 手拼事务意见撤回。

接续根会话新增read-record-repository-probe，完整编译真实DAO、Repository、5个实体与原RepositoryTest；仅AppConst/AppLog为平台桩，JUnit21项通过。Fake直接委托DAO默认删除算法，证明本次下沉路径能编译并通过精确成员/统计用例；Fake明确不提供真实Room回滚，不能将该结果称为Room事务验证。

### COR-D5B12 — 符合

证据：`app/src/main/java/io/legado/app/data/repository/ReadRecordRepository.kt:148-149` 用 Flow 暴露会话变化符合数据层方向。末次复读 `app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordViewModel.kt:218-235` 已新增监听异常边界：取消重抛，其他异常记录对象并写 sessionChangesError；`:247-251` 由用户重试重订阅，`:284-286` 将监听错误纳入 UI 错误状态。旧的“新增 collect 无异常收口”意见撤回。VM 的字符串 chapterTitleCache/coverPathCache 已移除，不再报告旧的双缓存问题。

风险与未验证：分页器有失效后拒绝旧页的行为测试；真实 Room 失效到 VM 重载、监听失败后恢复的集成断言未运行。新增错误边界只做静态复核，不声称已通过运行验证；这一限制不作不符合依据。

### COR-C830A — 符合

证据：`app/src/main/java/io/legado/app/data/dao/ReadRecordDao.kt:170-187` 的排序、查询条件与中文 KDoc 同步修改；`app/src/main/java/io/legado/app/data/repository/ReadRecordRepository.kt:155-165` 已 `require((beforeTimestamp == null) == (beforeId == null))`，明确拒绝不完整游标。原报告“时间/id 可无校验地分离使用”的意见撤回。领域 ReadTimelineCursor 同时携带两字段。

风险与未验证：Fake DAO 与生产 SQL 需防止共同实现同一错误；现有分页器测试检查参数，不替代实际 SQL。同时间戳及日期筛选已由根会话亲跑原DAO SQL的SQLite探针11场景通过；真实Room仍未运行。没有仅因这些未运行就判不符合。

### SEC-6C847 — 符合

证据：`app/src/main/java/io/legado/app/help/ScriptCachePolicy.kt:3-22` 集中私有键策略；ScriptCacheManager/SourceWebCacheManager 统一检查入口并用中文说明固定身份。`app/src/main/assets/web/help/md/jsHelp.md:688` 已增加私有键拒绝与 SecurityException，旧“完全未同步 cache 帮助”的意见撤回。

新 guard 已纳入 Standards：`modules/rhino/src/main/java/com/script/rhino/ScriptSourceAccess.kt:7-34,37-73` 以模块自身接口承载宿主身份与弱引用注册表，没有让 rhino 模块 import app 实现；中文注释解释不使用 equals/hashCode 及不提供完整沙箱的约束。`modules/rhino/src/main/java/com/script/ScriptBindings.kt` 在宿主 source 绑定时接入；BaseSource 的存储入口经 storageKey。此处仅评价职责集中、依赖方向和注释，不作安全绕过是否全部封闭的 Spec 结论。

根会话已亲跑source-identity-probe的4项真实Rhino/身份guard局部测试和存储契约。R8、WebView、真实Android凭据/同源原生登录及备份路径未实测；更新日志已同步，旧文档缺失意见撤回。

### SEC-C26A2 — 符合

证据：BookFileTarget 的校验/目标解析职责集中；`app/src/main/java/io/legado/app/model/localBook/BookFileTarget.kt:5-22` 用中文 KDoc 说明原始名称、不改写、异常和 SAF 边界。BookFileTargetTest 对非法名称、外部文件不变及合法覆盖做结果断言，测试设计适合该组件。

帮助内容与映射已对齐：`app/src/main/assets/web/help/md/网络请求机制.md:31-33` 新增 Web 传书文件名章节，说明拒绝的名称、手机目录与 SAF 边界；末次复读 `docs/help-doc-sync/map.json:36-37` 确认 localBook/** 目标已加入网络请求机制.md，与实际修改的上传行为文档一致。撤回原帮助内容缺失及机械映射不匹配两项意见。

风险与未验证：HTTP/网页/App 三层验证、SAF Provider 与运行时路径竞争未验证；根会话本轮已亲跑help-doc-sync --verify，20 rules/63 refs有效；未执行提交门禁，映射自检不等于提交成功。未运行 E2E 不是本项代码不符合的依据；e2e-testing-rules §4 允许显式声明环境降级。

### REL-D417D — 符合

证据：Coroutine 用 TimedResult 区分合法 null，自身超时与父取消的意图有中文注释；CoroutineTest 覆盖自身超时、父超时取消与 nullable success，ExploreShowTerminalTest 覆盖控制器恢复状态。`app/src/main/java/io/legado/app/ui/book/explore/ExploreShowViewModel.kt` 的两处新增 AppLog 已使用 `AppTag.ExploreShowViewModel` 常量前缀；AppLog 没有独立 tag 参数，旧日志命名意见撤回。通用超时契约已同步至 `docs/project-rules/coroutine-rules.md:53`：自身超时进入 TimeoutException/onError，父取消保持取消语义，合法 null 仍为成功。

旧规范文档缺失意见撤回；新增日志已修复，不要求重写全部旧日志。

最新根会话亲跑 coroutine-permit-probe，3项通过，覆盖自身超时、父主动取消和等待许可时取消；此前 CoroutineTest 的5项日志已由 Spec 复核者读取。许可缺口撤回，真实 VM 超时到 UI 链路仍未验证。

### REL-E93D3 — 符合

证据：读取使用 executeLazy，先注册成功/错误回调再 start，符合协程时序约定；基类统一错误与重试、视图销毁时取消搜索并失效回调。`app/src/main/java/io/legado/app/ui/source/BaseContentSearchDialog.kt:980` 新日志已加 `AppTag.BaseContentSearchDialog` 常量前缀，旧缺标签意见撤回。当前 label 文案已使用合法的 `System.lineSeparator()` 拼接，不继续引用旧快照的语法阻断意见。

最新根会话亲跑 content-search-read-probe，18项通过：真实 BaseViewModel、两个搜索 VM 和 Coroutine 配合平台/DAO桩，覆盖错误原对象、空集、非空、重试及两种父取消。故撤回“只有源码契约、没有读取行为测试”的旧表述。根会话另新增并亲跑content-search-state-probe，11/11通过：逐次从生产源码提取11个方法、15个字段及SourceFieldItem，覆盖旧读取成功/失败、旧查询晚到、销毁/重建、源重新加载及点击重试。原状态机测试设计缺口撤回。平台视图和lifecycleOwner仍为替身，不覆盖Android事件分发、TextWatcher/防抖或绘制。

本轮根会话已亲跑6项契约、18项VM读取、11项基类状态方法；完整Android Dialog编译/视图生命周期集成仍未运行。新探针仅用本地缓存依赖，没有新增工程依赖。

### MNT-C9A87 — 符合

末次复读确认 `BookDeletionGateway.delete(bookUrl: String)` 与 `DeleteBookUseCase.execute(bookUrl: String)` 已不暴露 Book Entity；BookDeletionRepository 仅在 data 层把 URL 适配为 DAO 所需实体。删除时先清当前阅读会话再删除记录的顺序保持，符合领域边界目标。关于同步删除是否必须 suspend 的旧意见撤回：repository-rules §3.2 只规定一次性查询用 suspend/Flow，并未强制不挂起且调用方已在工作线程执行的删除命令改成 suspend。

测试与未验证：根会话亲跑DeleteBookUseCase及BookDeletionRepository相关7项通过，验证调用顺序与失败传播。help/book 文档指针与 updateLog 已由协调会话同步；真实阅读中删除/换源未运行。

### MNT-F2D5D — 符合

证据：BaseRssArticlesAdapter.kt 中的 RssArticleBinder 抽取 payload、标题/日期、图片加载与显隐公共流程，1/2/4 具体适配器仍持有自己的 ViewBinding 与占位资源。依赖范围与重构目标一致，中文注释解释局部更新不重新请求图片的原因。

风险与未验证：RssArticleBinderTest 对 payload、空图片、失败/成功和占位资源有行为断言；未执行。真实 RecyclerView 复用及点击与样式切换未实测。没有发现需要因本次重构打回的明确 Standards 问题。

### MNT-A6C1F — 符合

证据：Request.kt 删除 SDK<23 条件与仅其调用的私有 toSetting，原有效路由仅提升一层，公开 TYPE_REQUEST_SETTING/Activity 协议保留。没有引入新兼容依赖或新增抑制。

风险与未验证：RequestRoutingContractTest 仅验证公开常量值和私有方法移除，没有实际路由/回调覆盖；本轮未运行，API 28 与较新系统未实测。这是窄清理的验证边界，不据此判源码不符合。

### PRF-6E048 — 符合

证据：HtmlCoverCache 是独立的窄职责组件，预算、代次、计量及压力裁剪均有中文原因注释和独立断言。末次复读确认 `app/src/main/java/io/legado/app/help/glide/HtmlCoverRenderer.kt:48-52` 的适用条件 KDoc 已归位到 isApplicable；`:95-102` 的渲染 KDoc 已归位到 render；`:84-86` 为 trimMemory 添加了独立的内存压力及不主动回收界面位图说明。旧的两处 KDoc 错位意见撤回。

风险与未验证：根会话已亲跑HtmlCoverCacheTest与BookFileTargetTest，合计9项JUnit通过；历史证据中曾记录 Gradle 在 KSP 阶段失败，该记录不是本次复测结果。没有真机字节、GC、帧率、命中率实测，不声称性能收益已验收；未运行性能测量不作代码不符合依据。

### PRF-00325 — 符合

证据与纠正：`app/src/main/java/io/legado/app/data/repository/ReadRecordMetadataLoader.kt` 是 internal class，构造回调和内部 maps 使用 Book 都在 data 内部，**不构成 Entity 泄漏**。`app/src/main/java/io/legado/app/data/repository/BookRepository.kt:29-34` 新公开 prepare/invalidate API 接收 ReadRecordBookKey、返回 Unit，也没有向外返回 Book。

末次复读：`app/src/main/java/io/legado/app/domain/gateway/ReadRecordMetadataGateway.kt:6-17` 定义纯领域Key/字符串边界；VM `ReadRecordViewModel.kt:115` 的字段类型已改为该接口，BookRepository 实现该接口并构造注入BookDao。新增访问缺少Gateway的旧意见撤回。内部Loader继续使用Book属于data内部实现，不需要额外DTO。

风险与未验证：VM仍在组装处构造默认Repository，未推广全模块DI；接口依赖已收敛。ReadRecordMetadataLoaderTest的50键批量、四路限制、同键复用、空结果缓存及失效断言，本轮根会话亲跑2项通过；其替身回调计数不等于真实SQL追踪。VM 已移除重复字符串缓存，旧缓存双真源意见撤回。

## 跨项仍须处理的问题

1. **领域边界已收敛**：时间线使用ReadTimelineRecord DTO，删除Gateway/UseCase使用bookUrl；旧Entity泄漏意见撤回。data内部实体使用合理。
2. **事务和元数据边界已整改**：精确删除事务在ReadRecordDao.deleteSessionsAndRebuild；元数据新增API经ReadRecordMetadataGateway。旧意见撤回，存量其他路径不作全库迁移。
3. **异步约定**：首页 BaseViewModel 的 startLoad 已改项目 executeLazy，旧裸 launch 意见撤回。时间线新失效 Flow 已增加异常收口与用户重试重订阅，旧意见撤回。本报告没有修改这些源码文件。
4. **新增日志**：Explore 两处、内容查询一处新日志标签均已补齐，旧意见撤回。HtmlCoverRenderer 两段错位 KDoc 已归位并复读确认，旧意见撤回。不追改所有历史日志。
5. **文档收尾已核对**：上传帮助与映射、readMenuHelp的删除说明、cache帮助均已同步；updateLog.md:29-33已聚合首页、时间线、错误提示、安全及封面行为。help-doc-sync --verify本轮亲跑exit0（20 rules/63 refs），它仅验证映射引用有效，不是全部帮助内容语义验收。
6. **测试证据范围**：源码正则检查不能替代状态机行为；手写 Fake DAO 不能独立证明真实 SQL/事务。没有运行测试不等于测试失败，没有设备不等于代码不符合。

## 异步组末次复核补充

本段及上述三项更新由异步实现者据当前源码与独立只读 `spec-final` 复核补入，其他组结论不改。实现者已实跑：首页接线契约10项、ModuleLoadGenerations真实helper JUnit4项、搜索契约6项、Explore契约5项/真实Controller局部探针3项、真实Coroutine源码测试3项，均通过。契约测试仅为源码接线，局部桩探针不等于完整Android/Room/VM集成。初审复核者未执行测试的历史声明仍保留；执行记录详见 `docs/archive/审查修复-异步可靠性证据.md`。

## 耦合度

已检查 VM、domain 模型/分页器/删除用例、Repository/DAO、cache 门面与 rhino guard、RSS binder 的依赖。当前新增时间线和删除领域边界已不再依赖data.entities；BookDeletionRepository/ReadRecordMetadataLoader 位于 data 层，使用实体不是跨层。元数据字段已依赖ReadRecordMetadataGateway，默认组装仍构造BookRepository。新 ScriptSourceIdentity 位于 rhino 模块本身，app 实现该接口，不因涉及宿主源就认定模块反向依赖；未在这批 guard 中看到 rhino import app 实现。

删除副作用已从 Entity 移向 UseCase，RSS 三样式绑定已集中到 binder，缓存策略与批量元数据协调各有单一实现，均降低了局部变更联动成本；应保留这些改进，再修具体边界，而不是否定整项重构。

## 复核证据边界与并发差异

独立初审阶段只使用只读文件检查、搜索、git diff/status，仅写本报告，未执行测试。接续根会话的追加runner、真实执行结果和前后摘要另外明确记录；未运行Gradle、打包、安装或提交。两阶段执行者和证据级别不混同。

功能审阅使用 `git diff --ignore-space-at-eol`，并单独读取未跟踪新文件。CRLF、旧尾空白及并行修改不作为本次新增代码缺陷；先前 `git -c core.whitespace=cr-at-eol diff --check` 返回 2，有部分差异行仍含尾空白，但未证实全部属于本批功能新增，故不作为 14 项不符合依据。

并行编辑器格式化、只读日志预览、beautify 资产及 settings.gradle 的镜像/插件版本改动不归入这 14 项修复。工作区可并发变化，本报告行号对应本次读取快照；若源码所有者继续修正，以新的复核差异更新结论，不把旧结论当作新代码事实。

## 接续整合说明（2026-12-10）

以上初审中的“本报告未执行测试”属于独立复核者当时的记录。接续根会话已直接复读Gateway、VM、DAO及协程规范，并亲跑非Gradle探针；本轮结果另见本目录《审查修复-接续验证记录.md》。这次仅更新审查文档，未修改生产源码；未加载不可用的code-review技能，按Standards/Spec两维分别人工复核。当前逐项计数14符合、0部分符合，与汇总一致。新增两个专属非Gradle runner，未改生产算法。

## PRF-00325发布顺序追加Standards复核

本轮把批量Gateway准备放到新增Pager.onPrepare（默认空回调），封面网络继续onPage后置；DTO边界、Repository的IO调度、取消传播、requestToken及代次保护保留。新增2项Pager回归先因缺API编译失败再通过，原仓库5项及真实Pager/Repository+提取VM准备回调组合共6项通过。新增probe只用缓存依赖，中文原因注释，无全文件格式化。未发现新增规范阻断，14/0计数不变；完整Android VM未编译、设备为空均显式列出，不据局部桩通过声称整体验收。此维度与Spec余留性能测量缺口分别记录，详见《审查修复-元数据发布顺序证据.md》。

## REL-D417D追加Standards复核

explore-timeout-chain-probe新增4项局部组合测试已实际exit0，生产初始化/重试方法按当前源码提取，真实Coroutine/Controller参与编译。依赖均为缓存既有库，无生产修改；虚拟时间和LiveData/读取/Compose替身限制显式列出，未声称真实Android通过。保留异常原对象/取消/代次与显式重试断言，未见新增规范阻断。计数14符合保持，Spec残余门禁独立记录。

## SEC-6C847 注入门面追加 Standards 复核

2026-12-10真实Rhino组合复现注入cache为null，根因是实例包装也应用了类黑名单。当前只给两个窄门面实例和其成员解析期间的既有hostObjectClassAccess开放例外，原始缓存类和脚本直接构造仍禁止；模块只引用类名字符串，无反向app依赖。原因注释为中文，未增加依赖，更新日志同步普通缓存兼容语义。先将探针收紧为SecurityException cause链并获得红灯，再修复并通过4/4组合场景和4项身份回归；新增构造拒绝与Web门面注入断言，避免以任意TypeError假充策略拒绝。人工复核未发现本轮新增Standards阻断，维持14符合；code-review/diagnosing-bugs技能均调用失败，不冒称已执行技能审查。精确命令、日志和替身边界见《审查修复-安全证据.md》末节。本轮已只读发现连接设备，但现装debug包缺少新增门面/Loader/Pager，不能承担当前代码验收；旧设备为空记录保留其历史时点，不再作为当前阻塞原因。
