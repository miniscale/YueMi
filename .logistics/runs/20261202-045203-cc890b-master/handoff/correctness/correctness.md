# 正确性审查报告

## 范围与覆盖

本次依据 scope.json 对整个项目划分的 12 个单元进行只读审查，范围登记为 1977 个文件、390355 行。每单元实际读取 30 个文件，合计 360 个不同文件，包含全部 144 个指定核心文件。这里的“读取”是有界源码片段抽样：大文件初筛常为约 15 行，并非已经逐行读完 360 个文件，更不代表已经全量读完 1977 个文件。对四条最终发现另行追踪了调用、持久化或接口契约。发现共 4 条，均为 medium；全部需要按计划修复，本轮没有修改源码。

跨文件扫描覆盖了 app/src 的 Kotlin/Java 路径以及 modules 中的 Java/Kotlin/TypeScript/Vue/Gradle 路径，分别得到 92 个文件中的 234 处相关命中、51 个文件中的 183 处命中；命中仅用于导航，不计作文件精读。曾从仓库根目录扫描时因旁支工作树和生成物触及扫描上限，随后收窄路径重扫；该次不完整结果不作为覆盖证明。

| 单元 | 状态    | 实际读取 | 检查重点与抽样理由                                                     |
| ---- | ------- | -------- | ---------------------------------------------------------------------- |
| u01  | sampled | 30       | API入口、返回契约、目录替换与相关仪器测试；体量240文件，核心全部抽样。 |
| u02  | sampled | 30       | RSS、上传、视频、图片与列表交互；按核心和非核心代表文件抽样。          |
| u03  | sampled | 30       | 任务、权限、音频回归测试及工具函数；测试源码读取不代表执行通过。       |
| u04  | sampled | 30       | 实体、加密适配、配置、备份恢复、JS桥接；检查存储边界与状态口径。       |
| u05  | sampled | 30       | 根构建、CI脚本、Web API与认证封装；检查入口和配置契约。                |
| u06  | sampled | 30       | EPUB与Rhino模块核心、解析与流处理；121文件采用代表片段抽样。           |
| u07  | sampled | 30       | 权限回调生命周期、规则分析与Cronet上传契约；核心全部读取。             |
| u08  | sampled | 30       | 登录v2、音频服务、自动任务并发和续跑状态；核对限额和状态更新。         |
| u09  | sampled | 30       | 服务、书籍信息、换源与导入；检查异步结果与数据边界。                   |
| u10  | sampled | 30       | 阅读排版、章节接口、漫画加载；检查复用、布局和页面状态。               |
| u11  | sampled | 30       | 阅读、源管理、分享渲染、段评状态；检查身份和任务生命周期。             |
| u12  | sampled | 30       | 调试页、封面配置、主题及底栏管理；进一步追踪草稿取消和导入身份。       |

各单元实际读取的路径完整记录在 correctness.json 的 units，并附于本文末尾。logic、concurrency、architecture 已在抽样控制流、并发交错和边界检查中检查，未另立独立问题，记为“已查未发现问题”；这不构成全库没有缺陷的保证。其余未形成发现的抽样区域同样为“已查未发现问题”。

## 发现

- [medium] [u01] [plan] COR-001 — 同一本书并发刷新目录可能留下两份结果混合的章节列表。
  详细问题：refreshToc删除、插入目录与更新书籍未置于同一事务。
  位置：app/src/main/java/io/legado/app/api/controller/BookController.kt:165 · 证据：151–154、159–167均分别调用delByBook、insert和bookDao.update；BookChapterDao.kt:51–58没有组合事务。假设A获取100章、B获取90章，A删除→B删除→A插100章→B插90章，BookChapter.kt:33–36的唯一索引只能替换0..89，留下A的末10章。ReaderProvider.kt:114–135直接分派刷新，没有外围串行保护。该交错来自静态推导，未实跑。
  影响：目录与书籍元数据可能不一致，删除和插入间可读到空目录，后续写入失败也不能恢复旧目录。 · 修复：网络请求放在事务外，组合目录删除、插入和必要字段更新为一个事务，并用并发屏障与故障注入验证完整快照和回滚。

- [medium] [u12] [plan] COR-002 — 更换底栏图标后取消编辑，原来保存的图片仍可能被替换。
  详细问题：图标选择直接覆盖正式配置资产，取消草稿无法撤销。
  位置：app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageActivity.kt:61 · 证据：55–64用原配置id和固定itemKey_state.extension写入正式文件，FileOutputStream在确认前截断旧文件；NavigationBarManageViewModel.kt:89–95只复制配置并在取消时清空草稿，NavigationBarManageScreen.kt:176–186的取消直接调用clearDraft。保存PNG图标后再选另一张PNG并取消，两次路径相同而旧字节已经被覆盖。未设备复现。
  影响：取消无法恢复旧图标，复制失败还可能损坏原图。 · 修复：使用会话临时资产或独立文件名，保存时提交新路径，取消清理草稿资产；断言取消前后旧文件摘要一致，并覆盖复制失败与过期异步结果。

- [medium] [u12] [plan] COR-003 — 把导出的自定义底栏配置导回当前列表，会产生重复条目身份。
  详细问题：导入既有自定义底栏配置保留id并追加，破坏列表唯一键。
  位置：app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageViewModel.kt:241 · 证据：187–188导出包含id；225–243只重建builtin_前缀id，自定义id原样allConfigs.add后持久化。NavigationBarConfig.kt:254–277、300–305不去重；NavigationBarManageScreen.kt:223–226使用it.id作为key，经DayNightPager.kt:178–191传给LazyColumn。导出并回导custom_123即可构造两个相同key。未运行UI。
  影响：可导致Compose重复key异常，且应用、编辑、删除不能唯一标识条目；重复数据重启后仍存在。 · 修复：确定冲突时覆盖或复制的语义，入库前保证id唯一，并兼容加载已存的重复id；增加导出回导、连续导入和旧数据回归。

- [medium] [u07] [plan] COR-004 — Cronet上传重放时，可重放内容被拒绝，一次性内容反而被允许再次读取。
  详细问题：两个上传提供器将isOneShot校验反写，大文件rewind还缺少完成通知。
  位置：app/src/main/java/io/legado/app/lib/cronet/BodyUploadProvider.kt:56 · 证据：55–59与LargeBodyUploadProvider.kt:64–68均使用check(body.isOneShot())，与OkHttp的一次性语义相反。后者没有onRewindSucceeded或onRewindError，且复用原Pipe。CronetHelper.kt:98–105将两种provider注册给Cronet。已核对官方接口文档；可用默认isOneShot=false的body与记录sink直接构造回归，尚未运行。并非断言所有重定向都会调用该方法。
  影响：需要重放时普通body被错误拒绝，大文件可能等不到完成，一次性流被二次消费。 · 修复：拒绝一次性内容并明确回调错误，正确重置可重放buffer或Pipe，停止旧生产任务，并验证恰好一次完成通知与字节一致；不能只反转布尔条件而保留大文件状态机缺陷。

## 未验证与测试状态

- gradle test：not-run。本轮仅做只读静态审查，未启动Gradle或生成构建产物。
- ./gradlew test：not-run。同上；后续应由主代理在修复后安排隔离构建与回归。

没有运行设备交互、Room并发故障注入、Cronet重放或Compose复现，也没有运行lint。报告中的回归用例是待执行建议。读取了测试文件不等于测试通过，以上严重度不使用未经执行的成功断言。大体量解析器、数据库迁移、阅读绘制等仅经过指定核心和代表片段抽样，应在对应修复改动时继续深入。

## 修复顺序与跨专家转交

建议先处理COR-003，避免普通回导操作破坏配置管理列表；再处理COR-002的不可撤销资产覆盖；之后修COR-001的数据库快照一致性；最后完整修复COR-004的重放状态机并做契约测试。四项均为plan，修复方案和详细测试项同时写在JSON，不应由报告自动机械改写多处逻辑。

没有额外登记跨专家发现。网络重试、失败传播与资源清理交由健壮性专家统一评估，图片下载成本与缓存占用交由性能专家负责；未把未确认的猜测作为问题转交。

## 实际读取文件清单

以下清单是每单元达到规定数量的实际读取路径；额外证据追踪文件不用于扩大覆盖数字。

### u01 (sampled, 30)

- `app/build.gradle`
- `app/src/androidTest/java/io/legado/app/api/controller/ReplaceRuleControllerTest.kt`
- `app/src/androidTest/java/io/legado/app/api/ReaderProviderRoutingTest.kt`
- `app/src/main/java/io/legado/app/api/controller/BackupController.kt`
- `app/src/main/java/io/legado/app/api/controller/BookController.kt`
- `app/src/main/java/io/legado/app/api/controller/BookSourceController.kt`
- `app/src/main/java/io/legado/app/api/controller/ParagraphReviewController.kt`
- `app/src/main/java/io/legado/app/api/controller/ReplaceRuleController.kt`
- `app/src/main/java/io/legado/app/api/controller/ReviewCardSettingsController.kt`
- `app/src/main/java/io/legado/app/api/controller/RssSourceController.kt`
- `app/src/main/java/io/legado/app/api/ReaderProvider.kt`
- `app/src/main/java/io/legado/app/api/ReturnData.kt`
- `app/src/androidTest/java/io/legado/app/AndroidJsTest.kt`
- `app/src/androidTest/java/io/legado/app/data/dao/AudioProgressDaoTest.kt`
- `app/src/androidTest/java/io/legado/app/data/dao/BookmarkSearchTest.kt`
- `app/src/androidTest/java/io/legado/app/help/config/ApplicationThemeComponentsAndroidRoundTripTest.kt`
- `app/src/androidTest/java/io/legado/app/help/ScriptPermissionRuntimeTest.kt`
- `app/src/androidTest/java/io/legado/app/HttpTest.kt`
- `app/src/androidTest/java/io/legado/app/HttpTtsTest.kt`
- `app/src/androidTest/java/io/legado/app/MigrationTest.kt`
- `app/src/androidTest/java/io/legado/app/model/NativeReviewAvatarCacheAndroidTest.kt`
- `app/src/androidTest/java/io/legado/app/model/NativeReviewCardHtmlLayoutTest.kt`
- `app/src/androidTest/java/io/legado/app/model/NativeReviewCardRendererTest.kt`
- `app/src/androidTest/java/io/legado/app/model/NativeReviewCardTypographyRendererTest.kt`
- `app/src/androidTest/java/io/legado/app/model/ParagraphBubbleTemplateAndroidTest.kt`
- `app/src/androidTest/java/io/legado/app/ui/book/bookmark/BookmarkHeaderTouchListenerTest.kt`
- `app/src/androidTest/java/io/legado/app/ui/book/read/ContentEditDialogAndroidTest.kt`
- `app/src/androidTest/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewAvatarAndroidTest.kt`
- `app/src/androidTest/java/io/legado/app/ui/config/bubble/BubbleManageUiAndroidTest.kt`
- `app/src/androidTest/java/io/legado/app/ui/config/review/NativeReviewCardPreviewViewTest.kt`

### u02 (sampled, 30)

- `app/src/main/java/io/legado/app/ui/source/BaseContentSearchDialog.kt`
- `app/src/main/java/io/legado/app/ui/widget/image/PhotoView.kt`
- `app/src/main/java/io/legado/app/ui/rss/read/ReadRssActivity.kt`
- `app/src/main/java/io/legado/app/ui/upload/DirectLinkUploadScreen.kt`
- `app/src/main/java/io/legado/app/ui/video/VideoPlayerActivity.kt`
- `app/src/main/java/io/legado/app/ui/widget/recycler/DragSelectTouchHelper.kt`
- `app/src/main/java/io/legado/app/ui/urlRecord/UrlRecordScreen.kt`
- `app/src/main/java/io/legado/app/ui/widget/dialog/BottomWebViewDialog.kt`
- `app/src/main/java/io/legado/app/ui/rss/source/edit/RssSourceEditActivity.kt`
- `app/src/main/java/io/legado/app/utils/ACache.kt`
- `app/src/main/java/io/legado/app/ui/video/player/VideoPlayer.kt`
- `app/src/main/java/io/legado/app/ui/widget/dialog/TextDialog.kt`
- `app/src/main/java/io/legado/app/ui/qrcode/QrCodeFragment.kt`
- `app/src/main/java/io/legado/app/ui/qrcode/QrCodeResult.kt`
- `app/src/main/java/io/legado/app/ui/qrcode/ScanResultCallback.kt`
- `app/src/main/java/io/legado/app/ui/replace/edit/ReplaceEditActivity.kt`
- `app/src/main/java/io/legado/app/ui/replace/edit/ReplaceEditViewModel.kt`
- `app/src/main/java/io/legado/app/ui/replace/GroupManageDialog.kt`
- `app/src/main/java/io/legado/app/ui/replace/ReplaceRuleActivity.kt`
- `app/src/main/java/io/legado/app/ui/replace/ReplaceRuleAdapter.kt`
- `app/src/main/java/io/legado/app/ui/replace/ReplaceRuleContentSearchDialog.kt`
- `app/src/main/java/io/legado/app/ui/replace/ReplaceRuleContentSearchViewModel.kt`
- `app/src/main/java/io/legado/app/ui/replace/ReplaceRuleViewModel.kt`
- `app/src/main/java/io/legado/app/ui/rss/article/BaseRssArticlesAdapter.kt`
- `app/src/main/java/io/legado/app/ui/rss/article/ReadRecordDialog.kt`
- `app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter.kt`
- `app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter1.kt`
- `app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter2.kt`
- `app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter3.kt`
- `app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter4.kt`

### u03 (sampled, 30)

- `app/src/test/java/io/legado/app/api/controller/ParagraphReviewControllerTest.kt`
- `app/src/test/java/io/legado/app/api/controller/ReviewCardSettingsControllerTest.kt`
- `app/src/test/java/io/legado/app/lib/permission/RequestCleanupTest.kt`
- `app/src/test/java/io/legado/app/model/login/LoginUiV2Test.kt`
- `app/src/test/java/io/legado/app/service/AudioPlayPauseRegressionTest.kt`
- `app/src/test/java/io/legado/app/service/AutoTaskBatchPolicyTest.kt`
- `app/src/test/java/io/legado/app/service/AutoTaskBatchRunnerTest.kt`
- `app/src/test/java/io/legado/app/service/AutoTaskBatchTraceTest.kt`
- `app/src/test/java/io/legado/app/service/AutoTaskContinuationPolicyTest.kt`
- `app/src/test/java/io/legado/app/service/AutoTaskReceiverDeadlineTest.kt`
- `app/src/test/java/io/legado/app/service/DownloadPollingPolicyTest.kt`
- `app/src/test/java/io/legado/app/service/DownloadProgressTest.kt`
- `app/src/main/java/io/legado/app/utils/AsyncFileHandler.kt`
- `app/src/main/java/io/legado/app/utils/BitmapUtils.kt`
- `app/src/main/java/io/legado/app/utils/BookChapterExtensions.kt`
- `app/src/main/java/io/legado/app/utils/ByteArrayExtensions.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/BaseCanvasRecorder.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorder.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderApi23Impl.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderApi29Impl.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderExtensions.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderFactory.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderImpl.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderLocked.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/pools/CanvasPool.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/pools/PicturePool.kt`
- `app/src/main/java/io/legado/app/utils/canvasrecorder/pools/RenderNodePool.kt`
- `app/src/main/java/io/legado/app/utils/ChineseUtils.kt`
- `app/src/main/java/io/legado/app/utils/CollectionExtensions.kt`
- `app/src/main/java/io/legado/app/utils/ColorUtils.kt`

### u04 (sampled, 30)

- `app/src/main/java/io/legado/app/data/entities/Server.kt`
- `app/src/main/java/io/legado/app/help/crypto/AsymmetricCrypto.kt`
- `app/src/main/java/io/legado/app/help/crypto/Sign.kt`
- `app/src/main/java/io/legado/app/help/crypto/SymmetricCryptoAndroid.kt`
- `app/src/main/java/io/legado/app/help/http/api/CookieManagerInterface.kt`
- `app/src/main/java/io/legado/app/help/storage/Restore.kt`
- `app/src/main/java/io/legado/app/help/config/AppConfig.kt`
- `app/src/main/java/io/legado/app/help/storage/Backup.kt`
- `app/src/main/java/io/legado/app/help/JsExtensions.kt`
- `app/src/main/java/io/legado/app/help/http/ObsoleteUrlFactory.kt`
- `app/src/main/java/io/legado/app/help/config/ApplicationThemeManager.kt`
- `app/src/main/java/io/legado/app/help/config/ReadBookConfig.kt`
- `app/src/main/java/io/legado/app/data/entities/HomepageCustomSet.kt`
- `app/src/main/java/io/legado/app/data/entities/HomepageModule.kt`
- `app/src/main/java/io/legado/app/data/entities/HttpTTS.kt`
- `app/src/main/java/io/legado/app/data/entities/KeyboardAssist.kt`
- `app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecord.kt`
- `app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordDetail.kt`
- `app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordSession.kt`
- `app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordSessionDisplay.kt`
- `app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordTimelineDay.kt`
- `app/src/main/java/io/legado/app/data/entities/ReadRecordShow.kt`
- `app/src/main/java/io/legado/app/data/entities/ReplaceBook.kt`
- `app/src/main/java/io/legado/app/data/entities/ReplaceRule.kt`
- `app/src/main/java/io/legado/app/data/entities/RssArticle.kt`
- `app/src/main/java/io/legado/app/data/entities/RssReadRecord.kt`
- `app/src/main/java/io/legado/app/data/entities/RssSource.kt`
- `app/src/main/java/io/legado/app/data/entities/RssSourceLite.kt`
- `app/src/main/java/io/legado/app/data/entities/RssStar.kt`
- `app/src/main/java/io/legado/app/data/entities/rule/BookInfoRule.kt`

### u05 (sampled, 30)

- `.claude/settings.json`
- `.claude/settings.local.json`
- `.github/ISSUE_TEMPLATE/config.yml`
- `build.gradle`
- `modules/web/index.html`
- `modules/web/package.json`
- `modules/web/src/api/api.ts`
- `modules/web/src/api/auth.ts`
- `modules/web/src/api/axios.ts`
- `modules/web/src/api/index.ts`
- `modules/web/src/App.vue`
- `modules/web/src/main.ts`
- `.androidpe/data/data-model.xml`
- `.androidpe/editor/opened_files.xml`
- `.claude/skills/diagnosing-bugs/scripts/hitl-loop.template.sh`
- `.commitlintrc.js`
- `.github/dependabot.yml`
- `.github/ISSUE_TEMPLATE/01-bugReport.yml`
- `.github/ISSUE_TEMPLATE/02-featureRequest.yml`
- `.github/scripts/cronet.sh`
- `.github/scripts/lzy_web.py`
- `.github/scripts/release-notes.mjs`
- `.github/scripts/tg_bot.py`
- `.github/workflows/build-onlyDebug.yaml`
- `.github/workflows/cronet.yml`
- `.github/workflows/lint.yaml`
- `.github/workflows/release.yml`
- `.github/workflows/stale.yml`
- `.github/workflows/sync-upstream.yml`
- `.github/workflows/test.yml`

### u06 (sampled, 30)

- `modules/book/build.gradle`
- `modules/rhino/build.gradle`
- `modules/book/src/main/java/me/ag2s/epublib/domain/Relator.java`
- `modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XMLObjectImpl.java`
- `modules/book/src/main/java/me/ag2s/epublib/util/IOUtil.java`
- `modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XmlNode.java`
- `modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XMLList.java`
- `modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XML.java`
- `modules/book/src/main/java/me/ag2s/epublib/util/commons/io/XmlStreamReader.java`
- `modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XMLLibImpl.java`
- `modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XmlProcessor.java`
- `modules/book/src/main/java/me/ag2s/epublib/epub/PackageDocumentReader.java`
- `modules/book/src/main/java/me/ag2s/base/PfdHelper.java`
- `modules/book/src/main/java/me/ag2s/base/ThrowableUtils.java`
- `modules/book/src/main/java/me/ag2s/epublib/browsersupport/NavigationEvent.java`
- `modules/book/src/main/java/me/ag2s/epublib/browsersupport/NavigationEventListener.java`
- `modules/book/src/main/java/me/ag2s/epublib/browsersupport/NavigationHistory.java`
- `modules/book/src/main/java/me/ag2s/epublib/browsersupport/Navigator.java`
- `modules/book/src/main/java/me/ag2s/epublib/browsersupport/package-info.java`
- `modules/book/src/main/java/me/ag2s/epublib/Constants.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/Author.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/Date.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/EpubBook.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/EpubResourceProvider.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/FileResourceProvider.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/Guide.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/GuideReference.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/Identifier.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/LazyResource.java`
- `modules/book/src/main/java/me/ag2s/epublib/domain/LazyResourceProvider.java`

### u07 (sampled, 30)

- `app/src/main/java/io/legado/app/lib/permission/OnErrorCallback.kt`
- `app/src/main/java/io/legado/app/lib/permission/OnPermissionsDeniedCallback.kt`
- `app/src/main/java/io/legado/app/lib/permission/OnPermissionsGrantedCallback.kt`
- `app/src/main/java/io/legado/app/lib/permission/OnPermissionsResultCallback.kt`
- `app/src/main/java/io/legado/app/lib/permission/OnRequestPermissionsResultCallback.kt`
- `app/src/main/java/io/legado/app/lib/permission/PermissionActivity.kt`
- `app/src/main/java/io/legado/app/lib/permission/Permissions.kt`
- `app/src/main/java/io/legado/app/lib/permission/PermissionsCompat.kt`
- `app/src/main/java/io/legado/app/lib/permission/Request.kt`
- `app/src/main/java/io/legado/app/lib/permission/RequestManager.kt`
- `app/src/main/java/io/legado/app/lib/permission/RequestPlugins.kt`
- `app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt`
- `app/src/main/java/io/legado/app/lib/aliyun/ALiYun.kt`
- `app/src/main/java/io/legado/app/lib/cronet/AbsCallBack.kt`
- `app/src/main/java/io/legado/app/lib/cronet/BodyUploadProvider.kt`
- `app/src/main/java/io/legado/app/lib/cronet/CallbackResult.kt`
- `app/src/main/java/io/legado/app/lib/cronet/CallbackStep.kt`
- `app/src/main/java/io/legado/app/lib/cronet/CronetCoroutineInterceptor.kt`
- `app/src/main/java/io/legado/app/lib/cronet/CronetHelper.kt`
- `app/src/main/java/io/legado/app/lib/cronet/CronetInterceptor.kt`
- `app/src/main/java/io/legado/app/lib/cronet/CronetLoader.kt`
- `app/src/main/java/io/legado/app/lib/cronet/LargeBodyUploadProvider.kt`
- `app/src/main/java/io/legado/app/lib/cronet/NewCallBack.kt`
- `app/src/main/java/io/legado/app/lib/cronet/OldCallback.kt`
- `app/src/main/java/io/legado/app/lib/dialogs/AlertBuilder.kt`
- `app/src/main/java/io/legado/app/lib/dialogs/AndroidAlertBuilder.kt`
- `app/src/main/java/io/legado/app/lib/dialogs/AndroidDialogs.kt`
- `app/src/main/java/io/legado/app/lib/dialogs/AndroidSelectors.kt`
- `app/src/main/java/io/legado/app/lib/dialogs/SelectItem.kt`
- `app/src/main/java/io/legado/app/lib/icu4j/CharsetDetector.java`

### u08 (sampled, 30)

- `app/src/main/java/io/legado/app/model/login/BaseSourceLoginV2.kt`
- `app/src/main/java/io/legado/app/model/login/LoginUiV2.kt`
- `app/src/main/java/io/legado/app/service/AudioPlayService.kt`
- `app/src/main/java/io/legado/app/service/AutoTaskBatchPolicy.kt`
- `app/src/main/java/io/legado/app/service/AutoTaskBatchRunner.kt`
- `app/src/main/java/io/legado/app/service/AutoTaskBatchTrace.kt`
- `app/src/main/java/io/legado/app/service/AutoTaskContinuationPolicy.kt`
- `app/src/main/java/io/legado/app/service/AutoTaskContinuationStore.kt`
- `app/src/main/java/io/legado/app/service/AutoTaskDiagnosticJournal.kt`
- `app/src/main/java/io/legado/app/service/AutoTaskDiagnostics.kt`
- `app/src/main/java/io/legado/app/service/AutoTaskExecutionGuard.kt`
- `app/src/main/java/io/legado/app/service/AutoTaskProcessDiagnostics.kt`
- `app/src/main/java/io/legado/app/model/AutoTaskProtocol.kt`
- `app/src/main/java/io/legado/app/model/AutoTaskRule.kt`
- `app/src/main/java/io/legado/app/model/blockrule/BlockRule.kt`
- `app/src/main/java/io/legado/app/model/blockrule/BlockRuleGroupStore.kt`
- `app/src/main/java/io/legado/app/model/blockrule/BlockRuleStore.kt`
- `app/src/main/java/io/legado/app/model/BookCover.kt`
- `app/src/main/java/io/legado/app/model/CacheBook.kt`
- `app/src/main/java/io/legado/app/model/CheckSource.kt`
- `app/src/main/java/io/legado/app/model/CheckSourceResultEvent.kt`
- `app/src/main/java/io/legado/app/model/Debug.kt`
- `app/src/main/java/io/legado/app/model/debug/DataFlowRecord.kt`
- `app/src/main/java/io/legado/app/model/debug/DebugCategory.kt`
- `app/src/main/java/io/legado/app/model/debug/DebugEvent.kt`
- `app/src/main/java/io/legado/app/model/debug/DebugLevel.kt`
- `app/src/main/java/io/legado/app/model/debug/DebugLogScope.kt`
- `app/src/main/java/io/legado/app/model/debug/DebugLogUtils.kt`
- `app/src/main/java/io/legado/app/model/debug/FlowLogItem.kt`
- `app/src/main/java/io/legado/app/model/debug/FlowStage.kt`

### u09 (sampled, 30)

- `app/src/main/java/io/legado/app/service/TTSReadAloudService.kt`
- `app/src/main/java/io/legado/app/service/VideoPlayService.kt`
- `app/src/main/java/io/legado/app/service/WebService.kt`
- `app/src/main/java/io/legado/app/service/WebTileService.kt`
- `app/src/main/java/io/legado/app/ui/blockrule/BlockRuleConfigDialog.kt`
- `app/src/main/java/io/legado/app/ui/book/info/BookInfoActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/info/BookInfoViewModel.kt`
- `app/src/main/java/io/legado/app/ui/book/cache/CacheActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowItems.kt`
- `app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowController.kt`
- `app/src/main/java/io/legado/app/ui/book/changesource/ChangeBookSourceViewModel.kt`
- `app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowListContent.kt`
- `app/src/main/java/io/legado/app/ui/about/AboutActivity.kt`
- `app/src/main/java/io/legado/app/ui/about/AboutFragment.kt`
- `app/src/main/java/io/legado/app/ui/about/AppLogDialog.kt`
- `app/src/main/java/io/legado/app/ui/about/CrashLogsDialog.kt`
- `app/src/main/java/io/legado/app/ui/about/UpdateDialog.kt`
- `app/src/main/java/io/legado/app/ui/association/AddToBookshelfDialog.kt`
- `app/src/main/java/io/legado/app/ui/association/BaseAssociationViewModel.kt`
- `app/src/main/java/io/legado/app/ui/association/BookSourceImportReader.kt`
- `app/src/main/java/io/legado/app/ui/association/FileAssociationActivity.kt`
- `app/src/main/java/io/legado/app/ui/association/FileAssociationViewModel.kt`
- `app/src/main/java/io/legado/app/ui/association/ImportBookSourceDialog.kt`
- `app/src/main/java/io/legado/app/ui/association/ImportBookSourceViewModel.kt`
- `app/src/main/java/io/legado/app/ui/association/ImportDictRuleDialog.kt`
- `app/src/main/java/io/legado/app/ui/association/ImportDictRuleViewModel.kt`
- `app/src/main/java/io/legado/app/ui/association/ImportHttpTtsDialog.kt`
- `app/src/main/java/io/legado/app/ui/association/ImportHttpTtsViewModel.kt`
- `app/src/main/java/io/legado/app/ui/association/ImportReplaceRuleDialog.kt`
- `app/src/main/java/io/legado/app/ui/association/ImportReplaceRuleViewModel.kt`

### u10 (sampled, 30)

- `app/src/main/java/io/legado/app/ui/book/read/page/api/DataSource.kt`
- `app/src/main/java/io/legado/app/ui/book/read/page/api/PageFactory.kt`
- `app/src/main/java/io/legado/app/ui/book/read/page/provider/TextChapterLayout.kt`
- `app/src/main/java/io/legado/app/ui/book/read/config/highlight/HighlightRuleEditDialog.kt`
- `app/src/main/java/io/legado/app/ui/book/read/page/entities/TextLine.kt`
- `app/src/main/java/io/legado/app/ui/book/read/page/ContentTextView.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/ReadMangaActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/read/page/ReadView.kt`
- `app/src/main/java/io/legado/app/ui/book/read/config/highlight/HighlightRuleConfigDialog.kt`
- `app/src/main/java/io/legado/app/ui/book/read/page/delegate/SimulationPageDelegate.kt`
- `app/src/main/java/io/legado/app/ui/book/read/config/ReadAloudActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/read/page/provider/ChapterProvider.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/entities/MangaChapter.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/entities/MangaContent.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/entities/MangaPage.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/entities/ReaderLoading.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/ReadMangaViewModel.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/recyclerview/GestureDetectorWithLongTap.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/recyclerview/MangaAdapter.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/recyclerview/MangaLayoutManager.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/recyclerview/MangaVH.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/recyclerview/ScrollTimer.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/recyclerview/WebtoonFrame.kt`
- `app/src/main/java/io/legado/app/ui/book/manga/recyclerview/WebtoonRecyclerView.kt`
- `app/src/main/java/io/legado/app/ui/book/read/BaseReadBookActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/read/config/AutoReadDialog.kt`
- `app/src/main/java/io/legado/app/ui/book/read/config/BgAdapter.kt`
- `app/src/main/java/io/legado/app/ui/book/read/config/BgTextConfigDialog.kt`
- `app/src/main/java/io/legado/app/ui/book/read/config/ChineseConverter.kt`
- `app/src/main/java/io/legado/app/ui/book/read/config/ClickActionConfigDialog.kt`

### u11 (sampled, 30)

- `app/src/main/java/io/legado/app/ui/book/read/ReadBookActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordScreen.kt`
- `app/src/main/java/io/legado/app/ui/book/source/check/CheckSourceScreen.kt`
- `app/src/main/java/io/legado/app/ui/book/source/edit/BookSourceEditActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/read/ShareNoteImageRenderer.kt`
- `app/src/main/java/io/legado/app/ui/code/CodeEditActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/storage/CacheManageViewModel.kt`
- `app/src/main/java/io/legado/app/ui/book/search/SearchActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/source/manage/BookSourceActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/read/ShareNotePreviewOverlay.kt`
- `app/src/main/java/io/legado/app/ui/book/read/ReadMenu.kt`
- `app/src/main/java/io/legado/app/ui/book/read/ReadBookViewModel.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewIdentity.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewList.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewLoadRow.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewMedia.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewPreview.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphAudioPlayer.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewActivity.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewDialogFragment.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewGallery.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewItemAccumulator.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewListEntries.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewPresentation.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewPullDismiss.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewRoute.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewScreen.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewSettingsMenu.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewSwipeDismiss.kt`
- `app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewUiState.kt`

### u12 (sampled, 30)

- `app/src/main/java/io/legado/app/ui/debuglog/components/FlowLogDetailDialog.kt`
- `app/src/main/java/io/legado/app/ui/debuglog/components/EntityDisplay.kt`
- `app/src/main/java/io/legado/app/ui/debug/RegexTestScreen.kt`
- `app/src/main/java/io/legado/app/ui/config/covergallery/CoverGalleryScreen.kt`
- `app/src/main/java/io/legado/app/ui/debug/HttpDebugScreen.kt`
- `app/src/main/java/io/legado/app/ui/debuglog/viewmodel/DebugLogViewModel.kt`
- `app/src/main/java/io/legado/app/ui/debuglog/DebugLogScreen.kt`
- `app/src/main/java/io/legado/app/ui/debug/PingTestScreen.kt`
- `app/src/main/java/io/legado/app/ui/debug/CurlTestScreen.kt`
- `app/src/main/java/io/legado/app/ui/debuglog/components/RssExecutionStatus.kt`
- `app/src/main/java/io/legado/app/ui/config/theme/legacy/ThemeConfigFragment.kt`
- `app/src/main/java/io/legado/app/ui/debuglog/components/DebugLogDetailDialog.kt`
- `app/src/main/java/io/legado/app/ui/config/bubble/components/BubbleEditDialog.kt`
- `app/src/main/java/io/legado/app/ui/config/bubble/components/BubblePreview.kt`
- `app/src/main/java/io/legado/app/ui/config/bubble/components/LegacyBubbleTemplateDialog.kt`
- `app/src/main/java/io/legado/app/ui/config/bubble/NativeReviewCardSettings.kt`
- `app/src/main/java/io/legado/app/ui/config/CheckSourceConfig.kt`
- `app/src/main/java/io/legado/app/ui/config/ConfigActivity.kt`
- `app/src/main/java/io/legado/app/ui/config/ConfigTag.kt`
- `app/src/main/java/io/legado/app/ui/config/ConfigViewModel.kt`
- `app/src/main/java/io/legado/app/ui/config/CoverConfigFragment.kt`
- `app/src/main/java/io/legado/app/ui/config/covergallery/CoverGalleryActivity.kt`
- `app/src/main/java/io/legado/app/ui/config/covergallery/CoverGalleryViewModel.kt`
- `app/src/main/java/io/legado/app/ui/config/coverhtml/CoverHtmlActivity.kt`
- `app/src/main/java/io/legado/app/ui/config/coverhtml/CoverHtmlCodeScreen.kt`
- `app/src/main/java/io/legado/app/ui/config/coverhtml/CoverHtmlTemplateListScreen.kt`
- `app/src/main/java/io/legado/app/ui/config/CoverRuleConfigDialog.kt`
- `app/src/main/java/io/legado/app/ui/config/navigationbar/components/NavigationBarEditDialog.kt`
- `app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageActivity.kt`
- `app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageScreen.kt`
