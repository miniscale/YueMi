# 全项目审查与修复报告

## 一句话结论

全项目审查提出 15 项候选，主审阶段确认并修复 13 项；后续收尾以有限范围处理了原先保留的 2 项维护性候选。九项单条保存契约测试通过；最终独占 Lint 重跑自然退出并通过（exit 0，22m39s），280 warnings、2 hints。运行中记录检查器异常，仍有设备验收和健壮性审查缺口。原审查范围为 1977 个文件、12 个单元、390355 行，Git HEAD 38d4d9bfc。

## 覆盖情况

本次为整个项目审查，并非最近提交或工作区 diff。五位专家均启动；正确性、维护性、性能交付有效抽样，安全交付抽样但供应链检查不完整，健壮性专家重试后仍失败。其 u01 仅记录 26 个片段，不满足最低覆盖，故全矩阵记 skipped。received 表示收到文件，不表示全部审查成功；coverage.complete=false。

| 单元 | correctness | security | reliability | maintainability | perf    |
| ---- | ----------- | -------- | ----------- | --------------- | ------- |
| u01  | sampled     | sampled  | skipped     | sampled         | sampled |
| u02  | sampled     | sampled  | skipped     | sampled         | sampled |
| u03  | sampled     | sampled  | skipped     | sampled         | sampled |
| u04  | sampled     | sampled  | skipped     | sampled         | sampled |
| u05  | sampled     | sampled  | skipped     | sampled         | sampled |
| u06  | sampled     | sampled  | skipped     | sampled         | sampled |
| u07  | sampled     | sampled  | skipped     | sampled         | sampled |
| u08  | sampled     | sampled  | skipped     | sampled         | sampled |
| u09  | sampled     | sampled  | skipped     | sampled         | sampled |
| u10  | sampled     | sampled  | skipped     | sampled         | sampled |
| u11  | sampled     | sampled  | skipped     | sampled         | sampled |
| u12  | sampled     | sampled  | skipped     | sampled         | sampled |

其余四位每单元抽读至少 30 个文件并覆盖核心路径；这是片段与模式扫描，不等于全量逐行阅读。

## 发现

下列位置与证据记录修复前的审查状态，行号可能因修复偏移；修复状态反映当前工作区。kind 是原裁决分类，plan 不代表仍未实施。

- [high] [u01] [plan] SEC-6E4B4 — 手机上其他应用无需授权就能读取阅读数据并修改或删除书源。
  简述：手机上其他应用无需授权就能读取阅读数据并修改或删除书源。
  详细问题：导出的ReaderProvider没有权限保护和调用者校验，可直接读写书架、书源及阅读内容
  位置：app/src/main/java/io/legado/app/api/ReaderProvider.kt:78 · 证据：审查时 ReaderProvider exported=true，未设系统权限，query/insert/delete 直接分派书架、书源和正文控制器。普通独立 UID 可构造 content://<applicationId>.readerProvider/bookSources/query 或 bookSource/insert 请求，入口没有调用者检查。保存进度枚举没有 URI 注册，不计入可达能力；本轮未在设备执行跨 UID 攻击。
  影响：同设备其他应用可能读取书架、书源和缓存正文，写入或删除书源；恶意规则可在后续正常使用时被执行。未声称已复现设备代码执行。 · 修复：已增加 signature 权限及五个入口调用者校验；同 UID 保持可用，第三方不同签名调用将被拒绝；真实跨 UID 待设备验证。
- [high] [u01] [plan] SEC-20F12 — 书源登录页遇到伪造证书仍继续打开，网络攻击者可冒充网站窃取登录信息。
  简述：书源登录页遇到伪造证书仍继续打开，网络攻击者可冒充网站窃取登录信息。
  详细问题：WebView登录和多处内置浏览器无条件proceed，证书失效时仍接受远端页面
  位置：app/src/main/java/io/legado/app/ui/login/WebViewLoginFragment.kt:184 · 证据：WebViewLoginFragment.kt:199-202通过source.loginUrl构造absoluteUrl并currentWebView.loadUrl(absoluteUrl, viewModel.headerMap)，125-149的客户端在页面开始/结束时将CookieManager.getCookie(url)写入CookieStore；179-184的onReceivedSslError无条件handler?.proceed()，不检查error或AppConfig.unsafeSsl。相同放行见ui/widget/dialog/BottomWebViewDialog.kt:854-860、ui/rss/read/ReadRssActivity.kt:1097-1103、ui/browser/WebViewActivity.kt:650-656、help/http/BackstageWebView.kt:223-228。触发：用户在不可信Wi-Fi经书源登录入口访问HTTPS站点，链路攻击者提供不受信任证书并替换登录页面；SSL错误回调直接继续加载。证据为可达代码分支，未做真实设备MITM实验。
  影响：HTTPS登录页无法保证服务端真实性，密码、提交表单和会话Cookie可能被链路攻击者获取或替换；敏感登录流没有额外用户同意步骤。 · 修复：六个文件的七处 SSL 错误回调统一取消并反馈或释放资源；七项静态扫描通过；真实证书场景待设备验证。
- [medium] [u01] [plan] COR-0B445 — 同时刷新同一本书的目录时，读者可能得到两次结果混在一起的章节列表。
  简述：同时刷新同一本书的目录时，读者可能得到两次结果混在一起的章节列表。
  详细问题：refreshToc删除、插入目录与更新书籍未置于同一事务
  位置：app/src/main/java/io/legado/app/api/controller/BookController.kt:165 · 证据：BookController.kt:151-154及159-167先在事务外获取toc，再依次执行delByBook、insert、bookDao.update；BookChapterDao.kt:51-58是两个独立DAO写方法，没有组合事务。ReaderProvider.kt:114-135直接分派refreshToc，无串行保护。静态交错示例：同书请求A取得100章、B取得90章，A删除→B删除→A插100章→B插90章；BookChapter.kt:33-36的url/bookUrl主键和bookUrl/index唯一索引只替换0..89，保留A的90..99，数据库成为100章混合快照，与B更新的书籍元数据不一致。删除后插入失败也不能回滚到旧目录。未实跑该交错。
  影响：并发客户端或前后台刷新可持久化混合目录；读者还可能在删除与插入之间看到空目录。更新失败时旧目录已被提交删除。 · 修复：已用 Room @Transaction 将目录删除、插入及书籍更新合并；新增五个数据库仪器回归，设备执行待完成。
- [medium] [u12] [plan] COR-FD52A — 更换底栏图标后即使取消编辑，原来保存的图片也可能已经被替换。
  简述：更换底栏图标后即使取消编辑，原来保存的图片也可能已经被替换。
  详细问题：图标选择直接覆盖正式配置资产，取消草稿无法撤销
  位置：app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageActivity.kt:61 · 证据：NavigationBarManageViewModel.kt:89-95的startEdit保留原id，clearDraft仅将内存草稿设null。NavigationBarManageActivity.kt:55-64以draft.id和固定的itemKey_state.extension计算正式目录文件，FileOutputStream(file)在确认保存前截断写入。NavigationBarManageScreen.kt:176-186将取消直接绑定clearDraft。复现条件：先保存带PNG自定义图标的配置，再编辑同一项选择另一张PNG后取消；两次路径相同，已保存配置仍指向该路径，但原图片字节被覆盖，重新加载或重启后显示新图片。未在设备实跑。
  影响：用户以为取消了修改，但旧图标已不可恢复；复制中途失败时还可能损坏原资产。 · 修复：已隔离草稿文件并拒绝过期回调；保存成功才释放资产所有权，失败或销毁会清理。七个文件生命周期单测通过，设备 UI 待验证。
- [medium] [u12] [plan] COR-06337 — 把自己导出的底栏配置再次导入，可能让配置列表因重复条目身份而无法正常显示。
  简述：把自己导出的底栏配置再次导入，可能让配置列表因重复条目身份而无法正常显示。
  详细问题：导入既有自定义底栏配置保留id并追加，破坏列表唯一键
  位置：app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageViewModel.kt:241 · 证据：NavigationBarManageViewModel.kt:187-188直接导出config.toJson，225-243导入时只在id以builtin_开头才生成新id，自定义id被保留后allConfigs.add(config)、persist、reloadItems。NavigationBarConfig.kt:300-305按原列表保存，254-277按原数组加载，均不按id去重。NavigationBarManageScreen.kt:223-226使用itemKey={it.id}，DayNightPager.kt:178-191直接传给LazyColumn.items的key。复现输入：导出当前标签内id为custom_123的现有自定义配置，把该JSON复制回剪贴板并导入；状态立即有两个相同id，Compose列表唯一键契约被破坏，并已持久化。未实跑UI。
  影响：常见的配置备份回导操作会引入重复键，列表可能抛重复key异常，且按id编辑、应用、删除无法准确定位单个条目。 · 修复：导入生成新 ID，加载归一化空值和重复 ID；身份单测通过，旧配置迁移设备回归待执行。
- [medium] [u07] [plan] COR-AFDE9 — 使用Cronet重发上传数据时，可重复发送的内容反而被拒绝，一次性内容却会被错误地再次读取。
  简述：使用Cronet重发上传数据时，可重复发送的内容反而被拒绝，一次性内容却会被错误地再次读取。
  详细问题：两个上传提供器将isOneShot校验反写，大文件rewind还缺少完成通知
  位置：app/src/main/java/io/legado/app/lib/cronet/BodyUploadProvider.kt:56 · 证据：BodyUploadProvider.kt:55-59的rewind执行check(body.isOneShot())，LargeBodyUploadProvider.kt:64-68相同；这使默认isOneShot=false的可重放RequestBody必然抛异常，而isOneShot=true允许再次body.writeTo。CronetHelper.kt:98-105把两种provider注册给Cronet，分别覆盖32KiB阈值两侧。LargeBodyUploadProvider.rewind没有调用onRewindSucceeded/onRewindError，且未重建旧Pipe。契约验证：OkHttp RequestBody.isOneShot=true代表最多writeTo一次，默认false（已核对官方API文档）；Cronet UploadDataProvider.rewind必须通过sink完成一次回调。可用可重放body+记录sink直接调用rewind构造确定性回归；本轮没有运行。官方参考：https://developer.android.com/develop/connectivity/cronet/reference/org/chromium/net/UploadDataProvider 。
  影响：在Cronet要求重放上传体的路径上，普通body被错误拒绝；大文件可能一直等不到重放完成，一次性流还会被二次消费。并非断言所有重定向都会触发该方法。 · 修复：已修复 one-shot 判断、重放回调和每次尝试的 Pipe 生命周期，移除提前关闭 provider；五个上传单测通过。
- [medium] [u04] [plan] SEC-8909A — 首次启用Web服务而未另开认证时，同网络的人可以下载备份和改动书源。
  简述：首次启用Web服务而未另开认证时，同网络的人可以下载备份和改动书源。
  详细问题：局域网HTTP和WebSocket管理服务默认关闭鉴权，敏感接口直接开放
  位置：app/src/main/java/io/legado/app/help/config/AppConfig.kt:765 · 证据：AppConfig.kt:764-767的webServiceAuthEnabled读取默认false；HttpServer.kt:27为NanoHTTPD(port)，45-46在认证关闭时直接return null；117-131暴露保存/删除书源、书籍和规则等操作，148-150直接返回BackupController.backup()。WebSocketServer.kt:9、13-20同样仅在开关为true时检查token；BookSourceDebugWebSocket.kt:46-66接受tag/key并Debug.startDebug。触发条件：用户启动WebService，未主动打开认证开关，攻击者可访问手机服务端口；GET /backup或POST /saveBookSource不需token。依赖局域网连通和服务启用，未声称所有安装默认都在监听。
  影响：启用远程控制功能的用户可能在未理解认证默认值时把备份、书源和写操作暴露给同网设备；恶意网页也可利用反射Origin的CORS扩大攻击面，但未实测浏览器私网访问策略。 · 修复：默认启用 API 认证，生成持久化随机令牌，HTTP/WebSocket 共用校验；迁移与显式关闭行为已覆盖，四个单测通过。
- [medium] [u01] [plan] SEC-294FA — 默认发布构建使用仓库中自带的签名文件和公开口令，取得仓库的人也可生成同签名安装包。
  简述：默认发布构建使用仓库中自带的签名文件和公开口令，取得仓库的人也可生成同签名安装包。
  详细问题：Release签名配置自动回退到随仓库提供的keystore及明文口令
  位置：app/build.gradle:81 · 证据：app/build.gradle:81-85将bundledReleaseStoreFile设为.github/workflows/legado.jks，未传RELEASE_STORE_FILE时回退到该文件，并为alias/password设置仓库内明文默认值；166-168在文件存在时release直接signingConfig = signingConfigs.myConfig。文件枚举确认.github/workflows/legado.jks存在。.github/workflows/release.yml:85-88直接执行assemble${product}Release，所读发布步骤没有传独立签名参数。触发：克隆含该keystore的仓库，在未指定私有RELEASE_*参数时构建发布包，发布签名使用共享材料。尚未解锁keystore或对线上APK比对证书，因此不宣称线上用户已能被覆盖安装。
  影响：默认本地/工作流发布产物的签名身份可能由所有仓库持有者共享；如果实际分发包也使用该身份，攻击者可签署伪造更新。实际线上证书和keystore私钥有效性需进一步核验。 · 修复：发布必须提供四项私有签名配置，不再使用仓库签名回退；CI 临时恢复并清理签名文件，六项静态回归通过；线上证书未核验。
- [medium] [u03] [direct] SEC-E529B — 导入恶意压缩包时，特定相邻目录名可能绕过目录边界检查并写出目标目录。
  简述：导入恶意压缩包时，特定相邻目录名可能绕过目录边界检查并写出目标目录。
  详细问题：ZIP解压使用字符串startsWith判断规范路径，目录名前缀相同即可绕过边界
  位置：app/src/main/java/io/legado/app/utils/compress/ZipUtils.kt:252 · 证据：ZipUtils.kt:249-253把entry.name拼接到dir后取canonicalPath，再用entryFile.canonicalPath.startsWith(dir.canonicalPath)判断；没有追加文件分隔符或使用Path.startsWith。若dir为/files/backup、entry为../backup2/payload，则规范路径为/files/backup2/payload，字符串仍以/files/backup开头而被接受。Restore.kt:163-183把用户选择或共享的备份复制到Backup.zipFilePath后调用ZipUtils.unZipToPath(zipFile, Backup.backupPath)；AppearanceKitImporter.kt:182、223、271、332和多个主题/模板导入器也把可导入ZIP解压到应用目录。触发：攻击者提供含有相邻目录前缀路径的ZIP并诱导用户导入；未执行设备写入复现。
  影响：恶意导入包可能覆盖备份目录旁边的应用配置或资源，造成配置篡改、数据破坏或后续加载非预期文件；具体可写目标取决于设备目录布局和导入入口。 · 修复：规范化路径并按目录分隔符校验边界；四个 ZIP 路径测试通过。
- [medium] [u10] [plan] MNT-579D4 — 分页数据源接口直接从全局 ReadBook 取页码，使排版和阅读视图依赖隐式单例状态。
  简述：分页数据源接口直接从全局 ReadBook 取页码，使排版和阅读视图依赖隐式单例状态。
  详细问题：DataSource 的 pageIndex 默认实现读取 ReadBook 全局状态
  位置：app/src/main/java/io/legado/app/ui/book/read/page/api/DataSource.kt:8 · 证据：DataSource.kt:3 导入 ReadBook，:8 的 pageIndex 默认 getter 直接返回 ReadBook.durPageIndex；ReadView.kt:62 实现 DataSource，而 PageFactory.kt:3-17、TextChapterLayout.kt 等排版组件通过 DataSource 协作。该接口没有页码参数或显式状态提供者。
  影响：排版、翻页和单元测试无法仅凭 DataSource 实例重放页码，必须先设置共享 ReadBook；并行预览、旋转重建或未来多阅读会话会扩大隐式状态耦合，改变全局字段时还要联动所有实现。 · 修复：DataSource 显式声明页码，ReadView 保持实时读取现有阅读状态；独立 fake 页码单测通过。
- [low] [u01] [plan] MNT-D335F — Provider 枚举和分派保留了 SaveBookProgress，但没有任何 URI 注册，代码路径不可达。
  简述：Provider 枚举和分派保留了 SaveBookProgress，但没有任何 URI 注册，代码路径不可达。
  详细问题：ReaderProvider 的 SaveBookProgress 分支与路由表脱节
  位置：app/src/main/java/io/legado/app/api/ReaderProvider.kt:22 · 证据：ReaderProvider.kt:22-26 的 RequestCode 包含 SaveBookProgress；:32-49 的 sMatcher.addURI 列表没有任何对应 progress 路径；:78-109 的 insert when 仍保留 RequestCode.SaveBookProgress 分支。未知 URI 在 :79 直接返回 null，因此外部无法得到该分支。
  影响：路由能力的唯一事实来源分散在枚举、注册表和分派三处，维护者可能误判“保存阅读进度”已对外开放；新增或删除路由时还要排查不可达分支，增加 API 漂移成本。 · 修复：移除无注册 URI 的私有枚举项与不可达分支，保留全部既有路由、权限及 HTTP 进度接口。
- [low] [u02] [plan] MNT-E1B1D — 视频设置弹窗携带 Context 和空回调接口，但实现完全不使用它们，造成误导性的构造 API。
  简述：视频设置弹窗携带 Context 和空回调接口，但实现完全不使用它们，造成误导性的构造 API。
  详细问题：视频 SettingsDialog 保留未使用的 context 与空 CallBack
  位置：app/src/main/java/io/legado/app/ui/video/config/SettingsDialog.kt:7 · 证据：SettingsDialog.kt:7 声明 private val context 与 callBack，:11-15 的 DialogContent 只调用 VideoSettingsContent(onDismiss)，不读取二者；:17-18 的 CallBack 接口为空。源码调用点 VideoPlayerActivity.kt:109、:786 与 VideoPlayer.kt:647 仅传入 Activity/默认 null，且未提供回调行为。
  影响：调用者需要理解并实现无效的 callback 类型，构造函数暗示存在上下文/回调依赖却无法传递任何设置结果；未来修改设置时容易沿用错误扩展点。 · 修复：视频设置对话框改无参构造，删除空回调，三个调用点同步；主代码编译通过，设备打开/关闭回归未执行。
- [low] [u04] [plan] PRF-9990E — 缓存较多章节的音视频书籍在统计缓存或打开章节列表时，会重复翻查同一份清单并读取本可跳过的文件。
  简述：缓存较多章节的音视频书籍在统计缓存或打开章节列表时，会重复翻查同一份清单并读取本可跳过的文件。
  详细问题：媒体缓存批量核对逐章线性搜索清单，且sequenceOf参数提前执行文件兜底读取
  位置：app/src/main/java/io/legado/app/help/book/CacheManifestHelper.kt:240 · 证据：静态证据C：CacheManifestHelper.kt:240 val recorded = manifest?.let { manifestMediaUrl(it, chapter) }；:241 return sequenceOf(chapter.resourceUrl, recorded, contentMediaUrl(book, chapter))；:258-261 contentMediaUrl执行file.isFile及file.readText()；:266-267 manifest.chapters.firstOrNull { it.index == chapter.index } ?: manifest.chapters.firstOrNull { it.url == chapter.url }。调用链：CacheManageViewModel.kt:145-153 load -> fillCacheInfo，:220-221 calcCacheInfo -> countCachedMediaChapters，:311-317遍历manifest.chapters，:347-355 -> cachedMediaUrl；章节弹窗:447 mergeResourceUrls后:459-466又逐章判定；CacheManifestHelper.kt:453-454 mergeResourceUrls本身逐章调用cachedMediaUrl。StorageCalculator.kt:205-207和CacheViewModel.kt:109-112也批量调用。规模/公式：对有n个唯一索引、顺序相同且全部已缓存的清单，一轮需要sum(1..n)=n(n+1)/2次索引比较；章节弹窗的两轮为n(n+1)。即使resourceUrl已经可用，每次仍先求值contentMediaUrl；有旧版正文缓存时增加n次文件读取（新媒体缓存不落正文时仍有n次文件存在性检查）。n=1000是建议验证夹具、不是scope中的用户数据：单轮500500次比较，弹窗两轮1001000次比较。scope仅含代码文件规模，未提供实际章节数量，未测设备耗时，故严重度保守标为low。
  影响：媒体缓存管理、存储统计、章节弹窗和清单刷新随单书章节数平方增长；打开章节弹窗时两轮重复核对，增加后台CPU与磁盘访问，使缓存状态填充和章节呈现等待变长。没有证据声称必然ANR、秒级卡顿或内存溢出。 · 修复：已增加首项优先清单索引、延迟正文兜底和空结果记忆；八个回归通过，1000 章节操作数测试通过；设备 p95 未测。

## 修复状态

主审阶段的 13 项修复及后续 2 项维护性处理已在工作区实施，未提交或推送，保留用户原有改动。前次独立 Standards 复审发现底栏提前移交文件所有权的缺口，已补上保存失败、排队取消和销毁回归；前次 Spec 核对确认目录事务、导入身份、上传重放及认证行为对应原问题。本次仅抽取单条 JSON 保存的公共解析边界，未统一各实体校验，也未删除公开占位 API；新增九项契约测试通过。最终独占 Lint 验证通过；检查器异常和原有覆盖缺口仍如实保留，详见测试证据。

## 可直接修

[可直接修] SEC-E529B — 规范化路径并按目录分隔符校验边界；四个 ZIP 路径测试通过。

## 需方案

[需方案] SEC-6E4B4 — 已增加 signature 权限及五个入口调用者校验；同 UID 保持可用，第三方不同签名调用将被拒绝；真实跨 UID 待设备验证。
[需方案] SEC-20F12 — 六个文件的七处 SSL 错误回调统一取消并反馈或释放资源；七项静态扫描通过；真实证书场景待设备验证。
[需方案] COR-0B445 — 已用 Room @Transaction 将目录删除、插入及书籍更新合并；新增五个数据库仪器回归，设备执行待完成。
[需方案] COR-FD52A — 已隔离草稿文件并拒绝过期回调；保存成功才释放资产所有权，失败或销毁会清理。七个文件生命周期单测通过，设备 UI 待验证。
[需方案] COR-06337 — 导入生成新 ID，加载归一化空值和重复 ID；身份单测通过，旧配置迁移设备回归待执行。
[需方案] COR-AFDE9 — 已修复 one-shot 判断、重放回调和每次尝试的 Pipe 生命周期，移除提前关闭 provider；五个上传单测通过。
[需方案] SEC-8909A — 默认启用 API 认证，生成持久化随机令牌，HTTP/WebSocket 共用校验；迁移与显式关闭行为已覆盖，四个单测通过。
[需方案] SEC-294FA — 发布必须提供四项私有签名配置，不再使用仓库签名回退；CI 临时恢复并清理签名文件，六项静态回归通过；线上证书未核验。
[需方案] MNT-579D4 — DataSource 显式声明页码，ReadView 保持实时读取现有阅读状态；独立 fake 页码单测通过。
[需方案] MNT-D335F — 移除无注册 URI 的私有枚举项与不可达分支，保留全部既有路由、权限及 HTTP 进度接口。
[需方案] MNT-E1B1D — 视频设置对话框改无参构造，删除空回调，三个调用点同步；主代码编译通过，设备打开/关闭回归未执行。
[需方案] PRF-9990E — 已增加首项优先清单索引、延迟正文兜底和空结果记忆；八个回归通过，1000 章节操作数测试通过；设备 p95 未测。

## 后续维护性处理（原未采纳项）

- MNT-2EFA4 — 抽取 `SingleJsonSave.kt` 的 `saveJsonObject`，仅统一空输入、JSON 解码和解析错误映射；BookSource、RssSource、ReplaceRule 各自保留字段校验、错误文案、排序和 DAO 操作。DAO 异常仍向外传播，未扩大为通用持久化框架。九项 `SingleSaveControllerTest` 通过。
- MNT-EE1A1 — 保留 `ALiYun.getToken(): Unit` 的公开签名和空实现，补充未实现能力的 KDoc 与 `@Deprecated` 提示，避免误用；未实现令牌能力，也未删除外部可能调用的符号。

### 本次 Standards 复审

独立审查通过：公共辅助函数边界有限，解析错误映射未吞掉 DAO 异常；书源/订阅源校验、替换规则排序及公开占位方法的运行时行为保持。未发现其他确证问题。

### 本次 Spec 复审

单条保存抽取与占位 API 标注符合有限范围的维护目标。审查另确认工作区已有的 `ReplaceRuleController.saveRule/delete` 成功响应修正：相对 HEAD，持久化成功后从默认失败响应改为 `isSuccess=true,errorMsg="",data=""`；现有仪器测试明确期望此结果。本次保留该工作区修正，不将它描述为对 HEAD 完全行为等价的抽取。仪器测试尚未在设备执行。

原专家报告及 `verdict.json` 保留主审阶段的发现和裁决；本节记录后续处理，不表示补齐了原审查覆盖缺口。

## 专家报告索引

- handoff/correctness/correctness.md：四条正确性发现，十二单元抽样。
- handoff/security/security.md：五条安全发现，十二单元抽样，供应链维度有缺口。
- handoff/reliability/reliability.md：审查失败，不能视为零问题。
- handoff/maintainability/maintainability.md：五条原始候选，三条随主审修复；另两条的后续有限处理见本报告“后续维护性处理”。
- handoff/perf/perf.md：一条性能发现；批量清单搜索从重复线性查找改为索引，仍需设备耗时验收。

## 测试证据

- gradle test：failed，全局 gradle 不在 PATH，exit 127；没有将环境失败当作测试失败。
- ./gradlew test：passed；Windows 实际执行 ./gradlew.bat test --no-daemon --max-workers=1 --console=plain，三个 Debug 变体单测通过，149 tasks，28m57s。此后底栏生命周期和三项维护整理用下方定向测试复验。
- :app:testAppMaxDebugUnitTest 定向回归（主审阶段）：passed；七个 suite、31 tests，0 failures/errors/skipped，覆盖 NavigationBar、CacheManifest、UploadProvider、ZipBoundary、WebServiceAuth、DataSource；复跑 4m50s，69 tasks（18 executed、51 up-to-date）。
- 单条保存契约回归：passed；`./gradlew.bat :app:testAppMaxDebugUnitTest --tests io.legado.app.api.controller.SingleSaveControllerTest --no-daemon --max-workers=1 --console=plain`，9 tests，0 failures/errors/skipped；BUILD SUCCESSFUL in 6m21s，69 tasks（18 executed、51 up-to-date）。
- node --test scripts/webview-ssl.test.mjs scripts/release-signing.test.mjs：passed，13/13。
- :app:compileAppMaxDebugAndroidTestKotlin：passed；BUILD SUCCESSFUL in 4m41s，71 tasks（20 executed、4 from cache、47 up-to-date）；仅编译仪器测试代码，未连接设备执行。
- :app:lintAppMaxDebug（主审阶段）：passed；BUILD SUCCESSFUL in 13m22s，本次输出未被现有 baseline 过滤的 280 warnings、2 hints；这些是当时工作区的检查结果，未经改动前后对比，不能认定为本轮新增。baseline 另过滤 46 errors、1480 warnings、38 hints。
- :app:lintAppMaxDebug（本次收尾复跑）：首次运行在 `:app:compileAppMaxDebugKotlin` 阶段失败，增量编译产物缺失（`PreferKey.class` / `AppConst.class`，随后无法删除 `appMaxDebug\\io`），BUILD FAILED in 2m50s，未进入 lint 分析。一次清理损坏 KSP 查找缓存后的复跑曾被取消，不能视为 lint 失败或通过。最终独占重跑 `./gradlew.bat :app:lintAppMaxDebug --no-daemon --max-workers=1 --console=plain` 自然退出，exit 0；BUILD SUCCESSFUL in 22m39s，109 tasks（19 executed、90 up-to-date）。主源码、AndroidTest 与 UnitTest 分析及报告任务均完成；输出 280 warnings、2 hints，baseline 另过滤 46 errors、1480 warnings、38 hints；81 条旧 baseline 记录未再出现。运行日志中 `JoinEffectDetector.visitClass` 曾记录 `ClassId.of` 的 NullPointerException，之后 AndroidTest/UnitTest 分析、lint 报告和聚合任务仍成功完成，故本次 Gradle 任务通过，但不据此声称无 lint 问题或全项目无缺陷。HTML 报告：`app/build/reports/lint-results-appMaxDebug.html`；完整日志：`.logistics/single-save-serial-lint-retry.log`。
- Android instrumentation / Web 服务 HTTP、浏览器与 App 三层 E2E：not-run，当前无连接设备。Provider 独立 UID、Room 并发回滚、底栏 UI 迁移与 TLS 真站点场景均待设备验证。

## 跨单元系统性问题

- Provider、HTTP、WebSocket 与 WebView 分属不同入口，原先缺少一致的安全边界；本轮分别落在系统权限、默认令牌与证书错误拒绝上。
- 目录替换、草稿资产和流式上传都需以完整操作为单位管理失败与取消；仅改 happy path 无法保证数据完整。
- 媒体清单的重复查找和正文兜底使批量成本放大；操作数回归验证了索引与短路，不能据此推断真实设备 p95。

## 建议修复与验收顺序

1. 优先对五项安全修复做设备验收；Provider 权限与不可达分支在同文件合并核对。
2. 验证目录事务、Cronet 重放、底栏保存/取消与旧配置迁移；失败不应损坏旧状态。
3. 媒体缓存做大章节量真实耗时测量，维护性整理独立检查 API 兼容。

## 覆盖缺口与未验证项

健壮性专家失败，安全供应链抽样不完整；不宣称全项目无问题。没有连接设备，未执行 Provider 跨 UID、Room 仪器测试、三层 Web E2E、视频设置 UI、线上发布证书核验或性能 p95。Provider 变更会拒绝不同签名的外部集成；Web API 默认要求令牌；发布流水线需配置私有 RELEASE_* 输入。

## 跨专家转交与关系图

有效 handoff 没有 deferred 项。真实 same-file/related 关系保留在 verdict.json；graph.html 由 verdict CLI 生成。未手动发布 latest，覆盖不完整时不应当作完整默认审查。
