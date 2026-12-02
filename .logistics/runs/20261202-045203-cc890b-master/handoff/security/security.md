# 安全审查报告

本轮针对全项目 scope 中的 1977 个文件、390355 行、12 个单元进行静态安全审查。实际逐单元打开了360个文件的片段（每单元30个），包含全部144个核心文件；另对 Provider、HTTP/WebSocket、TLS、ZIP 导入、脚本权限和浏览器输出做定向调用链检查。所有单元均标为 sampled：低风险 UI 有些只读短片段，不代表对全部文件逐行审计。完整路径清单见 JSON 的 units。

结论为 partial，确认5项问题，2项高严重度、3项中严重度。供应链只核查构建和工作流配置，scope 未纳入依赖锁文件，**依赖版本未能核实**，不能把供应链0条理解为已确认干净。未执行Gradle、设备攻击或线上验证。

## 风险判断与修复顺序

首先收紧跨应用 Provider 和登录 TLS 边界，避免普通第三方应用和恶意网络接触用户数据；随后修复 ZIP 的真实目录边界，防止导入包越界写文件；再完成局域网服务的认证默认值迁移。发布签名材料需要核对实际分发 APK 的指纹后制定迁移计划，不能仅删除文件而导致现有用户无法升级。

签名文件的 Git 跟踪状态查询被自动安全策略以敏感 keystore 规则拦截；未重试或换工具读取 keystore，也未解锁私钥。相关发现仅基于已读构建逻辑和先前文件枚举，线上证书和私钥有效性仍待核实。

## 发现（按严重度排序）

- [high] [u01] [plan] SEC-01 — 手机上其他应用无需授权就能读取阅读数据并修改或删除书源。
  详细问题：导出的ReaderProvider没有权限保护和调用者校验，可直接读写书架、书源及阅读内容
  位置：app/src/main/java/io/legado/app/api/ReaderProvider.kt:78 · 证据：app/src/main/AndroidManifest.xml:740-745声明ReaderProvider enabled=true、exported=true，未设置android:permission/readPermission/writePermission。ReaderProvider.kt:60-68的delete直接调用BookSourceController.deleteSources(selection)；78-103的insert按URI直接调用saveSource/saveBook/saveBookProgress；114-137的query直接返回sources、bookshelf和getBookContent，没有Binder UID或checkCallingPermission检查。BookSourceController.kt:24-33将外部json转成BookSource后直接appDb.bookSourceDao.insert。触发：普通第三方Android应用通过ContentResolver.query(content://<applicationId>.readerProvider/bookSources/query)读取，或向bookSource/insert插入含json的ContentValues，再向bookSources/delete传递JSON列表；无需启用Web服务或取得Web token。现有ReaderProviderRoutingTest仅验证本应用路由，不构成跨UID授权检查。
  影响：任意同设备应用可导出书架、来源配置及缓存正文，篡改阅读进度或删除书源；书源可包含后续会执行的脚本，因此还能植入不受用户确认的规则。这里未声称已在设备复现代码执行。 · 修复：给跨应用接口建立明确的授权边界，并兼容已授权集成。

- [high] [u02] [plan] SEC-02 — 书源登录页遇到伪造证书仍继续打开，网络攻击者可冒充网站窃取登录信息。
  详细问题：WebView登录和多处内置浏览器无条件proceed，证书失效时仍接受远端页面
  位置：app/src/main/java/io/legado/app/ui/login/WebViewLoginFragment.kt:184 · 证据：WebViewLoginFragment.kt:199-202通过source.loginUrl构造absoluteUrl并currentWebView.loadUrl(absoluteUrl, viewModel.headerMap)，125-149的客户端在页面开始/结束时将CookieManager.getCookie(url)写入CookieStore；179-184的onReceivedSslError无条件handler?.proceed()，不检查error或AppConfig.unsafeSsl。相同放行见ui/widget/dialog/BottomWebViewDialog.kt:854-860、ui/rss/read/ReadRssActivity.kt:1097-1103、ui/browser/WebViewActivity.kt:650-656、help/http/BackstageWebView.kt:223-228。触发：用户在不可信Wi-Fi经书源登录入口访问HTTPS站点，链路攻击者提供不受信任证书并替换登录页面；SSL错误回调直接继续加载。证据为可达代码分支，未做真实设备MITM实验。
  影响：HTTPS登录页无法保证服务端真实性，密码、提交表单和会话Cookie可能被链路攻击者获取或替换；敏感登录流没有额外用户同意步骤。 · 修复：所有敏感WebView默认取消证书错误，统一管理必要的例外。

- [medium] [u05] [plan] SEC-03 — 首次启用Web服务而未另开认证时，同网络的人可以下载备份和改动书源。
  详细问题：局域网HTTP和WebSocket管理服务默认关闭鉴权，敏感接口直接开放
  位置：app/src/main/java/io/legado/app/help/config/AppConfig.kt:765 · 证据：AppConfig.kt:764-767的webServiceAuthEnabled读取默认false；HttpServer.kt:27为NanoHTTPD(port)，45-46在认证关闭时直接return null；117-131暴露保存/删除书源、书籍和规则等操作，148-150直接返回BackupController.backup()。WebSocketServer.kt:9、13-20同样仅在开关为true时检查token；BookSourceDebugWebSocket.kt:46-66接受tag/key并Debug.startDebug。触发条件：用户启动WebService，未主动打开认证开关，攻击者可访问手机服务端口；GET /backup或POST /saveBookSource不需token。依赖局域网连通和服务启用，未声称所有安装默认都在监听。
  影响：启用远程控制功能的用户可能在未理解认证默认值时把备份、书源和写操作暴露给同网设备；恶意网页也可利用反射Origin的CORS扩大攻击面，但未实测浏览器私网访问策略。 · 修复：启用网络服务前默认要求配对认证，并显式处理旧用户迁移。

- [medium] [u05] [plan] SEC-04 — 默认发布构建使用仓库中自带的签名文件和公开口令，取得仓库的人也可生成同签名安装包。
  详细问题：Release签名配置自动回退到随仓库提供的keystore及明文口令
  位置：app/build.gradle:81 · 证据：app/build.gradle:81-85将bundledReleaseStoreFile设为.github/workflows/legado.jks，未传RELEASE_STORE_FILE时回退到该文件，并为alias/password设置仓库内明文默认值；166-168在文件存在时release直接signingConfig = signingConfigs.myConfig。文件枚举确认.github/workflows/legado.jks存在。.github/workflows/release.yml:85-88直接执行assemble${product}Release，所读发布步骤没有传独立签名参数。触发：克隆含该keystore的仓库，在未指定私有RELEASE_*参数时构建发布包，发布签名使用共享材料。尚未解锁keystore或对线上APK比对证书，因此不宣称线上用户已能被覆盖安装。
  影响：默认本地/工作流发布产物的签名身份可能由所有仓库持有者共享；如果实际分发包也使用该身份，攻击者可签署伪造更新。实际线上证书和keystore私钥有效性需进一步核验。 · 修复：Release必须显式使用受保护签名材料，梳理既有分发证书迁移。

- [medium] [u04] [direct] SEC-05 — 导入恶意压缩包时，特定相邻目录名可能绕过目录边界检查并写出目标目录。
  详细问题：ZIP解压使用字符串startsWith判断规范路径，目录名前缀相同即可绕过边界
  位置：app/src/main/java/io/legado/app/utils/compress/ZipUtils.kt:252 · 证据：ZipUtils.kt:249-253把entry.name拼接到dir后取canonicalPath，再用entryFile.canonicalPath.startsWith(dir.canonicalPath)判断；没有追加文件分隔符或使用Path.startsWith。若dir为/files/backup、entry为../backup2/payload，则规范路径为/files/backup2/payload，字符串仍以/files/backup开头而被接受。Restore.kt:163-183把用户选择或共享的备份复制到Backup.zipFilePath后调用ZipUtils.unZipToPath(zipFile, Backup.backupPath)；AppearanceKitImporter.kt:182、223、271、332和多个主题/模板导入器也把可导入ZIP解压到应用目录。触发：攻击者提供含有相邻目录前缀路径的ZIP并诱导用户导入；未执行设备写入复现。
  影响：恶意导入包可能覆盖备份目录旁边的应用配置或资源，造成配置篡改、数据破坏或后续加载非预期文件；具体可写目标取决于设备目录布局和导入入口。 · 修复：按真正的路径组件边界校验ZIP条目，并限制导入文件类型与总量。

## 区域结论

- auth：1条，已发现Web服务默认关闭认证；其余入口未确认独立认证绕过。
- authz：1条，已发现导出的ReaderProvider无权限保护。
- browser：1条，已发现多个WebView无条件接受SSL错误。
- uploads：1条，已发现ZIP路径边界检查可被相邻目录前缀绕过。
- secrets：1条，发布构建回退到仓库keystore和明文默认口令。
- injection、crypto、exposure、business-logic：已查未发现满足证据标准的新安全问题。
- supply-chain：未发现可确证问题，但依赖锁文件不在scope，依赖版本未能核实。

## 覆盖与未验证说明

每个单元均为 sampled、filesRead=30；核心文件已纳入各自列表。抽样不能替代1977个文件逐行审计。`gradle test` 与 `./gradlew test` 均为 not-run，原因是本轮只读静态安全审查，未启动构建；需由主编统一决定测试。

## 跨专家转交

无；纯功能逻辑、可靠性和可维护性问题未列入本安全报告。

## 单元覆盖

### u01 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/build.gradle
- app/src/androidTest/java/io/legado/app/api/controller/ReplaceRuleControllerTest.kt
- app/src/androidTest/java/io/legado/app/api/ReaderProviderRoutingTest.kt
- app/src/main/java/io/legado/app/api/controller/BackupController.kt
- app/src/main/java/io/legado/app/api/controller/BookController.kt
- app/src/main/java/io/legado/app/api/controller/BookSourceController.kt
- app/src/main/java/io/legado/app/api/controller/ParagraphReviewController.kt
- app/src/main/java/io/legado/app/api/controller/ReplaceRuleController.kt
- app/src/main/java/io/legado/app/api/controller/ReviewCardSettingsController.kt
- app/src/main/java/io/legado/app/api/controller/RssSourceController.kt
- app/src/main/java/io/legado/app/api/ReaderProvider.kt
- app/src/main/java/io/legado/app/api/ReturnData.kt
- app/src/androidTest/java/io/legado/app/AndroidJsTest.kt
- app/src/androidTest/java/io/legado/app/data/dao/AudioProgressDaoTest.kt
- app/src/androidTest/java/io/legado/app/data/dao/BookmarkSearchTest.kt
- app/src/androidTest/java/io/legado/app/help/config/ApplicationThemeComponentsAndroidRoundTripTest.kt
- app/src/androidTest/java/io/legado/app/help/ScriptPermissionRuntimeTest.kt
- app/src/androidTest/java/io/legado/app/HttpTest.kt
- app/src/androidTest/java/io/legado/app/HttpTtsTest.kt
- app/src/androidTest/java/io/legado/app/MigrationTest.kt
- app/src/androidTest/java/io/legado/app/model/NativeReviewAvatarCacheAndroidTest.kt
- app/src/androidTest/java/io/legado/app/model/NativeReviewCardHtmlLayoutTest.kt
- app/src/androidTest/java/io/legado/app/model/NativeReviewCardRendererTest.kt
- app/src/androidTest/java/io/legado/app/model/NativeReviewCardTypographyRendererTest.kt
- app/src/androidTest/java/io/legado/app/model/ParagraphBubbleTemplateAndroidTest.kt
- app/src/androidTest/java/io/legado/app/ui/book/bookmark/BookmarkHeaderTouchListenerTest.kt
- app/src/androidTest/java/io/legado/app/ui/book/read/ContentEditDialogAndroidTest.kt
- app/src/androidTest/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewAvatarAndroidTest.kt
- app/src/androidTest/java/io/legado/app/ui/config/bubble/BubbleManageUiAndroidTest.kt
- app/src/androidTest/java/io/legado/app/ui/config/review/NativeReviewCardPreviewViewTest.kt

### u02 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/src/main/java/io/legado/app/ui/source/BaseContentSearchDialog.kt
- app/src/main/java/io/legado/app/ui/widget/image/PhotoView.kt
- app/src/main/java/io/legado/app/ui/rss/read/ReadRssActivity.kt
- app/src/main/java/io/legado/app/ui/upload/DirectLinkUploadScreen.kt
- app/src/main/java/io/legado/app/ui/video/VideoPlayerActivity.kt
- app/src/main/java/io/legado/app/ui/widget/recycler/DragSelectTouchHelper.kt
- app/src/main/java/io/legado/app/ui/urlRecord/UrlRecordScreen.kt
- app/src/main/java/io/legado/app/ui/widget/dialog/BottomWebViewDialog.kt
- app/src/main/java/io/legado/app/ui/rss/source/edit/RssSourceEditActivity.kt
- app/src/main/java/io/legado/app/utils/ACache.kt
- app/src/main/java/io/legado/app/ui/video/player/VideoPlayer.kt
- app/src/main/java/io/legado/app/ui/widget/dialog/TextDialog.kt
- app/src/main/java/io/legado/app/ui/qrcode/QrCodeFragment.kt
- app/src/main/java/io/legado/app/ui/qrcode/QrCodeResult.kt
- app/src/main/java/io/legado/app/ui/qrcode/ScanResultCallback.kt
- app/src/main/java/io/legado/app/ui/replace/edit/ReplaceEditActivity.kt
- app/src/main/java/io/legado/app/ui/replace/edit/ReplaceEditViewModel.kt
- app/src/main/java/io/legado/app/ui/replace/GroupManageDialog.kt
- app/src/main/java/io/legado/app/ui/replace/ReplaceRuleActivity.kt
- app/src/main/java/io/legado/app/ui/replace/ReplaceRuleAdapter.kt
- app/src/main/java/io/legado/app/ui/replace/ReplaceRuleContentSearchDialog.kt
- app/src/main/java/io/legado/app/ui/replace/ReplaceRuleContentSearchViewModel.kt
- app/src/main/java/io/legado/app/ui/replace/ReplaceRuleViewModel.kt
- app/src/main/java/io/legado/app/ui/rss/article/BaseRssArticlesAdapter.kt
- app/src/main/java/io/legado/app/ui/rss/article/ReadRecordDialog.kt
- app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter.kt
- app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter1.kt
- app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter2.kt
- app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter3.kt
- app/src/main/java/io/legado/app/ui/rss/article/RssArticlesAdapter4.kt

### u03 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/src/test/java/io/legado/app/api/controller/ParagraphReviewControllerTest.kt
- app/src/test/java/io/legado/app/api/controller/ReviewCardSettingsControllerTest.kt
- app/src/test/java/io/legado/app/lib/permission/RequestCleanupTest.kt
- app/src/test/java/io/legado/app/model/login/LoginUiV2Test.kt
- app/src/test/java/io/legado/app/service/AudioPlayPauseRegressionTest.kt
- app/src/test/java/io/legado/app/service/AutoTaskBatchPolicyTest.kt
- app/src/test/java/io/legado/app/service/AutoTaskBatchRunnerTest.kt
- app/src/test/java/io/legado/app/service/AutoTaskBatchTraceTest.kt
- app/src/test/java/io/legado/app/service/AutoTaskContinuationPolicyTest.kt
- app/src/test/java/io/legado/app/service/AutoTaskReceiverDeadlineTest.kt
- app/src/test/java/io/legado/app/service/DownloadPollingPolicyTest.kt
- app/src/test/java/io/legado/app/service/DownloadProgressTest.kt
- app/src/main/java/io/legado/app/utils/AsyncFileHandler.kt
- app/src/main/java/io/legado/app/utils/BitmapUtils.kt
- app/src/main/java/io/legado/app/utils/BookChapterExtensions.kt
- app/src/main/java/io/legado/app/utils/ByteArrayExtensions.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/BaseCanvasRecorder.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorder.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderApi23Impl.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderApi29Impl.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderExtensions.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderFactory.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderImpl.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/CanvasRecorderLocked.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/pools/CanvasPool.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/pools/PicturePool.kt
- app/src/main/java/io/legado/app/utils/canvasrecorder/pools/RenderNodePool.kt
- app/src/main/java/io/legado/app/utils/ChineseUtils.kt
- app/src/main/java/io/legado/app/utils/CollectionExtensions.kt
- app/src/main/java/io/legado/app/utils/ColorUtils.kt

### u04 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/src/main/java/io/legado/app/data/entities/Server.kt
- app/src/main/java/io/legado/app/help/crypto/AsymmetricCrypto.kt
- app/src/main/java/io/legado/app/help/crypto/Sign.kt
- app/src/main/java/io/legado/app/help/crypto/SymmetricCryptoAndroid.kt
- app/src/main/java/io/legado/app/help/http/api/CookieManagerInterface.kt
- app/src/main/java/io/legado/app/help/storage/Restore.kt
- app/src/main/java/io/legado/app/help/config/AppConfig.kt
- app/src/main/java/io/legado/app/help/storage/Backup.kt
- app/src/main/java/io/legado/app/help/JsExtensions.kt
- app/src/main/java/io/legado/app/help/http/ObsoleteUrlFactory.kt
- app/src/main/java/io/legado/app/help/config/ApplicationThemeManager.kt
- app/src/main/java/io/legado/app/help/config/ReadBookConfig.kt
- app/src/main/java/io/legado/app/data/entities/HomepageCustomSet.kt
- app/src/main/java/io/legado/app/data/entities/HomepageModule.kt
- app/src/main/java/io/legado/app/data/entities/HttpTTS.kt
- app/src/main/java/io/legado/app/data/entities/KeyboardAssist.kt
- app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecord.kt
- app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordDetail.kt
- app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordSession.kt
- app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordSessionDisplay.kt
- app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordTimelineDay.kt
- app/src/main/java/io/legado/app/data/entities/ReadRecordShow.kt
- app/src/main/java/io/legado/app/data/entities/ReplaceBook.kt
- app/src/main/java/io/legado/app/data/entities/ReplaceRule.kt
- app/src/main/java/io/legado/app/data/entities/RssArticle.kt
- app/src/main/java/io/legado/app/data/entities/RssReadRecord.kt
- app/src/main/java/io/legado/app/data/entities/RssSource.kt
- app/src/main/java/io/legado/app/data/entities/RssSourceLite.kt
- app/src/main/java/io/legado/app/data/entities/RssStar.kt
- app/src/main/java/io/legado/app/data/entities/rule/BookInfoRule.kt

### u05 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- .claude/settings.json
- .claude/settings.local.json
- .github/ISSUE_TEMPLATE/config.yml
- build.gradle
- modules/web/index.html
- modules/web/package.json
- modules/web/src/api/api.ts
- modules/web/src/api/auth.ts
- modules/web/src/api/axios.ts
- modules/web/src/api/index.ts
- modules/web/src/App.vue
- modules/web/src/main.ts
- .androidpe/data/data-model.xml
- .androidpe/editor/opened_files.xml
- .claude/skills/diagnosing-bugs/scripts/hitl-loop.template.sh
- .commitlintrc.js
- .github/dependabot.yml
- .github/ISSUE_TEMPLATE/01-bugReport.yml
- .github/ISSUE_TEMPLATE/02-featureRequest.yml
- .github/scripts/cronet.sh
- .github/scripts/lzy_web.py
- .github/scripts/release-notes.mjs
- .github/scripts/tg_bot.py
- .github/workflows/build-onlyDebug.yaml
- .github/workflows/cronet.yml
- .github/workflows/lint.yaml
- .github/workflows/release.yml
- .github/workflows/stale.yml
- .github/workflows/sync-upstream.yml
- .github/workflows/test.yml

### u06 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- modules/book/build.gradle
- modules/rhino/build.gradle
- modules/book/src/main/java/me/ag2s/epublib/domain/Relator.java
- modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XMLObjectImpl.java
- modules/book/src/main/java/me/ag2s/epublib/util/IOUtil.java
- modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XmlNode.java
- modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XMLList.java
- modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XML.java
- modules/book/src/main/java/me/ag2s/epublib/util/commons/io/XmlStreamReader.java
- modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XMLLibImpl.java
- modules/rhino/src/main/java/org/htmlunit/corejs/javascript/xmlimpl/XmlProcessor.java
- modules/book/src/main/java/me/ag2s/epublib/epub/PackageDocumentReader.java
- modules/book/src/main/java/me/ag2s/base/PfdHelper.java
- modules/book/src/main/java/me/ag2s/base/ThrowableUtils.java
- modules/book/src/main/java/me/ag2s/epublib/browsersupport/NavigationEvent.java
- modules/book/src/main/java/me/ag2s/epublib/browsersupport/NavigationEventListener.java
- modules/book/src/main/java/me/ag2s/epublib/browsersupport/NavigationHistory.java
- modules/book/src/main/java/me/ag2s/epublib/browsersupport/Navigator.java
- modules/book/src/main/java/me/ag2s/epublib/browsersupport/package-info.java
- modules/book/src/main/java/me/ag2s/epublib/Constants.java
- modules/book/src/main/java/me/ag2s/epublib/domain/Author.java
- modules/book/src/main/java/me/ag2s/epublib/domain/Date.java
- modules/book/src/main/java/me/ag2s/epublib/domain/EpubBook.java
- modules/book/src/main/java/me/ag2s/epublib/domain/EpubResourceProvider.java
- modules/book/src/main/java/me/ag2s/epublib/domain/FileResourceProvider.java
- modules/book/src/main/java/me/ag2s/epublib/domain/Guide.java
- modules/book/src/main/java/me/ag2s/epublib/domain/GuideReference.java
- modules/book/src/main/java/me/ag2s/epublib/domain/Identifier.java
- modules/book/src/main/java/me/ag2s/epublib/domain/LazyResource.java
- modules/book/src/main/java/me/ag2s/epublib/domain/LazyResourceProvider.java

### u07 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/src/main/java/io/legado/app/lib/permission/OnErrorCallback.kt
- app/src/main/java/io/legado/app/lib/permission/OnPermissionsDeniedCallback.kt
- app/src/main/java/io/legado/app/lib/permission/OnPermissionsGrantedCallback.kt
- app/src/main/java/io/legado/app/lib/permission/OnPermissionsResultCallback.kt
- app/src/main/java/io/legado/app/lib/permission/OnRequestPermissionsResultCallback.kt
- app/src/main/java/io/legado/app/lib/permission/PermissionActivity.kt
- app/src/main/java/io/legado/app/lib/permission/Permissions.kt
- app/src/main/java/io/legado/app/lib/permission/PermissionsCompat.kt
- app/src/main/java/io/legado/app/lib/permission/Request.kt
- app/src/main/java/io/legado/app/lib/permission/RequestManager.kt
- app/src/main/java/io/legado/app/lib/permission/RequestPlugins.kt
- app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt
- app/src/main/java/io/legado/app/lib/aliyun/ALiYun.kt
- app/src/main/java/io/legado/app/lib/cronet/AbsCallBack.kt
- app/src/main/java/io/legado/app/lib/cronet/BodyUploadProvider.kt
- app/src/main/java/io/legado/app/lib/cronet/CallbackResult.kt
- app/src/main/java/io/legado/app/lib/cronet/CallbackStep.kt
- app/src/main/java/io/legado/app/lib/cronet/CronetCoroutineInterceptor.kt
- app/src/main/java/io/legado/app/lib/cronet/CronetHelper.kt
- app/src/main/java/io/legado/app/lib/cronet/CronetInterceptor.kt
- app/src/main/java/io/legado/app/lib/cronet/CronetLoader.kt
- app/src/main/java/io/legado/app/lib/cronet/LargeBodyUploadProvider.kt
- app/src/main/java/io/legado/app/lib/cronet/NewCallBack.kt
- app/src/main/java/io/legado/app/lib/cronet/OldCallback.kt
- app/src/main/java/io/legado/app/lib/dialogs/AlertBuilder.kt
- app/src/main/java/io/legado/app/lib/dialogs/AndroidAlertBuilder.kt
- app/src/main/java/io/legado/app/lib/dialogs/AndroidDialogs.kt
- app/src/main/java/io/legado/app/lib/dialogs/AndroidSelectors.kt
- app/src/main/java/io/legado/app/lib/dialogs/SelectItem.kt
- app/src/main/java/io/legado/app/lib/icu4j/CharsetDetector.java

### u08 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/src/main/java/io/legado/app/model/login/BaseSourceLoginV2.kt
- app/src/main/java/io/legado/app/model/login/LoginUiV2.kt
- app/src/main/java/io/legado/app/service/AudioPlayService.kt
- app/src/main/java/io/legado/app/service/AutoTaskBatchPolicy.kt
- app/src/main/java/io/legado/app/service/AutoTaskBatchRunner.kt
- app/src/main/java/io/legado/app/service/AutoTaskBatchTrace.kt
- app/src/main/java/io/legado/app/service/AutoTaskContinuationPolicy.kt
- app/src/main/java/io/legado/app/service/AutoTaskContinuationStore.kt
- app/src/main/java/io/legado/app/service/AutoTaskDiagnosticJournal.kt
- app/src/main/java/io/legado/app/service/AutoTaskDiagnostics.kt
- app/src/main/java/io/legado/app/service/AutoTaskExecutionGuard.kt
- app/src/main/java/io/legado/app/service/AutoTaskProcessDiagnostics.kt
- app/src/main/java/io/legado/app/model/AutoTaskProtocol.kt
- app/src/main/java/io/legado/app/model/AutoTaskRule.kt
- app/src/main/java/io/legado/app/model/blockrule/BlockRule.kt
- app/src/main/java/io/legado/app/model/blockrule/BlockRuleGroupStore.kt
- app/src/main/java/io/legado/app/model/blockrule/BlockRuleStore.kt
- app/src/main/java/io/legado/app/model/BookCover.kt
- app/src/main/java/io/legado/app/model/CacheBook.kt
- app/src/main/java/io/legado/app/model/CheckSource.kt
- app/src/main/java/io/legado/app/model/CheckSourceResultEvent.kt
- app/src/main/java/io/legado/app/model/Debug.kt
- app/src/main/java/io/legado/app/model/debug/DataFlowRecord.kt
- app/src/main/java/io/legado/app/model/debug/DebugCategory.kt
- app/src/main/java/io/legado/app/model/debug/DebugEvent.kt
- app/src/main/java/io/legado/app/model/debug/DebugLevel.kt
- app/src/main/java/io/legado/app/model/debug/DebugLogScope.kt
- app/src/main/java/io/legado/app/model/debug/DebugLogUtils.kt
- app/src/main/java/io/legado/app/model/debug/FlowLogItem.kt
- app/src/main/java/io/legado/app/model/debug/FlowStage.kt

### u09 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/src/main/java/io/legado/app/service/TTSReadAloudService.kt
- app/src/main/java/io/legado/app/service/VideoPlayService.kt
- app/src/main/java/io/legado/app/service/WebService.kt
- app/src/main/java/io/legado/app/service/WebTileService.kt
- app/src/main/java/io/legado/app/ui/blockrule/BlockRuleConfigDialog.kt
- app/src/main/java/io/legado/app/ui/book/info/BookInfoActivity.kt
- app/src/main/java/io/legado/app/ui/book/info/BookInfoViewModel.kt
- app/src/main/java/io/legado/app/ui/book/cache/CacheActivity.kt
- app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowItems.kt
- app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowController.kt
- app/src/main/java/io/legado/app/ui/book/changesource/ChangeBookSourceViewModel.kt
- app/src/main/java/io/legado/app/ui/book/explore/compose/ExploreShowListContent.kt
- app/src/main/java/io/legado/app/ui/about/AboutActivity.kt
- app/src/main/java/io/legado/app/ui/about/AboutFragment.kt
- app/src/main/java/io/legado/app/ui/about/AppLogDialog.kt
- app/src/main/java/io/legado/app/ui/about/CrashLogsDialog.kt
- app/src/main/java/io/legado/app/ui/about/UpdateDialog.kt
- app/src/main/java/io/legado/app/ui/association/AddToBookshelfDialog.kt
- app/src/main/java/io/legado/app/ui/association/BaseAssociationViewModel.kt
- app/src/main/java/io/legado/app/ui/association/BookSourceImportReader.kt
- app/src/main/java/io/legado/app/ui/association/FileAssociationActivity.kt
- app/src/main/java/io/legado/app/ui/association/FileAssociationViewModel.kt
- app/src/main/java/io/legado/app/ui/association/ImportBookSourceDialog.kt
- app/src/main/java/io/legado/app/ui/association/ImportBookSourceViewModel.kt
- app/src/main/java/io/legado/app/ui/association/ImportDictRuleDialog.kt
- app/src/main/java/io/legado/app/ui/association/ImportDictRuleViewModel.kt
- app/src/main/java/io/legado/app/ui/association/ImportHttpTtsDialog.kt
- app/src/main/java/io/legado/app/ui/association/ImportHttpTtsViewModel.kt
- app/src/main/java/io/legado/app/ui/association/ImportReplaceRuleDialog.kt
- app/src/main/java/io/legado/app/ui/association/ImportReplaceRuleViewModel.kt

### u10 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/src/main/java/io/legado/app/ui/book/read/page/api/DataSource.kt
- app/src/main/java/io/legado/app/ui/book/read/page/api/PageFactory.kt
- app/src/main/java/io/legado/app/ui/book/read/page/provider/TextChapterLayout.kt
- app/src/main/java/io/legado/app/ui/book/read/config/highlight/HighlightRuleEditDialog.kt
- app/src/main/java/io/legado/app/ui/book/read/page/entities/TextLine.kt
- app/src/main/java/io/legado/app/ui/book/read/page/ContentTextView.kt
- app/src/main/java/io/legado/app/ui/book/manga/ReadMangaActivity.kt
- app/src/main/java/io/legado/app/ui/book/read/page/ReadView.kt
- app/src/main/java/io/legado/app/ui/book/read/config/highlight/HighlightRuleConfigDialog.kt
- app/src/main/java/io/legado/app/ui/book/read/page/delegate/SimulationPageDelegate.kt
- app/src/main/java/io/legado/app/ui/book/read/config/ReadAloudActivity.kt
- app/src/main/java/io/legado/app/ui/book/read/page/provider/ChapterProvider.kt
- app/src/main/java/io/legado/app/ui/book/manga/entities/MangaChapter.kt
- app/src/main/java/io/legado/app/ui/book/manga/entities/MangaContent.kt
- app/src/main/java/io/legado/app/ui/book/manga/entities/MangaPage.kt
- app/src/main/java/io/legado/app/ui/book/manga/entities/ReaderLoading.kt
- app/src/main/java/io/legado/app/ui/book/manga/ReadMangaViewModel.kt
- app/src/main/java/io/legado/app/ui/book/manga/recyclerview/GestureDetectorWithLongTap.kt
- app/src/main/java/io/legado/app/ui/book/manga/recyclerview/MangaAdapter.kt
- app/src/main/java/io/legado/app/ui/book/manga/recyclerview/MangaLayoutManager.kt
- app/src/main/java/io/legado/app/ui/book/manga/recyclerview/MangaVH.kt
- app/src/main/java/io/legado/app/ui/book/manga/recyclerview/ScrollTimer.kt
- app/src/main/java/io/legado/app/ui/book/manga/recyclerview/WebtoonFrame.kt
- app/src/main/java/io/legado/app/ui/book/manga/recyclerview/WebtoonRecyclerView.kt
- app/src/main/java/io/legado/app/ui/book/read/BaseReadBookActivity.kt
- app/src/main/java/io/legado/app/ui/book/read/config/AutoReadDialog.kt
- app/src/main/java/io/legado/app/ui/book/read/config/BgAdapter.kt
- app/src/main/java/io/legado/app/ui/book/read/config/BgTextConfigDialog.kt
- app/src/main/java/io/legado/app/ui/book/read/config/ChineseConverter.kt
- app/src/main/java/io/legado/app/ui/book/read/config/ClickActionConfigDialog.kt

### u11 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/src/main/java/io/legado/app/ui/book/read/ReadBookActivity.kt
- app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordScreen.kt
- app/src/main/java/io/legado/app/ui/book/source/check/CheckSourceScreen.kt
- app/src/main/java/io/legado/app/ui/book/source/edit/BookSourceEditActivity.kt
- app/src/main/java/io/legado/app/ui/book/read/ShareNoteImageRenderer.kt
- app/src/main/java/io/legado/app/ui/code/CodeEditActivity.kt
- app/src/main/java/io/legado/app/ui/book/storage/CacheManageViewModel.kt
- app/src/main/java/io/legado/app/ui/book/search/SearchActivity.kt
- app/src/main/java/io/legado/app/ui/book/source/manage/BookSourceActivity.kt
- app/src/main/java/io/legado/app/ui/book/read/ShareNotePreviewOverlay.kt
- app/src/main/java/io/legado/app/ui/book/read/ReadMenu.kt
- app/src/main/java/io/legado/app/ui/book/read/ReadBookViewModel.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewIdentity.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewList.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewLoadRow.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewMedia.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/components/ParagraphReviewPreview.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphAudioPlayer.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewActivity.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewDialogFragment.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewGallery.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewItemAccumulator.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewListEntries.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewPresentation.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewPullDismiss.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewRoute.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewScreen.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewSettingsMenu.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewSwipeDismiss.kt
- app/src/main/java/io/legado/app/ui/book/read/paragraphReview/ParagraphReviewUiState.kt

### u12 · sampled · 30 files

已打开核心和抽样文件片段，结合安全模式扫描；部分低风险UI仅短片段，不代表整文件逐行审计。

- app/src/main/java/io/legado/app/ui/debuglog/components/FlowLogDetailDialog.kt
- app/src/main/java/io/legado/app/ui/debuglog/components/EntityDisplay.kt
- app/src/main/java/io/legado/app/ui/debug/RegexTestScreen.kt
- app/src/main/java/io/legado/app/ui/config/covergallery/CoverGalleryScreen.kt
- app/src/main/java/io/legado/app/ui/debug/HttpDebugScreen.kt
- app/src/main/java/io/legado/app/ui/debuglog/viewmodel/DebugLogViewModel.kt
- app/src/main/java/io/legado/app/ui/debuglog/DebugLogScreen.kt
- app/src/main/java/io/legado/app/ui/debug/PingTestScreen.kt
- app/src/main/java/io/legado/app/ui/debug/CurlTestScreen.kt
- app/src/main/java/io/legado/app/ui/debuglog/components/RssExecutionStatus.kt
- app/src/main/java/io/legado/app/ui/config/theme/legacy/ThemeConfigFragment.kt
- app/src/main/java/io/legado/app/ui/debuglog/components/DebugLogDetailDialog.kt
- app/src/main/java/io/legado/app/ui/config/bubble/components/BubbleEditDialog.kt
- app/src/main/java/io/legado/app/ui/config/bubble/components/BubblePreview.kt
- app/src/main/java/io/legado/app/ui/config/bubble/components/LegacyBubbleTemplateDialog.kt
- app/src/main/java/io/legado/app/ui/config/bubble/NativeReviewCardSettings.kt
- app/src/main/java/io/legado/app/ui/config/CheckSourceConfig.kt
- app/src/main/java/io/legado/app/ui/config/ConfigActivity.kt
- app/src/main/java/io/legado/app/ui/config/ConfigTag.kt
- app/src/main/java/io/legado/app/ui/config/ConfigViewModel.kt
- app/src/main/java/io/legado/app/ui/config/CoverConfigFragment.kt
- app/src/main/java/io/legado/app/ui/config/covergallery/CoverGalleryActivity.kt
- app/src/main/java/io/legado/app/ui/config/covergallery/CoverGalleryViewModel.kt
- app/src/main/java/io/legado/app/ui/config/coverhtml/CoverHtmlActivity.kt
- app/src/main/java/io/legado/app/ui/config/coverhtml/CoverHtmlCodeScreen.kt
- app/src/main/java/io/legado/app/ui/config/coverhtml/CoverHtmlTemplateListScreen.kt
- app/src/main/java/io/legado/app/ui/config/CoverRuleConfigDialog.kt
- app/src/main/java/io/legado/app/ui/config/navigationbar/components/NavigationBarEditDialog.kt
- app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageActivity.kt
- app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageScreen.kt
