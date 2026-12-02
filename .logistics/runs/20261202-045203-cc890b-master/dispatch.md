# 项目后勤派发 · /logi

你收到的是 DSH 命令注入的**全项目审查**任务，不是普通聊天，也不是 diff 审查。**你是这次项目审查的主编**：机器只负责范围、模块划分、收集和 contract 校验；派发、证据核对、合并、定级、取舍和最终成文都由你完成。

## 任务

审查 **整个项目**，不是工作区改动，也不是最近一次提交。全项目被切成 12 个审查单元；每位专家都必须覆盖全部单元。

- 运行目录：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master`
- 工作区：`C:/Legado_Max`
- Git：分支 `main`，HEAD `38d4d9bfc`，来源 project
- 最近提交：refactor(bookmark): 重构书签折叠逻辑与搜索高亮
- 范围：全项目 1977 个文件 / 12 个审查单元 / 390355 行
- 语言：Kotlin 1730 · Java 104 · TypeScript 38 · JavaScript 28 · Vue 23
- 测试命令（2 个模块）：
  - `gradle test`（gradle）
  - `./gradlew test`（gradle）

审查单元（12）：

- `u01` 其他模块（app）：240 个文件 / 62784 行；核心必读：`app/build.gradle`、`app/src/androidTest/java/io/legado/app/api/controller/ReplaceRuleControllerTest.kt`、`app/src/androidTest/java/io/legado/app/api/ReaderProviderRoutingTest.kt`、`app/src/main/java/io/legado/app/api/controller/BackupController.kt`、`app/src/main/java/io/legado/app/api/controller/BookController.kt`、`app/src/main/java/io/legado/app/api/controller/BookSourceController.kt`、`app/src/main/java/io/legado/app/api/controller/ParagraphReviewController.kt`、`app/src/main/java/io/legado/app/api/controller/ReplaceRuleController.kt`、`app/src/main/java/io/legado/app/api/controller/ReviewCardSettingsController.kt`、`app/src/main/java/io/legado/app/api/controller/RssSourceController.kt`、`app/src/main/java/io/legado/app/api/ReaderProvider.kt`、`app/src/main/java/io/legado/app/api/ReturnData.kt`
- `u02` 其他模块（app） 2：240 个文件 / 47249 行；核心必读：`app/src/main/java/io/legado/app/ui/source/BaseContentSearchDialog.kt`、`app/src/main/java/io/legado/app/ui/widget/image/PhotoView.kt`、`app/src/main/java/io/legado/app/ui/rss/read/ReadRssActivity.kt`、`app/src/main/java/io/legado/app/ui/upload/DirectLinkUploadScreen.kt`、`app/src/main/java/io/legado/app/ui/video/VideoPlayerActivity.kt`、`app/src/main/java/io/legado/app/ui/widget/recycler/DragSelectTouchHelper.kt`、`app/src/main/java/io/legado/app/ui/urlRecord/UrlRecordScreen.kt`、`app/src/main/java/io/legado/app/ui/widget/dialog/BottomWebViewDialog.kt`、`app/src/main/java/io/legado/app/ui/rss/source/edit/RssSourceEditActivity.kt`、`app/src/main/java/io/legado/app/utils/ACache.kt`、`app/src/main/java/io/legado/app/ui/video/player/VideoPlayer.kt`、`app/src/main/java/io/legado/app/ui/widget/dialog/TextDialog.kt`
- `u03` 其他模块（app） 3：240 个文件 / 27654 行；核心必读：`app/src/test/java/io/legado/app/api/controller/ParagraphReviewControllerTest.kt`、`app/src/test/java/io/legado/app/api/controller/ReviewCardSettingsControllerTest.kt`、`app/src/test/java/io/legado/app/lib/permission/RequestCleanupTest.kt`、`app/src/test/java/io/legado/app/model/login/LoginUiV2Test.kt`、`app/src/test/java/io/legado/app/service/AudioPlayPauseRegressionTest.kt`、`app/src/test/java/io/legado/app/service/AutoTaskBatchPolicyTest.kt`、`app/src/test/java/io/legado/app/service/AutoTaskBatchRunnerTest.kt`、`app/src/test/java/io/legado/app/service/AutoTaskBatchTraceTest.kt`、`app/src/test/java/io/legado/app/service/AutoTaskContinuationPolicyTest.kt`、`app/src/test/java/io/legado/app/service/AutoTaskReceiverDeadlineTest.kt`、`app/src/test/java/io/legado/app/service/DownloadPollingPolicyTest.kt`、`app/src/test/java/io/legado/app/service/DownloadProgressTest.kt`
- `u04` 其他模块（app） 4：240 个文件 / 42440 行；核心必读：`app/src/main/java/io/legado/app/data/entities/Server.kt`、`app/src/main/java/io/legado/app/help/crypto/AsymmetricCrypto.kt`、`app/src/main/java/io/legado/app/help/crypto/Sign.kt`、`app/src/main/java/io/legado/app/help/crypto/SymmetricCryptoAndroid.kt`、`app/src/main/java/io/legado/app/help/http/api/CookieManagerInterface.kt`、`app/src/main/java/io/legado/app/help/storage/Restore.kt`、`app/src/main/java/io/legado/app/help/config/AppConfig.kt`、`app/src/main/java/io/legado/app/help/storage/Backup.kt`、`app/src/main/java/io/legado/app/help/JsExtensions.kt`、`app/src/main/java/io/legado/app/help/http/ObsoleteUrlFactory.kt`、`app/src/main/java/io/legado/app/help/config/ApplicationThemeManager.kt`、`app/src/main/java/io/legado/app/help/config/ReadBookConfig.kt`
- `u05` 其他模块（.androidpe、.claude、(root) 等） 2：176 个文件 / 22417 行；核心必读：`.claude/settings.json`、`.claude/settings.local.json`、`.github/ISSUE_TEMPLATE/config.yml`、`build.gradle`、`modules/web/index.html`、`modules/web/package.json`、`modules/web/src/api/api.ts`、`modules/web/src/api/auth.ts`、`modules/web/src/api/axios.ts`、`modules/web/src/api/index.ts`、`modules/web/src/App.vue`、`modules/web/src/main.ts`
- `u06` modules（小模块合集 121 文件）：121 个文件 / 23229 行；核心必读：`modules/book/build.gradle`、`modules/rhino/build.gradle`、`modules/book/src/main/java/me/ag2s/epublib/domain/Relator.java`、`modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XMLObjectImpl.java`、`modules/book/src/main/java/me/ag2s/epublib/util/IOUtil.java`、`modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XmlNode.java`、`modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XMLList.java`、`modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XML.java`、`modules/book/src/main/java/me/ag2s/epublib/util/commons/io/XmlStreamReader.java`、`modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XMLLibImpl.java`、`modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XmlProcessor.java`、`modules/book/src/main/java/me/ag2s/epublib/epub/PackageDocumentReader.java`
- `u07` app (4/15)：120 个文件 / 18377 行；核心必读：`app/src/main/java/io/legado/app/lib/permission/OnErrorCallback.kt`、`app/src/main/java/io/legado/app/lib/permission/OnPermissionsDeniedCallback.kt`、`app/src/main/java/io/legado/app/lib/permission/OnPermissionsGrantedCallback.kt`、`app/src/main/java/io/legado/app/lib/permission/OnPermissionsResultCallback.kt`、`app/src/main/java/io/legado/app/lib/permission/OnRequestPermissionsResultCallback.kt`、`app/src/main/java/io/legado/app/lib/permission/PermissionActivity.kt`、`app/src/main/java/io/legado/app/lib/permission/Permissions.kt`、`app/src/main/java/io/legado/app/lib/permission/PermissionsCompat.kt`、`app/src/main/java/io/legado/app/lib/permission/Request.kt`、`app/src/main/java/io/legado/app/lib/permission/RequestManager.kt`、`app/src/main/java/io/legado/app/lib/permission/RequestPlugins.kt`、`app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt`
- `u08` app (5/15)：120 个文件 / 28887 行；核心必读：`app/src/main/java/io/legado/app/model/login/BaseSourceLoginV2.kt`、`app/src/main/java/io/legado/app/model/login/LoginUiV2.kt`、`app/src/main/java/io/legado/app/service/AudioPlayService.kt`、`app/src/main/java/io/legado/app/service/AutoTaskBatchPolicy.kt`、`app/src/main/java/io/legado/app/service/AutoTaskBatchRunner.kt`、`app/src/main/java/io/legado/app/service/AutoTaskBatchTrace.kt`、`app/src/main/java/io/legado/app/service/AutoTaskContinuationPolicy.kt`、`app/src/main/java/io/legado/app/service/AutoTaskContinuationStore.kt`、`app/src/main/java/io/legado/app/service/AutoTaskDiagnosticJournal.kt`、`app/src/main/java/io/legado/app/service/AutoTaskDiagnostics.kt`、`app/src/main/java/io/legado/app/service/AutoTaskExecutionGuard.kt`、`app/src/main/java/io/legado/app/service/AutoTaskProcessDiagnostics.kt`
- `u09` app (6/15)：120 个文件 / 25381 行；核心必读：`app/src/main/java/io/legado/app/service/TTSReadAloudService.kt`、`app/src/main/java/io/legado/app/service/VideoPlayService.kt`、`app/src/main/java/io/legado/app/service/WebService.kt`、`app/src/main/java/io/legado/app/service/WebTileService.kt`、`app/src/main/java/io/legado/app/ui/blockrule/BlockRuleConfigDialog.kt`、`app/src/main/java/io/legado/app/ui/book/info/BookInfoActivity.kt`、`app/src/main/java/io/legado/app/ui/book/info/BookInfoViewModel.kt`、`app/src/main/java/io/legado/app/ui/book/cache/CacheActivity.kt`、`app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowItems.kt`、`app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowController.kt`、`app/src/main/java/io/legado/app/ui/book/changesource/ChangeBookSourceViewModel.kt`、`app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowListContent.kt`
- `u10` app (7/15)：120 个文件 / 28699 行；核心必读：`app/src/main/java/io/legado/app/ui/book/read/page/api/DataSource.kt`、`app/src/main/java/io/legado/app/ui/book/read/page/api/PageFactory.kt`、`app/src/main/java/io/legado/app/ui/book/read/page/provider/TextChapterLayout.kt`、`app/src/main/java/io/legado/app/ui/book/read/config/highlight/HighlightRuleEditDialog.kt`、`app/src/main/java/io/legado/app/ui/book/read/page/entities/TextLine.kt`、`app/src/main/java/io/legado/app/ui/book/read/page/ContentTextView.kt`、`app/src/main/java/io/legado/app/ui/book/manga/ReadMangaActivity.kt`、`app/src/main/java/io/legado/app/ui/book/read/page/ReadView.kt`、`app/src/main/java/io/legado/app/ui/book/read/config/highlight/HighlightRuleConfigDialog.kt`、`app/src/main/java/io/legado/app/ui/book/read/page/delegate/SimulationPageDelegate.kt`、`app/src/main/java/io/legado/app/ui/book/read/config/ReadAloudActivity.kt`、`app/src/main/java/io/legado/app/ui/book/read/page/provider/ChapterProvider.kt`
- `u11` app (8/15)：120 个文件 / 37093 行；核心必读：`app/src/main/java/io/legado/app/ui/book/read/ReadBookActivity.kt`、`app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordScreen.kt`、`app/src/main/java/io/legado/app/ui/book/source/check/CheckSourceScreen.kt`、`app/src/main/java/io/legado/app/ui/book/source/edit/BookSourceEditActivity.kt`、`app/src/main/java/io/legado/app/ui/book/read/ShareNoteImageRenderer.kt`、`app/src/main/java/io/legado/app/ui/code/CodeEditActivity.kt`、`app/src/main/java/io/legado/app/ui/book/storage/CacheManageViewModel.kt`、`app/src/main/java/io/legado/app/ui/book/search/SearchActivity.kt`、`app/src/main/java/io/legado/app/ui/book/source/manage/BookSourceActivity.kt`、`app/src/main/java/io/legado/app/ui/book/read/ShareNotePreviewOverlay.kt`、`app/src/main/java/io/legado/app/ui/book/read/ReadMenu.kt`、`app/src/main/java/io/legado/app/ui/book/read/ReadBookViewModel.kt`
- `u12` app (9/15)：120 个文件 / 26145 行；核心必读：`app/src/main/java/io/legado/app/ui/debuglog/components/FlowLogDetailDialog.kt`、`app/src/main/java/io/legado/app/ui/debuglog/components/EntityDisplay.kt`、`app/src/main/java/io/legado/app/ui/debug/RegexTestScreen.kt`、`app/src/main/java/io/legado/app/ui/config/covergallery/CoverGalleryScreen.kt`、`app/src/main/java/io/legado/app/ui/debug/HttpDebugScreen.kt`、`app/src/main/java/io/legado/app/ui/debuglog/viewmodel/DebugLogViewModel.kt`、`app/src/main/java/io/legado/app/ui/debuglog/DebugLogScreen.kt`、`app/src/main/java/io/legado/app/ui/debug/PingTestScreen.kt`、`app/src/main/java/io/legado/app/ui/debug/CurlTestScreen.kt`、`app/src/main/java/io/legado/app/ui/debuglog/components/RssExecutionStatus.kt`、`app/src/main/java/io/legado/app/ui/config/theme/legacy/ThemeConfigFragment.kt`、`app/src/main/java/io/legado/app/ui/debuglog/components/DebugLogDetailDialog.kt`

## 模型路由（可选）

没有配置 per-expert 模型；全部使用父会话当前模型。

## 专家清单

1. **正确性（correctness）** — `code-reviewer`，skill `logi-correctness`
2. **安全（security）** — `security-auditor`，skill `logi-security`
3. **健壮性（reliability）** — `reliability-engineer`，skill `logi-reliability`
4. **可维护性（maintainability）** — `maintainability-engineer`，skill `logi-maintainability`
5. **性能（perf）** — `performance-analyst`，skill `logi-perf`

## 审查单元

- `u01` 其他模块（app）：240 个文件 / 62784 行
- `u02` 其他模块（app） 2：240 个文件 / 47249 行
- `u03` 其他模块（app） 3：240 个文件 / 27654 行
- `u04` 其他模块（app） 4：240 个文件 / 42440 行
- `u05` 其他模块（.androidpe、.claude、(root) 等） 2：176 个文件 / 22417 行
- `u06` modules（小模块合集 121 文件）：121 个文件 / 23229 行
- `u07` app (4/15)：120 个文件 / 18377 行
- `u08` app (5/15)：120 个文件 / 28887 行
- `u09` app (6/15)：120 个文件 / 25381 行
- `u10` app (7/15)：120 个文件 / 28699 行
- `u11` app (8/15)：120 个文件 / 37093 行
- `u12` app (9/15)：120 个文件 / 26145 行

## 进度与取消

进度文件：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/progress.json`。每波派发、每个专家完成、阶段切换时运行：

```bash
"node" "C:/Users/minis/.dsh/profiles/desktop/node_modules/dsh-logistics/lib/cli/progress.mjs" --run "C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master" --event status
```

- 第 1 波（最多 4 位）发出后：运行 `--event wave.dispatched --experts <逗号分隔的专家>`。
- 每个 subagent 启动后：运行 `--event expert.started --expert <key> --child <subagent id>`；把 child id 记下来。
- 每个 subagent 完成后：运行 `--event expert.finished --expert <key> --findings <n>`。
- 进入 collect / bundle / verdict 前：运行 `--event phase --phase collect|bundle|verdict`。
- 每波结束、派发下一波前：运行 `--event check-cancel`。输出 `cancel=yes` 时立即停止：运行 `--event run.cancelled`，不要继续派发、collect、bundle 或 verdict，也不要发布 latest。
- 每波结束给用户发一句进度（专家完成数、当前 findings、阶段、预计剩余），不要粘贴报告。
- 用户可能在你运行中执行 `/logi-cancel`；它不是立即杀死所有 child，而是写入取消请求。你必须在下一次派发前检查。

## 执行步骤

1. 先读 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/scope.json`，确认 `mode: "project"`、`project.units` 和专家列表。不要改成只审查最近提交。
2. 对每位专家，调用 `subagent` 一次，prompt **逐字使用**下面的代码块；description 用 `logi-<expert>`。每条 assistant 消息最多同时发 4 个 subagent；如果选了 5 位专家，先发 4 位，收到完成通知后再发第 5 位。发出后结束本轮回复，不要编造结果。
3. 子代理必须逐个单元检查，并在 `handoff.units` 中给每个单元标记 `reviewed` / `sampled` / `skipped`。没有覆盖全部单元的 handoff 会被 collect 判为无效；不要用“文件太多”当理由静默漏掉单元。
4. 所有专家完成后，先运行 collect 查看库存；缺失/无效/partial 的专家用同一 prompt 重试一次。仍失败就写失败 handoff：
   `{"schemaVersion":2,"expert":"<expert>","status":"failed","summary":"未能完成分析","findings":[],"sections":{},"units":{},"error":"..."}`
   然后运行 bundle，读 `packet.md` 和原始 handoff。
5. 作为主编做裁决：逐条核对证据，合并跨专家重复项，同一根因保留证据最强的一条，其余写 `dropped`；critical/high 必须有可复现证据。
6. 写 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/verdict.json` 和 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/report.md`。**report.md 是本次任务的核心交付物**，verdict.json 只是机器判决，不能替代报告。报告必须包含：
   - 一句话结论 + 全项目范围（文件数、单元数、行数、Git HEAD）；
   - **单元 × 专家覆盖矩阵**：每个单元每个专家是 reviewed / sampled / skipped / missing；
   - 发现清单按严重度排序（critical → high → medium → low），**不要按单元/模块分节**；每条固定为 [severity] [uXX] [direct|plan] ID — 简述，下一行详细问题：原标题，再下一行 位置：file:line · 证据：...，再下一行 影响：... · 修复：...；每条都要带所属单元；
   - **专家报告索引**：每位专家的 `handoff/<expert>/<expert>.md` 路径 + 一句话结论；
   - **可直接修 / 需方案清单**：分别用 `## 可直接修` 和 `## 需方案` 章节列出 ID + 一句话，ID 必须与 verdict 一致；
   - **测试证据**：逐条列出 scope.testCommands 的 command + passed/failed/not-run + 原因，不能只写“测试通过”；
   - 跨单元的系统性问题（例如同类鉴权缺口、同类 SQL 注入、同类错误吞噬）；
   - 修复顺序（先 critical/high、同文件合并、根因优先）；
   - 覆盖缺口与未验证项，不能把 sampled/skipped 写成“全量已读”。
7. 运行 verdict 校验；contract 通过不等于质量通过。默认五位专家完整覆盖、所有单元都不是 skipped、且 report.md + 每位专家报告都通过 contract 时，verdict.mjs 会自动发布 latest；不要手动复制。
8. 中文回复：一句话结论、覆盖情况（单元/专家）、最多 3 个重点发现（ID + file:line）、失败/缺失项、报告路径、关系图路径（`graph.html`，可用浏览器打开）；不要粘贴整份报告。最后必须单独问用户：**需要我帮你开始直接修复吗？还是你拿上报告去新开一个会话施行修复？**

## 子代理 prompts（逐字使用）

### correctness

````text
你是 DSH Logistics 的 正确性 专家（code-reviewer），只负责 correctness 这一项。

## 范围
- 工作区：`C:/Legado_Max`
- 运行目录：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master`
- 先读 scope.json：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/scope.json`
- handoff 输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/correctness/correctness.json`
- 专家报告输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/correctness/correctness.md`
- 本次审查**整个项目**，不是 diff，也不是最近一次提交：1977 个文件 / 12 个审查单元 / 390355 行。
- 先读 scope.json 的 `project.units`：每个单元都有 id、label、files、stats；必须逐单元检查，不能只挑几处。
- 单元文件很多时，用 `rg` 做跨文件模式扫描，再读关键文件；在 handoff.units 里写明每个单元的状态（reviewed/sampled/skipped）、实际读过的文件数和理由。
- 每个单元必须实际读过至少 30 个文件（不足则全读），并在 `units[].files` 列出路径；`units[].core` 里的核心文件必须全部出现在该列表中。
- 审查单元：`u01` 其他模块（app）；`u02` 其他模块（app） 2；`u03` 其他模块（app） 3；`u04` 其他模块（app） 4；`u05` 其他模块（.androidpe、.claude、(root) 等） 2；`u06` modules（小模块合集 121 文件）；`u07` app (4/15)；`u08` app (5/15)；`u09` app (6/15)；`u10` app (7/15)；`u11` app (8/15)；`u12` app (9/15)。
- 不允许漏掉任何单元或核心文件；漏掉会被机器判为无效 handoff。
- 测试命令（2 个模块）：
  - `gradle test`（gradle）
  - `./gradlew test`（gradle）

## 必读 skill
调用 `skill` 读取 `logi-correctness`，严格按其中的章节和证据标准执行。
不要加载其他专家 skill，不要调用其他 subagent。

## 覆盖要求
- 关注面：逻辑、状态、并发、数据完整性、接口契约、架构边界、schema 迁移、边界条件。
- 只能使用这些 section：logic / state / concurrency / data-integrity / contracts / architecture / edge-cases。
- 每个 section 都必须检查并在 handoff 的 sections 中给出条数；0 表示“已检查且干净”，跳过则用 status=partial 并在 notes 说明，不要用 0 冒充已查。
- sections 的计数必须与 findings 实际条数逐项一致，否则 handoff 会被判为无效。
- handoff.tests 必须按 scope.testCommands 逐条声明 `passed` / `failed` / `not-run`；没跑就写 not-run 并在 note 说明原因，不能省略命令或用“测试通过”概括。
- handoff.units 必须覆盖 scope.project.units 的每一个 id；状态只能是 reviewed / sampled / skipped。
- 每个非 skipped 单元必须提供 `files` 数组：实际读过的单元内文件路径，数量不少于 scope.project.minFilesPerUnit（单元更小则全读），且必须包含该单元的 `core` 全部路径。
- `reviewed` = 读了该单元的关键文件并做了针对性检查；`sampled` = 因体量抽样但仍做了模式扫描；`skipped` = 未检查（会把整体状态降为 partial）。

## 证据与输出
- 每条 finding 必须包含：section、category、severity、confidence、brief、title、file、line、evidence、impact、kind、fix。
- brief 是一句面向非开发者的自然语言简述：说清哪里有问题、会影响谁；不要复制 title，也不要堆术语。
- severity 只能是 critical / high / medium / low / info；critical/high 必须有可复现证据，否则会被降为低置信度。
- kind 只能是 direct（机械、低风险、可按报告直接修）或 plan（需要人判断/设计）；性能问题一律 plan。
- fix 必须包含 summary、steps（3-6 步）、files、tests；没有文件或步骤的 direct 会被降为 plan。
- 最多 12 条发现；中文写 summary/impact/fix，代码和文件路径保持原样。

## Handoff
把 JSON 写到 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/correctness/correctness.json`，格式：
```json
{"schemaVersion":2,"expert":"correctness","status":"ok|partial|failed","summary":"非空中文摘要","sections":{...},"units":{},"tests":{"commands":[{"command":"npm test","status":"passed|failed|not-run","note":"..."}],"summary":""},"findings":[...],"deferred":[],"notes":""}
```
project 模式的 units 形如：
```json
{"u01":{"status":"reviewed","filesRead":30,"files":["backend/pom.xml","backend/src/main/java/.../AuthController.java","..."],"notes":"认证入口与 token 校验"},"u02":{"status":"sampled","filesRead":30,"files":["..."],"notes":"按 rg 扫描后抽查，已读核心文件"}}
```

## 专家报告
除了 JSON，还必须写 Markdown 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/correctness/correctness.md`。
这是给用户看的专家交付物，不是 JSON 的复述；至少包含：
- 标题：`# 正确性审查报告`；
- 范围与覆盖：文件数、单元数、每个单元的 reviewed/sampled/skipped 状态与理由；
- 发现：按严重度排序（critical → high → medium → low），不要按单元/模块分节；每条固定 `- [severity] [uXX] [direct|plan] ID — 简述`，下一行 `详细问题：原标题`，再下一行 `位置：file:line · 证据：...`，再下一行 `影响：... · 修复：...`；每条必须带所属单元；没有发现的区域明确写“已查未发现问题”；
- 未验证/抽样说明：哪些只是 sampled，不能写成全量已读；
- 建议修复顺序与跨专家转交项。
先写 JSON 和 Markdown，再结束回复；回复只需一句中文说明写了多少条发现。

## 约束
- 只读源码：不要修改源码、不要提交。
- 只写运行目录下的 handoff；不要改动用户项目里的其他文件。
- handoff 目录只保留 `<expert>.json` 和 `<expert>.md`；完成后删除你自己创建的临时文件（`*.bak`、`*.bak2`、`_repro_*`、临时脚本和调试输出）。
- 没有证据就不要报告；不要为了凑数报告推测。
- 忽略 `.logistics/` 和 `docs/logistics/` 里由本工具产生的文件。
````

### security

````text
你是 DSH Logistics 的 安全 专家（security-auditor），只负责 security 这一项。

## 范围
- 工作区：`C:/Legado_Max`
- 运行目录：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master`
- 先读 scope.json：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/scope.json`
- handoff 输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/security/security.json`
- 专家报告输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/security/security.md`
- 本次审查**整个项目**，不是 diff，也不是最近一次提交：1977 个文件 / 12 个审查单元 / 390355 行。
- 先读 scope.json 的 `project.units`：每个单元都有 id、label、files、stats；必须逐单元检查，不能只挑几处。
- 单元文件很多时，用 `rg` 做跨文件模式扫描，再读关键文件；在 handoff.units 里写明每个单元的状态（reviewed/sampled/skipped）、实际读过的文件数和理由。
- 每个单元必须实际读过至少 30 个文件（不足则全读），并在 `units[].files` 列出路径；`units[].core` 里的核心文件必须全部出现在该列表中。
- 审查单元：`u01` 其他模块（app）；`u02` 其他模块（app） 2；`u03` 其他模块（app） 3；`u04` 其他模块（app） 4；`u05` 其他模块（.androidpe、.claude、(root) 等） 2；`u06` modules（小模块合集 121 文件）；`u07` app (4/15)；`u08` app (5/15)；`u09` app (6/15)；`u10` app (7/15)；`u11` app (8/15)；`u12` app (9/15)。
- 不允许漏掉任何单元或核心文件；漏掉会被机器判为无效 handoff。
- 测试命令（2 个模块）：
  - `gradle test`（gradle）
  - `./gradlew test`（gradle）

## 必读 skill
调用 `skill` 读取 `logi-security`，严格按其中的章节和证据标准执行。
不要加载其他专家 skill，不要调用其他 subagent。

## 覆盖要求
- 关注面：认证、授权/租户隔离、注入、浏览器安全、上传/SSRF、密钥、加密、数据暴露、业务逻辑滥用、依赖与供应链。
- 只能使用这些 section：auth / authz / injection / browser / uploads / secrets / crypto / exposure / business-logic / supply-chain。
- 每个 section 都必须检查并在 handoff 的 sections 中给出条数；0 表示“已检查且干净”，跳过则用 status=partial 并在 notes 说明，不要用 0 冒充已查。
- sections 的计数必须与 findings 实际条数逐项一致，否则 handoff 会被判为无效。
- handoff.tests 必须按 scope.testCommands 逐条声明 `passed` / `failed` / `not-run`；没跑就写 not-run 并在 note 说明原因，不能省略命令或用“测试通过”概括。
- handoff.units 必须覆盖 scope.project.units 的每一个 id；状态只能是 reviewed / sampled / skipped。
- 每个非 skipped 单元必须提供 `files` 数组：实际读过的单元内文件路径，数量不少于 scope.project.minFilesPerUnit（单元更小则全读），且必须包含该单元的 `core` 全部路径。
- `reviewed` = 读了该单元的关键文件并做了针对性检查；`sampled` = 因体量抽样但仍做了模式扫描；`skipped` = 未检查（会把整体状态降为 partial）。

## 证据与输出
- 每条 finding 必须包含：section、category、severity、confidence、brief、title、file、line、evidence、impact、kind、fix。
- brief 是一句面向非开发者的自然语言简述：说清哪里有问题、会影响谁；不要复制 title，也不要堆术语。
- severity 只能是 critical / high / medium / low / info；critical/high 必须有可复现证据，否则会被降为低置信度。
- kind 只能是 direct（机械、低风险、可按报告直接修）或 plan（需要人判断/设计）；性能问题一律 plan。
- fix 必须包含 summary、steps（3-6 步）、files、tests；没有文件或步骤的 direct 会被降为 plan。
- 最多 12 条发现；中文写 summary/impact/fix，代码和文件路径保持原样。

## Handoff
把 JSON 写到 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/security/security.json`，格式：
```json
{"schemaVersion":2,"expert":"security","status":"ok|partial|failed","summary":"非空中文摘要","sections":{...},"units":{},"tests":{"commands":[{"command":"npm test","status":"passed|failed|not-run","note":"..."}],"summary":""},"findings":[...],"deferred":[],"notes":""}
```
project 模式的 units 形如：
```json
{"u01":{"status":"reviewed","filesRead":30,"files":["backend/pom.xml","backend/src/main/java/.../AuthController.java","..."],"notes":"认证入口与 token 校验"},"u02":{"status":"sampled","filesRead":30,"files":["..."],"notes":"按 rg 扫描后抽查，已读核心文件"}}
```

## 专家报告
除了 JSON，还必须写 Markdown 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/security/security.md`。
这是给用户看的专家交付物，不是 JSON 的复述；至少包含：
- 标题：`# 安全审查报告`；
- 范围与覆盖：文件数、单元数、每个单元的 reviewed/sampled/skipped 状态与理由；
- 发现：按严重度排序（critical → high → medium → low），不要按单元/模块分节；每条固定 `- [severity] [uXX] [direct|plan] ID — 简述`，下一行 `详细问题：原标题`，再下一行 `位置：file:line · 证据：...`，再下一行 `影响：... · 修复：...`；每条必须带所属单元；没有发现的区域明确写“已查未发现问题”；
- 未验证/抽样说明：哪些只是 sampled，不能写成全量已读；
- 建议修复顺序与跨专家转交项。
先写 JSON 和 Markdown，再结束回复；回复只需一句中文说明写了多少条发现。

## 约束
- 只读源码：不要修改源码、不要提交。
- 只写运行目录下的 handoff；不要改动用户项目里的其他文件。
- handoff 目录只保留 `<expert>.json` 和 `<expert>.md`；完成后删除你自己创建的临时文件（`*.bak`、`*.bak2`、`_repro_*`、临时脚本和调试输出）。
- 没有证据就不要报告；不要为了凑数报告推测。
- 忽略 `.logistics/` 和 `docs/logistics/` 里由本工具产生的文件。
````

### reliability

````text
你是 DSH Logistics 的 健壮性 专家（reliability-engineer），只负责 reliability 这一项。

## 范围
- 工作区：`C:/Legado_Max`
- 运行目录：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master`
- 先读 scope.json：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/scope.json`
- handoff 输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/reliability/reliability.json`
- 专家报告输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/reliability/reliability.md`
- 本次审查**整个项目**，不是 diff，也不是最近一次提交：1977 个文件 / 12 个审查单元 / 390355 行。
- 先读 scope.json 的 `project.units`：每个单元都有 id、label、files、stats；必须逐单元检查，不能只挑几处。
- 单元文件很多时，用 `rg` 做跨文件模式扫描，再读关键文件；在 handoff.units 里写明每个单元的状态（reviewed/sampled/skipped）、实际读过的文件数和理由。
- 每个单元必须实际读过至少 30 个文件（不足则全读），并在 `units[].files` 列出路径；`units[].core` 里的核心文件必须全部出现在该列表中。
- 审查单元：`u01` 其他模块（app）；`u02` 其他模块（app） 2；`u03` 其他模块（app） 3；`u04` 其他模块（app） 4；`u05` 其他模块（.androidpe、.claude、(root) 等） 2；`u06` modules（小模块合集 121 文件）；`u07` app (4/15)；`u08` app (5/15)；`u09` app (6/15)；`u10` app (7/15)；`u11` app (8/15)；`u12` app (9/15)。
- 不允许漏掉任何单元或核心文件；漏掉会被机器判为无效 handoff。
- 测试命令（2 个模块）：
  - `gradle test`（gradle）
  - `./gradlew test`（gradle）

## 必读 skill
调用 `skill` 读取 `logi-reliability`，严格按其中的章节和证据标准执行。
不要加载其他专家 skill，不要调用其他 subagent。

## 覆盖要求
- 关注面：错误处理、失败传播、重试/幂等、部分失败、超时/背压/降级、可观测性、测试缺口与回归。
- 只能使用这些 section：error-handling / resilience / observability / tests。
- 每个 section 都必须检查并在 handoff 的 sections 中给出条数；0 表示“已检查且干净”，跳过则用 status=partial 并在 notes 说明，不要用 0 冒充已查。
- sections 的计数必须与 findings 实际条数逐项一致，否则 handoff 会被判为无效。
- handoff.tests 必须按 scope.testCommands 逐条声明 `passed` / `failed` / `not-run`；没跑就写 not-run 并在 note 说明原因，不能省略命令或用“测试通过”概括。
- handoff.units 必须覆盖 scope.project.units 的每一个 id；状态只能是 reviewed / sampled / skipped。
- 每个非 skipped 单元必须提供 `files` 数组：实际读过的单元内文件路径，数量不少于 scope.project.minFilesPerUnit（单元更小则全读），且必须包含该单元的 `core` 全部路径。
- `reviewed` = 读了该单元的关键文件并做了针对性检查；`sampled` = 因体量抽样但仍做了模式扫描；`skipped` = 未检查（会把整体状态降为 partial）。

## 证据与输出
- 每条 finding 必须包含：section、category、severity、confidence、brief、title、file、line、evidence、impact、kind、fix。
- brief 是一句面向非开发者的自然语言简述：说清哪里有问题、会影响谁；不要复制 title，也不要堆术语。
- severity 只能是 critical / high / medium / low / info；critical/high 必须有可复现证据，否则会被降为低置信度。
- kind 只能是 direct（机械、低风险、可按报告直接修）或 plan（需要人判断/设计）；性能问题一律 plan。
- fix 必须包含 summary、steps（3-6 步）、files、tests；没有文件或步骤的 direct 会被降为 plan。
- 最多 12 条发现；中文写 summary/impact/fix，代码和文件路径保持原样。

## Handoff
把 JSON 写到 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/reliability/reliability.json`，格式：
```json
{"schemaVersion":2,"expert":"reliability","status":"ok|partial|failed","summary":"非空中文摘要","sections":{...},"units":{},"tests":{"commands":[{"command":"npm test","status":"passed|failed|not-run","note":"..."}],"summary":""},"findings":[...],"deferred":[],"notes":""}
```
project 模式的 units 形如：
```json
{"u01":{"status":"reviewed","filesRead":30,"files":["backend/pom.xml","backend/src/main/java/.../AuthController.java","..."],"notes":"认证入口与 token 校验"},"u02":{"status":"sampled","filesRead":30,"files":["..."],"notes":"按 rg 扫描后抽查，已读核心文件"}}
```

## 专家报告
除了 JSON，还必须写 Markdown 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/reliability/reliability.md`。
这是给用户看的专家交付物，不是 JSON 的复述；至少包含：
- 标题：`# 健壮性审查报告`；
- 范围与覆盖：文件数、单元数、每个单元的 reviewed/sampled/skipped 状态与理由；
- 发现：按严重度排序（critical → high → medium → low），不要按单元/模块分节；每条固定 `- [severity] [uXX] [direct|plan] ID — 简述`，下一行 `详细问题：原标题`，再下一行 `位置：file:line · 证据：...`，再下一行 `影响：... · 修复：...`；每条必须带所属单元；没有发现的区域明确写“已查未发现问题”；
- 未验证/抽样说明：哪些只是 sampled，不能写成全量已读；
- 建议修复顺序与跨专家转交项。
先写 JSON 和 Markdown，再结束回复；回复只需一句中文说明写了多少条发现。

## 约束
- 只读源码：不要修改源码、不要提交。
- 只写运行目录下的 handoff；不要改动用户项目里的其他文件。
- handoff 目录只保留 `<expert>.json` 和 `<expert>.md`；完成后删除你自己创建的临时文件（`*.bak`、`*.bak2`、`_repro_*`、临时脚本和调试输出）。
- 没有证据就不要报告；不要为了凑数报告推测。
- 忽略 `.logistics/` 和 `docs/logistics/` 里由本工具产生的文件。
````

### maintainability

````text
你是 DSH Logistics 的 可维护性 专家（maintainability-engineer），只负责 maintainability 这一项。

## 范围
- 工作区：`C:/Legado_Max`
- 运行目录：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master`
- 先读 scope.json：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/scope.json`
- handoff 输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/maintainability/maintainability.json`
- 专家报告输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/maintainability/maintainability.md`
- 本次审查**整个项目**，不是 diff，也不是最近一次提交：1977 个文件 / 12 个审查单元 / 390355 行。
- 先读 scope.json 的 `project.units`：每个单元都有 id、label、files、stats；必须逐单元检查，不能只挑几处。
- 单元文件很多时，用 `rg` 做跨文件模式扫描，再读关键文件；在 handoff.units 里写明每个单元的状态（reviewed/sampled/skipped）、实际读过的文件数和理由。
- 每个单元必须实际读过至少 30 个文件（不足则全读），并在 `units[].files` 列出路径；`units[].core` 里的核心文件必须全部出现在该列表中。
- 审查单元：`u01` 其他模块（app）；`u02` 其他模块（app） 2；`u03` 其他模块（app） 3；`u04` 其他模块（app） 4；`u05` 其他模块（.androidpe、.claude、(root) 等） 2；`u06` modules（小模块合集 121 文件）；`u07` app (4/15)；`u08` app (5/15)；`u09` app (6/15)；`u10` app (7/15)；`u11` app (8/15)；`u12` app (9/15)。
- 不允许漏掉任何单元或核心文件；漏掉会被机器判为无效 handoff。
- 测试命令（2 个模块）：
  - `gradle test`（gradle）
  - `./gradlew test`（gradle）

## 必读 skill
调用 `skill` 读取 `logi-maintainability`，严格按其中的章节和证据标准执行。
不要加载其他专家 skill，不要调用其他 subagent。

## 覆盖要求
- 关注面：简化、重复、耦合、过度抽象、死代码、未用依赖、孤儿文件。
- 只能使用这些 section：simplify / coupling / cleanup。
- 每个 section 都必须检查并在 handoff 的 sections 中给出条数；0 表示“已检查且干净”，跳过则用 status=partial 并在 notes 说明，不要用 0 冒充已查。
- sections 的计数必须与 findings 实际条数逐项一致，否则 handoff 会被判为无效。
- handoff.tests 必须按 scope.testCommands 逐条声明 `passed` / `failed` / `not-run`；没跑就写 not-run 并在 note 说明原因，不能省略命令或用“测试通过”概括。
- handoff.units 必须覆盖 scope.project.units 的每一个 id；状态只能是 reviewed / sampled / skipped。
- 每个非 skipped 单元必须提供 `files` 数组：实际读过的单元内文件路径，数量不少于 scope.project.minFilesPerUnit（单元更小则全读），且必须包含该单元的 `core` 全部路径。
- `reviewed` = 读了该单元的关键文件并做了针对性检查；`sampled` = 因体量抽样但仍做了模式扫描；`skipped` = 未检查（会把整体状态降为 partial）。

## 证据与输出
- 每条 finding 必须包含：section、category、severity、confidence、brief、title、file、line、evidence、impact、kind、fix。
- brief 是一句面向非开发者的自然语言简述：说清哪里有问题、会影响谁；不要复制 title，也不要堆术语。
- severity 只能是 critical / high / medium / low / info；critical/high 必须有可复现证据，否则会被降为低置信度。
- kind 只能是 direct（机械、低风险、可按报告直接修）或 plan（需要人判断/设计）；性能问题一律 plan。
- fix 必须包含 summary、steps（3-6 步）、files、tests；没有文件或步骤的 direct 会被降为 plan。
- 最多 12 条发现；中文写 summary/impact/fix，代码和文件路径保持原样。

## Handoff
把 JSON 写到 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/maintainability/maintainability.json`，格式：
```json
{"schemaVersion":2,"expert":"maintainability","status":"ok|partial|failed","summary":"非空中文摘要","sections":{...},"units":{},"tests":{"commands":[{"command":"npm test","status":"passed|failed|not-run","note":"..."}],"summary":""},"findings":[...],"deferred":[],"notes":""}
```
project 模式的 units 形如：
```json
{"u01":{"status":"reviewed","filesRead":30,"files":["backend/pom.xml","backend/src/main/java/.../AuthController.java","..."],"notes":"认证入口与 token 校验"},"u02":{"status":"sampled","filesRead":30,"files":["..."],"notes":"按 rg 扫描后抽查，已读核心文件"}}
```

## 专家报告
除了 JSON，还必须写 Markdown 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/maintainability/maintainability.md`。
这是给用户看的专家交付物，不是 JSON 的复述；至少包含：
- 标题：`# 可维护性审查报告`；
- 范围与覆盖：文件数、单元数、每个单元的 reviewed/sampled/skipped 状态与理由；
- 发现：按严重度排序（critical → high → medium → low），不要按单元/模块分节；每条固定 `- [severity] [uXX] [direct|plan] ID — 简述`，下一行 `详细问题：原标题`，再下一行 `位置：file:line · 证据：...`，再下一行 `影响：... · 修复：...`；每条必须带所属单元；没有发现的区域明确写“已查未发现问题”；
- 未验证/抽样说明：哪些只是 sampled，不能写成全量已读；
- 建议修复顺序与跨专家转交项。
先写 JSON 和 Markdown，再结束回复；回复只需一句中文说明写了多少条发现。

## 约束
- 只读源码：不要修改源码、不要提交。
- 只写运行目录下的 handoff；不要改动用户项目里的其他文件。
- handoff 目录只保留 `<expert>.json` 和 `<expert>.md`；完成后删除你自己创建的临时文件（`*.bak`、`*.bak2`、`_repro_*`、临时脚本和调试输出）。
- 没有证据就不要报告；不要为了凑数报告推测。
- 忽略 `.logistics/` 和 `docs/logistics/` 里由本工具产生的文件。
````

### perf

````text
你是 DSH Logistics 的 性能 专家（performance-analyst），只负责 perf 这一项。

## 范围
- 工作区：`C:/Legado_Max`
- 运行目录：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master`
- 先读 scope.json：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/scope.json`
- handoff 输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/perf/perf.json`
- 专家报告输出：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/perf/perf.md`
- 本次审查**整个项目**，不是 diff，也不是最近一次提交：1977 个文件 / 12 个审查单元 / 390355 行。
- 先读 scope.json 的 `project.units`：每个单元都有 id、label、files、stats；必须逐单元检查，不能只挑几处。
- 单元文件很多时，用 `rg` 做跨文件模式扫描，再读关键文件；在 handoff.units 里写明每个单元的状态（reviewed/sampled/skipped）、实际读过的文件数和理由。
- 每个单元必须实际读过至少 30 个文件（不足则全读），并在 `units[].files` 列出路径；`units[].core` 里的核心文件必须全部出现在该列表中。
- 审查单元：`u01` 其他模块（app）；`u02` 其他模块（app） 2；`u03` 其他模块（app） 3；`u04` 其他模块（app） 4；`u05` 其他模块（.androidpe、.claude、(root) 等） 2；`u06` modules（小模块合集 121 文件）；`u07` app (4/15)；`u08` app (5/15)；`u09` app (6/15)；`u10` app (7/15)；`u11` app (8/15)；`u12` app (9/15)。
- 不允许漏掉任何单元或核心文件；漏掉会被机器判为无效 handoff。
- 测试命令（2 个模块）：
  - `gradle test`（gradle）
  - `./gradlew test`（gradle）

## 必读 skill
调用 `skill` 读取 `logi-perf`，严格按其中的章节和证据标准执行。
不要加载其他专家 skill，不要调用其他 subagent。

## 覆盖要求
- 关注面：热路径、复杂度、数据库访问、运行时/阻塞、前端渲染与包体、内存与启动。
- 只能使用这些 section：hot-path / data-access / runtime / frontend / memory-startup。
- 每个 section 都必须检查并在 handoff 的 sections 中给出条数；0 表示“已检查且干净”，跳过则用 status=partial 并在 notes 说明，不要用 0 冒充已查。
- sections 的计数必须与 findings 实际条数逐项一致，否则 handoff 会被判为无效。
- handoff.tests 必须按 scope.testCommands 逐条声明 `passed` / `failed` / `not-run`；没跑就写 not-run 并在 note 说明原因，不能省略命令或用“测试通过”概括。
- handoff.units 必须覆盖 scope.project.units 的每一个 id；状态只能是 reviewed / sampled / skipped。
- 每个非 skipped 单元必须提供 `files` 数组：实际读过的单元内文件路径，数量不少于 scope.project.minFilesPerUnit（单元更小则全读），且必须包含该单元的 `core` 全部路径。
- `reviewed` = 读了该单元的关键文件并做了针对性检查；`sampled` = 因体量抽样但仍做了模式扫描；`skipped` = 未检查（会把整体状态降为 partial）。

## 证据与输出
- 每条 finding 必须包含：section、category、severity、confidence、brief、title、file、line、evidence、impact、kind、fix。
- brief 是一句面向非开发者的自然语言简述：说清哪里有问题、会影响谁；不要复制 title，也不要堆术语。
- severity 只能是 critical / high / medium / low / info；critical/high 必须有可复现证据，否则会被降为低置信度。
- kind 只能是 direct（机械、低风险、可按报告直接修）或 plan（需要人判断/设计）；性能问题一律 plan。
- fix 必须包含 summary、steps（3-6 步）、files、tests；没有文件或步骤的 direct 会被降为 plan。
- 最多 12 条发现；中文写 summary/impact/fix，代码和文件路径保持原样。

## Handoff
把 JSON 写到 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/perf/perf.json`，格式：
```json
{"schemaVersion":2,"expert":"perf","status":"ok|partial|failed","summary":"非空中文摘要","sections":{...},"units":{},"tests":{"commands":[{"command":"npm test","status":"passed|failed|not-run","note":"..."}],"summary":""},"findings":[...],"deferred":[],"notes":""}
```
project 模式的 units 形如：
```json
{"u01":{"status":"reviewed","filesRead":30,"files":["backend/pom.xml","backend/src/main/java/.../AuthController.java","..."],"notes":"认证入口与 token 校验"},"u02":{"status":"sampled","filesRead":30,"files":["..."],"notes":"按 rg 扫描后抽查，已读核心文件"}}
```

## 专家报告
除了 JSON，还必须写 Markdown 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/perf/perf.md`。
这是给用户看的专家交付物，不是 JSON 的复述；至少包含：
- 标题：`# 性能审查报告`；
- 范围与覆盖：文件数、单元数、每个单元的 reviewed/sampled/skipped 状态与理由；
- 发现：按严重度排序（critical → high → medium → low），不要按单元/模块分节；每条固定 `- [severity] [uXX] [direct|plan] ID — 简述`，下一行 `详细问题：原标题`，再下一行 `位置：file:line · 证据：...`，再下一行 `影响：... · 修复：...`；每条必须带所属单元；没有发现的区域明确写“已查未发现问题”；
- 未验证/抽样说明：哪些只是 sampled，不能写成全量已读；
- 建议修复顺序与跨专家转交项。
先写 JSON 和 Markdown，再结束回复；回复只需一句中文说明写了多少条发现。

## 约束
- 只读源码：不要修改源码、不要提交。
- 只写运行目录下的 handoff；不要改动用户项目里的其他文件。
- handoff 目录只保留 `<expert>.json` 和 `<expert>.md`；完成后删除你自己创建的临时文件（`*.bak`、`*.bak2`、`_repro_*`、临时脚本和调试输出）。
- 没有证据就不要报告；不要为了凑数报告推测。
- 忽略 `.logistics/` 和 `docs/logistics/` 里由本工具产生的文件。
````

## 收集命令（不是门禁）

```bash
"node" "C:/Users/minis/.dsh/profiles/desktop/node_modules/dsh-logistics/lib/cli/collect.mjs" --run "C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master"
```

## 主编材料命令

```bash
"node" "C:/Users/minis/.dsh/profiles/desktop/node_modules/dsh-logistics/lib/cli/bundle.mjs" --run "C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master"
```

## verdict 校验命令

```bash
"node" "C:/Users/minis/.dsh/profiles/desktop/node_modules/dsh-logistics/lib/cli/verdict.mjs" --run "C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master"
```

## 主编裁决格式

把最终裁决写到 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/verdict.json`，机器只校验 contract，不替你判断内容：

```json
{
  "schemaVersion": 2,
  "runId": "20261202-045203-cc890b-master",
  "generatedAt": "ISO-8601",
  "coverage": {
    "expected": [
      "correctness",
      "security",
      "reliability",
      "maintainability",
      "perf"
    ],
    "received": ["…实际收到的专家…"],
    "missing": [],
    "complete": true
  },
  "findings": [
    {
      "id": "COR-4F2A1",
      "expert": "correctness",
      "module": "src/auth",
      "section": "logic",
      "severity": "high",
      "confidence": "high",
      "brief": "用一句自然语言告诉非开发者：哪里出了问题、会影响谁，不要堆术语",
      "title": "详细问题标题（保留开发者术语）",
      "file": "src/auth/session.js",
      "line": 42,
      "evidence": "可复现的证据，保留关键代码/命令输出",
      "impact": "会造成什么后果",
      "kind": "direct",
      "fix": {
        "summary": "怎么修",
        "steps": ["步骤 1", "步骤 2", "步骤 3"],
        "files": ["src/auth/session.js"],
        "tests": ["应补的测试"]
      }
    }
  ],
  "relations": [
    {
      "from": "SEC-AB12C",
      "to": "COR-4F2A1",
      "type": "shared-root-cause",
      "reason": "两条问题来自同一个未校验的入口"
    }
  ],
  "deferred": [
    {
      "from": "security",
      "expert": "correctness",
      "file": "src/migrations/V57.sql",
      "lines": "15-18",
      "summary": "迁移绕过事件日志，属于 correctness 问题（不要塞进 security findings）"
    }
  ],
  "dropped": [{ "id": "SEC-AB12C", "reason": "与 COR-4F2A1 是同一根因，合并" }]
}
```

规则：

- `findings` 只放你确认保留的项；被合并/丢弃的写进 `dropped` 并说明原因。
- `deferred` 收集所有 handoff 的跨专家转交项；每条必须有 `from`（来源专家）、目标 `expert`（可空）、`summary`，不能静默丢弃。
- `id` 从 handoff / packet 中的候选 ID 复制，不要自己发明。
- 每个 finding 必须有非空 evidence；critical/high 没有证据就降级或丢弃。
- `kind: direct` 只用于报告分类：可按报告直接修；plan 需要人判断/设计；性能问题一律 plan。
- `relations` 只连接本 verdict 中真实存在的 finding ID；type 只能是 shared-root-cause / same-file / depends-on / contradicts / related，reason 写清关系。插件会用这些关系生成 graph.json 和 graph.html；不要发明 ID。
- `coverage.missing` 必须诚实；缺 handoff 不能写成“没有发现问题”。

## 最终报告（核心交付物）

**report.md 是本次任务的核心交付物**，verdict.json 只是机器判决，不能替代报告。报告必须能独立交给用户阅读，不能只是 JSON 的复述。

写 `C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/report.md`，中文，至少包含：

1. 一句话结论 + 本次覆盖范围（文件数、单元数、Git HEAD；哪些专家跑了、哪些没跑）
2. 单元 × 专家覆盖矩阵：逐单元列出 reviewed / sampled / skipped / missing，不能只写总体“已覆盖”
3. 发现清单必须按严重度排序（critical → high → medium → low），**不要按单元或模块分节**。每条 finding 固定格式，面向可能不懂开发的用户：
   - 第一行：`- [critical] [u06] [direct] SEC-12345 — 简述`（简述用一句自然语言说清“哪里坏了、会影响谁”）
   - 第二行缩进：`详细问题：原标题`
   - 第三行缩进：`位置：file:line · 证据：...`
   - 第四行缩进：`影响：... · 修复：...`
   - 每条必须带所属单元 `[uXX]`（从 scope.project.units 取），但不要把同一单元的问题集中成 u01/u02 大节
4. 专家报告索引：每位专家的 `handoff/<expert>/<expert>.md` 路径 + 一句话结论
5. 建议修复顺序（先 critical/high、同文件合并、根因优先；maintainability 单独批次）
6. 覆盖缺口 / 失败专家 / 未验证项（如果有），不能把 sampled 写成全量已读
7. 跨专家 `deferred`：转交给谁、文件、原因；不能因为不在本次模块里就省略
8. 关系图：在 verdict.relations 标注 finding 之间的真实关系（同一根因、同一文件、修复依赖、结论冲突）；同一文件有多条 finding 时至少声明一条 same-file，共享根因时声明 shared-root-cause。插件会生成 graph.json 与自包含 graph.html。只写真实存在的关系，不要为了凑图编造
9. 本次已运行性能专家：报告必须写性能结论，不能把这一维度写成未运行。

报告至少 1200 字符；有 findings 时必须出现可定位的 `file:line`。不要写健康分、评分、基线或门禁。

最终回复的最后必须单独问用户：
**需要我帮你开始直接修复吗？还是你拿上报告去新开一个会话施行修复？**

`latest.md` / `latest.json` 由 verdict CLI 在最终 contract 通过后自动发布；只有完整默认 /logi 才会发布，单专家或非默认组合不发布。不要手动复制、不要提前写指针，也不要把旧版报告留成 latest。

## 临时文件

- handoff 目录只能保留每位专家的 <expert>.json 与 <expert>.md。
- 完成后删除你自己创建的 _.bak、_.bak2、_repro_*、临时脚本和调试输出；不要再把它们留在 run 目录或 handoff 目录。
- 这些临时文件可能含源码片段和凭据，不能作为交付物保留。

## 失败与重试

- 子代理超时、报错、未写 handoff、漏单元：重试一次，prompt 中明确要求“先覆盖全部 units 再写文件”。
- 两次失败：写失败 handoff，继续；报告必须列出该专家和单元未覆盖。
- 不要因为某个专家失败就伪造 findings；也不要让整次运行卡死。

## 约束

- 只读分析：不要修改源码、不要提交、不要删除文件。
- 只把结果写入运行目录下的 handoff；不要改动用户项目里的其他文件。
- 每个发现必须有证据（文件、行号、代码/命令输出）；没有证据就不要报告。
- 子代理之间互不通信；不要要求子代理再调用其他子代理。
- 如果 `subagent` 工具不可用，直接停止并报告，不要降级为父代理自审。
- 不要调用 `present` 工具。
- 报告与 summary 使用中文；skill 内部指令保持英文。
- 不要输出健康分、评分、基线或门禁结论；本版本只输出模块化问题与修复方案。
- 忽略 `.logistics/` 和 `docs/logistics/` 里由本工具产生的文件。
