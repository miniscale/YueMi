# 后勤主编材料 · 20261202-045203-cc890b-master

> 这是给主会话模型（主编）的候选材料，不是最终报告。
> 去重、定级、取舍、模块组织由主编决定；机器只负责收集与校验。

## 运行

- 根目录：`C:/Legado_Max`
- 范围：1977 个文件 / 12 个审查单元 / 390355 行
- 测试命令（2 个模块）：
  - `gradle test`（gradle）
  - `./gradlew test`（gradle）

## 覆盖

- 预期单元 / 专家：correctness、security、reliability、maintainability、perf
- 已收到：correctness、security、reliability、maintainability、perf
- 缺失：（无）
- 无效：（无）
- 失败：（无）
- partial：security、reliability

## 单元覆盖矩阵

| 单元 | 标签                                         | correctness | security    | reliability | maintainability | perf        |
| ---- | -------------------------------------------- | ----------- | ----------- | ----------- | --------------- | ----------- |
| u01  | 其他模块（app）                              | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u02  | 其他模块（app） 2                            | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u03  | 其他模块（app） 3                            | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u04  | 其他模块（app） 4                            | sampled(30) | sampled(30) | skipped(0)  | sampled(31)     | sampled(31) |
| u05  | 其他模块（.androidpe、.claude、(root) 等） 2 | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u06  | modules（小模块合集 121 文件）               | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u07  | app (4/15)                                   | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u08  | app (5/15)                                   | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u09  | app (6/15)                                   | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u10  | app (7/15)                                   | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u11  | app (8/15)                                   | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |
| u12  | app (9/15)                                   | sampled(30) | sampled(30) | skipped(0)  | sampled(30)     | sampled(30) |

## 专家摘要

### correctness · ok

- 摘要：已完成12个单元的规定抽样与关键路径追踪，各单元实际读取至少30个文件，包含144个指定核心文件；确认4条中等严重度正确性问题。未修改源码，两个Gradle测试命令均未运行。
- 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/correctness/correctness.md`（29691 字符）
- sections：logic=0 · state=1 · concurrency=0 · data-integrity=1 · contracts=1 · architecture=0 · edge-cases=1
- 测试证据：
  - `gradle test`：not-run（本轮为只读静态审查，未启动Gradle或生成构建产物；命令列在scope中不代表已经执行。）
  - `./gradlew test`：not-run（本轮为只读静态审查，未启动Gradle或生成构建产物；后续修复应由主代理安排隔离构建与回归。）
- notes：抽样范围以scope.json为准，不把关键词命中计作文件精读，不声称逐行读完1977个文件。每个单元的核心文件及补足30个文件做了有界段落读取，大文件多为15行左右初筛；四条发现另做了调用方、持久化或接口契约追踪。logic、concurrency、architecture已在对应抽样及交错分析中检查，未另立独立发现，0不代表全库无缺陷。未进行动态复现、Gradle、lint或设备验证。跨专家问题不在本报告重复立项。
- 发现数：4

### security · partial

- 摘要：覆盖全部12个单元、每单元30个文件片段并包含144个核心文件，结合跨文件安全模式扫描，确认5项安全问题：跨应用数据接口未授权、登录浏览器忽略证书错误、Web服务默认免认证，ZIP导入目录边界绕过，以及发布构建回退到仓库内签名材料。源码保持只读；未执行运行时攻击和Gradle测试。依赖版本未能核实，供应链章节为部分检查。
- 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/security/security.md`（30574 字符）
- sections：auth=1 · authz=1 · injection=0 · browser=1 · uploads=1 · secrets=[REDACTED:secret] · crypto=0 · exposure=0 · business-logic=0 · supply-chain=0
- 测试证据：
  - `gradle test`：not-run（本轮为只读静态安全审查，未启动Gradle，以免产生构建输出或改动用户环境；尚无运行时攻击验证。）
  - `./gradlew test`：not-run（本轮未执行Gradle包装器；单测不能替代Android跨UID、TLS及局域网攻击验证，相关设备验证列在各修复建议中。）
- notes：全部单元为sampled，不宣称全量逐行阅读1977个文件。files记录实际打开过的片段，核心均已打开，按安全入口另做了深入跟踪；低风险UI部分只有短片段。injection/crypto/exposure/business-logic为已查未发现可确证的新问题，不代表不存在问题。supply-chain仅部分检查：scope没有pnpm-lock或package-lock，依赖版本未能核实，0只表示本次没有确证发现，不能解读为供应链干净；因此整体status=partial。部分广域扫描被构建目录或编码问题截断，只采信已返回的可读源码和后续收窄查询。未运行漏洞利用、Gradle或设备测试。 签名文件跟踪状态查询被CC Safety Net secret.ext.jks规则拦截，未重试或读取keystore内容，SEC-04仅依据构建代码和先前文件枚举，需主编复核。
- 发现数：5

### reliability · partial

- 摘要：未完成可靠性分析：两次重试均未能按要求实际检查全部12个单元、每单元至少30个文件并覆盖全部core；本报告不可作为完整审查结论。
- 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/reliability/reliability.md`（2408 字符）
- sections：error-handling=0 · resilience=0 · observability=0 · tests=0
- 测试证据：
  - `gradle test`：not-run（审查未完成，未执行测试命令。）
  - `./gradlew test`：not-run（审查未完成，未执行测试命令。）
- notes：sections 数字仅为契约占位，不能解释为已检查且干净；12个单元全部标为 skipped，整体覆盖明确为失败。
- 发现数：0

### maintainability · ok

- 摘要：完成12个单元的可维护性静态审查；每单元覆盖至少30个文件并包含全部核心文件。发现5项可维护性问题，集中在重复输入编排、隐式全局状态、不可达/占位 API 和误导性构造面；未修改源码。
- 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/maintainability/maintainability.md`（6317 字符）
- sections：simplify=2 · coupling=1 · cleanup=2
- 测试证据：
  - `gradle test`：not-run（本次按只读审查执行，未启动Gradle、编译或设备测试；静态审查不等于测试通过。）
  - `./gradlew test`：not-run（本次按只读审查执行，未运行该命令，避免产生构建输出；实施修复时需运行相关回归。）
- notes：本报告只写入 handoff；源码保持只读。大文件采用有界片段审查，不能宣称逐行全读。units.files 是本次覆盖清单，全部核心路径均已包含；全项目其余未列文件未逐行审查。正确性、安全、可靠性和性能问题交由对应专家。
- 发现数：5

### perf · ok

- 摘要：完成全项目12个单元的性能模式扫描和抽样审查，覆盖全部144个核心文件，每单元至少实际读取30个文件。保留1条低严重度、需计划验证的媒体缓存性能问题：批量缓存核对反复线性搜索同一清单，并提前执行正文文件兜底读取。证据为静态调用链与复杂度推导，没有设备耗时、堆或包体实测；不将规模示例冒充生产数据。
- 专家报告：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master/handoff/perf/perf.md`（3950 字符）
- sections：hot-path=1 · data-access=0 · runtime=0 · frontend=0 · memory-startup=0
- 测试证据：
  - `gradle test`：not-run（本次按只读审查执行，未启动Gradle、编译或设备测试；静态复杂度不是测试通过证据。）
  - `./gradlew test`：not-run（本次按只读审查执行，未运行该命令，避免产生构建输出；待实施修复时运行相关回归。）
- notes：全项目范围按单元抽样，不是1977个文件逐行全读。每个单元的files只列实际返回内容的读取文件；边界读到空范围的文件已补读。所有144个核心文件包含在覆盖中。跨文件模式扫描涵盖主代码及modules，具体候选已追到实际调用链。没有网络事实、依赖升级建议、未测包体结论或源码修改；性能发现一律plan。其他四个section的0表示在上述静态抽样范围内已查未发现可成立问题，不是线上性能保证。
- 发现数：1

## 候选 findings

### COR-0B445 · [中] [u01] — 同时刷新同一本书的目录时，读者可能得到两次结果混在一起的章节列表。

- 简述：同时刷新同一本书的目录时，读者可能得到两次结果混在一起的章节列表。
- 详细问题：refreshToc删除、插入目录与更新书籍未置于同一事务
- 专家 / section：correctness / data-integrity
- 位置：`app/src/main/java/io/legado/app/api/controller/BookController.kt:165`
- 置信度：high · kind：plan
- 证据：BookController.kt:151-154及159-167先在事务外获取toc，再依次执行delByBook、insert、bookDao.update；BookChapterDao.kt:51-58是两个独立DAO写方法，没有组合事务。ReaderProvider.kt:114-135直接分派refreshToc，无串行保护。静态交错示例：同书请求A取得100章、B取得90章，A删除→B删除→A插100章→B插90章；BookChapter.kt:33-36的url/bookUrl主键和bookUrl/index唯一索引只替换0..89，保留A的90..99，数据库成为100章混合快照，与B更新的书籍元数据不一致。删除后插入失败也不能回滚到旧目录。未实跑该交错。
- 影响：并发客户端或前后台刷新可持久化混合目录；读者还可能在删除与插入之间看到空目录。更新失败时旧目录已被提交删除。
- 修复摘要：保留事务外网络解析，将同一本书的目录整体替换与相关书籍字段更新放入一个数据库事务。
- 修复文件：app/src/main/java/io/legado/app/api/controller/BookController.kt、app/src/main/java/io/legado/app/data/dao/BookChapterDao.kt
- 建议测试：待新增：同书100章和90章两个刷新结果交错提交后，只允许一个完整快照。；待新增：删除之后注入插入异常，旧目录和书籍元数据应整体回滚。；待运行：./gradlew test及相关Room仪器测试。

### COR-FD52A · [中] [u12] — 更换底栏图标后即使取消编辑，原来保存的图片也可能已经被替换。

- 简述：更换底栏图标后即使取消编辑，原来保存的图片也可能已经被替换。
- 详细问题：图标选择直接覆盖正式配置资产，取消草稿无法撤销
- 专家 / section：correctness / state
- 位置：`app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageActivity.kt:61`
- 置信度：high · kind：plan
- 证据：NavigationBarManageViewModel.kt:89-95的startEdit保留原id，clearDraft仅将内存草稿设null。NavigationBarManageActivity.kt:55-64以draft.id和固定的itemKey_state.extension计算正式目录文件，FileOutputStream(file)在确认保存前截断写入。NavigationBarManageScreen.kt:176-186将取消直接绑定clearDraft。复现条件：先保存带PNG自定义图标的配置，再编辑同一项选择另一张PNG后取消；两次路径相同，已保存配置仍指向该路径，但原图片字节被覆盖，重新加载或重启后显示新图片。未在设备实跑。
- 影响：用户以为取消了修改，但旧图标已不可恢复；复制中途失败时还可能损坏原资产。
- 修复摘要：为编辑会话隔离图标资产，只有保存成功后才提交到正式配置。
- 修复文件：app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageActivity.kt、app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageViewModel.kt
- 建议测试：待新增：取消更换PNG后，旧配置引用文件的内容摘要保持不变。；待新增：保存后新图片生效；读取流中途抛错不破坏旧图片。；待运行：相关ViewModel及Android文件选择回归。

### COR-06337 · [中] [u12] — 把自己导出的底栏配置再次导入，可能让配置列表因重复条目身份而无法正常显示。

- 简述：把自己导出的底栏配置再次导入，可能让配置列表因重复条目身份而无法正常显示。
- 详细问题：导入既有自定义底栏配置保留id并追加，破坏列表唯一键
- 专家 / section：correctness / edge-cases
- 位置：`app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageViewModel.kt:241`
- 置信度：high · kind：plan
- 证据：NavigationBarManageViewModel.kt:187-188直接导出config.toJson，225-243导入时只在id以builtin_开头才生成新id，自定义id被保留后allConfigs.add(config)、persist、reloadItems。NavigationBarConfig.kt:300-305按原列表保存，254-277按原数组加载，均不按id去重。NavigationBarManageScreen.kt:223-226使用itemKey={it.id}，DayNightPager.kt:178-191直接传给LazyColumn.items的key。复现输入：导出当前标签内id为custom_123的现有自定义配置，把该JSON复制回剪贴板并导入；状态立即有两个相同id，Compose列表唯一键契约被破坏，并已持久化。未实跑UI。
- 影响：常见的配置备份回导操作会引入重复键，列表可能抛重复key异常，且按id编辑、应用、删除无法准确定位单个条目。
- 修复摘要：明确同id导入应覆盖还是复制，并在入库前保证配置id唯一。
- 修复文件：app/src/main/java/io/legado/app/ui/config/navigationbar/NavigationBarManageViewModel.kt、app/src/main/java/io/legado/app/help/config/NavigationBarConfig.kt
- 建议测试：待新增：导入当前已有custom id的JSON后，所有展示项id仍唯一。；待新增：旧存储含重复id时可打开、应用和删除配置。；待运行：配置管理Compose仪器回归。

### COR-AFDE9 · [中] [u07] — 使用Cronet重发上传数据时，可重复发送的内容反而被拒绝，一次性内容却会被错误地再次读取。

- 简述：使用Cronet重发上传数据时，可重复发送的内容反而被拒绝，一次性内容却会被错误地再次读取。
- 详细问题：两个上传提供器将isOneShot校验反写，大文件rewind还缺少完成通知
- 专家 / section：correctness / contracts
- 位置：`app/src/main/java/io/legado/app/lib/cronet/BodyUploadProvider.kt:56`
- 置信度：high · kind：plan
- 证据：BodyUploadProvider.kt:55-59的rewind执行check(body.isOneShot())，LargeBodyUploadProvider.kt:64-68相同；这使默认isOneShot=false的可重放RequestBody必然抛异常，而isOneShot=true允许再次body.writeTo。CronetHelper.kt:98-105把两种provider注册给Cronet，分别覆盖32KiB阈值两侧。LargeBodyUploadProvider.rewind没有调用onRewindSucceeded/onRewindError，且未重建旧Pipe。契约验证：OkHttp RequestBody.isOneShot=true代表最多writeTo一次，默认false（已核对官方API文档）；Cronet UploadDataProvider.rewind必须通过sink完成一次回调。可用可重放body+记录sink直接调用rewind构造确定性回归；本轮没有运行。官方参考：https://developer.android.com/develop/connectivity/cronet/reference/org/chromium/net/UploadDataProvider 。
- 影响：在Cronet要求重放上传体的路径上，普通body被错误拒绝；大文件可能一直等不到重放完成，一次性流还会被二次消费。并非断言所有重定向都会触发该方法。
- 修复摘要：按一次性请求体语义拒绝不可重放内容，并完整实现Cronet重放状态机。
- 修复文件：app/src/main/java/io/legado/app/lib/cronet/BodyUploadProvider.kt、app/src/main/java/io/legado/app/lib/cronet/LargeBodyUploadProvider.kt
- 建议测试：待新增：默认isOneShot=false的body重放成功且输出与首次一致。；待新增：isOneShot=true不再二次writeTo，并且sink收到明确错误。；待新增：大于32KiB的body重放回调恰好一次且无旧Pipe残留。

### SEC-6E4B4 · [高] [u01] — 手机上其他应用无需授权就能读取阅读数据并修改或删除书源。

- 简述：手机上其他应用无需授权就能读取阅读数据并修改或删除书源。
- 详细问题：导出的ReaderProvider没有权限保护和调用者校验，可直接读写书架、书源及阅读内容
- 专家 / section：security / authz
- 位置：`app/src/main/java/io/legado/app/api/ReaderProvider.kt:78`
- 置信度：high · kind：plan
- 证据：app/src/main/AndroidManifest.xml:740-745声明ReaderProvider enabled=true、exported=true，未设置android:permission/readPermission/writePermission。ReaderProvider.kt:60-68的delete直接调用BookSourceController.deleteSources(selection)；78-103的insert按URI直接调用saveSource/saveBook/saveBookProgress；114-137的query直接返回sources、bookshelf和getBookContent，没有Binder UID或checkCallingPermission检查。BookSourceController.kt:24-33将外部json转成BookSource后直接appDb.bookSourceDao.insert。触发：普通第三方Android应用通过ContentResolver.query(content://<applicationId>.readerProvider/bookSources/query)读取，或向bookSource/insert插入含json的ContentValues，再向bookSources/delete传递JSON列表；无需启用Web服务或取得Web token。现有ReaderProviderRoutingTest仅验证本应用路由，不构成跨UID授权检查。
- 影响：任意同设备应用可导出书架、来源配置及缓存正文，篡改阅读进度或删除书源；书源可包含后续会执行的脚本，因此还能植入不受用户确认的规则。这里未声称已在设备复现代码执行。
- 修复摘要：给跨应用接口建立明确的授权边界，并兼容已授权集成。
- 修复文件：app/src/main/AndroidManifest.xml、app/src/main/java/io/legado/app/api/ReaderProvider.kt、app/src/androidTest/java/io/legado/app/api/ReaderProviderRoutingTest.kt
- 建议测试：普通第三方UID调用所有Provider路由应被拒绝，数据库内容不变。；允许的调用者仍能使用明确授权路由；Web token不能隐式授予Provider权限。

### SEC-20F12 · [高] [u01] — 书源登录页遇到伪造证书仍继续打开，网络攻击者可冒充网站窃取登录信息。

- 简述：书源登录页遇到伪造证书仍继续打开，网络攻击者可冒充网站窃取登录信息。
- 详细问题：WebView登录和多处内置浏览器无条件proceed，证书失效时仍接受远端页面
- 专家 / section：security / browser
- 位置：`app/src/main/java/io/legado/app/ui/login/WebViewLoginFragment.kt:184`
- 置信度：high · kind：plan
- 证据：WebViewLoginFragment.kt:199-202通过source.loginUrl构造absoluteUrl并currentWebView.loadUrl(absoluteUrl, viewModel.headerMap)，125-149的客户端在页面开始/结束时将CookieManager.getCookie(url)写入CookieStore；179-184的onReceivedSslError无条件handler?.proceed()，不检查error或AppConfig.unsafeSsl。相同放行见ui/widget/dialog/BottomWebViewDialog.kt:854-860、ui/rss/read/ReadRssActivity.kt:1097-1103、ui/browser/WebViewActivity.kt:650-656、help/http/BackstageWebView.kt:223-228。触发：用户在不可信Wi-Fi经书源登录入口访问HTTPS站点，链路攻击者提供不受信任证书并替换登录页面；SSL错误回调直接继续加载。证据为可达代码分支，未做真实设备MITM实验。
- 影响：HTTPS登录页无法保证服务端真实性，密码、提交表单和会话Cookie可能被链路攻击者获取或替换；敏感登录流没有额外用户同意步骤。
- 修复摘要：所有敏感WebView默认取消证书错误，统一管理必要的例外。
- 修复文件：app/src/main/java/io/legado/app/ui/login/WebViewLoginFragment.kt、app/src/main/java/io/legado/app/ui/widget/dialog/BottomWebViewDialog.kt、app/src/main/java/io/legado/app/ui/rss/read/ReadRssActivity.kt、app/src/main/java/io/legado/app/ui/browser/WebViewActivity.kt、app/src/main/java/io/legado/app/help/http/BackstageWebView.kt、app/src/main/java/io/legado/app/ui/book/read/ReadWebSearchPanel.kt
- 建议测试：自签名、过期、错误主机名页面不得提交表单或进入已加载状态。；系统信任链正确的书源登录、RSS页面和后台抓取正常。

### SEC-8909A · [中] [u04] — 首次启用Web服务而未另开认证时，同网络的人可以下载备份和改动书源。

- 简述：首次启用Web服务而未另开认证时，同网络的人可以下载备份和改动书源。
- 详细问题：局域网HTTP和WebSocket管理服务默认关闭鉴权，敏感接口直接开放
- 专家 / section：security / auth
- 位置：`app/src/main/java/io/legado/app/help/config/AppConfig.kt:765`
- 置信度：medium · kind：plan
- 证据：AppConfig.kt:764-767的webServiceAuthEnabled读取默认false；HttpServer.kt:27为NanoHTTPD(port)，45-46在认证关闭时直接return null；117-131暴露保存/删除书源、书籍和规则等操作，148-150直接返回BackupController.backup()。WebSocketServer.kt:9、13-20同样仅在开关为true时检查token；BookSourceDebugWebSocket.kt:46-66接受tag/key并Debug.startDebug。触发条件：用户启动WebService，未主动打开认证开关，攻击者可访问手机服务端口；GET /backup或POST /saveBookSource不需token。依赖局域网连通和服务启用，未声称所有安装默认都在监听。
- 影响：启用远程控制功能的用户可能在未理解认证默认值时把备份、书源和写操作暴露给同网设备；恶意网页也可利用反射Origin的CORS扩大攻击面，但未实测浏览器私网访问策略。
- 修复摘要：启用网络服务前默认要求配对认证，并显式处理旧用户迁移。
- 修复文件：app/src/main/java/io/legado/app/help/config/AppConfig.kt、app/src/main/java/io/legado/app/service/WebService.kt、app/src/main/java/io/legado/app/web/HttpServer.kt、app/src/main/java/io/legado/app/web/WebSocketServer.kt、app/src/main/java/io/legado/app/ui/config/OtherConfigFragment.kt
- 建议测试：全新配置启动后，备份、来源读写、搜索和调试接口均拒绝缺失或错误token。；旧配置迁移与用户主动选择的兼容模式行为明确，正确配对仍可用。

### SEC-294FA · [中] [u01] — 默认发布构建使用仓库中自带的签名文件和公开口令，取得仓库的人也可生成同签名安装包。

- 简述：默认发布构建使用仓库中自带的签名文件和公开口令，取得仓库的人也可生成同签名安装包。
- 详细问题：Release签名配置自动回退到随仓库提供的keystore及明文口令
- 专家 / section：security / secrets
- 位置：`app/build.gradle:81`
- 置信度：medium · kind：plan
- 证据：app/build.gradle:81-85将bundledReleaseStoreFile设为.github/workflows/legado.jks，未传RELEASE_STORE_FILE时回退到该文件，并为alias/password设置仓库内明文默认值；166-168在文件存在时release直接signingConfig = signingConfigs.myConfig。文件枚举确认.github/workflows/legado.jks存在。.github/workflows/release.yml:85-88直接执行assemble${product}Release，所读发布步骤没有传独立签名参数。触发：克隆含该keystore的仓库，在未指定私有RELEASE_*参数时构建发布包，发布签名使用共享材料。尚未解锁keystore或对线上APK比对证书，因此不宣称线上用户已能被覆盖安装。
- 影响：默认本地/工作流发布产物的签名身份可能由所有仓库持有者共享；如果实际分发包也使用该身份，攻击者可签署伪造更新。实际线上证书和keystore私钥有效性需进一步核验。
- 修复摘要：Release必须显式使用受保护签名材料，梳理既有分发证书迁移。
- 修复文件：app/build.gradle、.github/workflows/release.yml、.github/workflows/test.yml
- 建议测试：无RELEASE_*配置时Release任务应拒绝生成可发布签名包。；正式渠道APK证书与受保护签名身份一致，未出现口令或私钥日志泄露。

### SEC-E529B · [中] [u03] — 导入恶意压缩包时，特定相邻目录名可能绕过目录边界检查并写出目标目录。

- 简述：导入恶意压缩包时，特定相邻目录名可能绕过目录边界检查并写出目标目录。
- 详细问题：ZIP解压使用字符串startsWith判断规范路径，目录名前缀相同即可绕过边界
- 专家 / section：security / uploads
- 位置：`app/src/main/java/io/legado/app/utils/compress/ZipUtils.kt:252`
- 置信度：high · kind：direct
- 证据：ZipUtils.kt:249-253把entry.name拼接到dir后取canonicalPath，再用entryFile.canonicalPath.startsWith(dir.canonicalPath)判断；没有追加文件分隔符或使用Path.startsWith。若dir为/files/backup、entry为../backup2/payload，则规范路径为/files/backup2/payload，字符串仍以/files/backup开头而被接受。Restore.kt:163-183把用户选择或共享的备份复制到Backup.zipFilePath后调用ZipUtils.unZipToPath(zipFile, Backup.backupPath)；AppearanceKitImporter.kt:182、223、271、332和多个主题/模板导入器也把可导入ZIP解压到应用目录。触发：攻击者提供含有相邻目录前缀路径的ZIP并诱导用户导入；未执行设备写入复现。
- 影响：恶意导入包可能覆盖备份目录旁边的应用配置或资源，造成配置篡改、数据破坏或后续加载非预期文件；具体可写目标取决于设备目录布局和导入入口。
- 修复摘要：按真正的路径组件边界校验ZIP条目，并限制导入文件类型与总量。
- 修复文件：app/src/main/java/io/legado/app/utils/compress/ZipUtils.kt、app/src/main/java/io/legado/app/help/storage/Restore.kt、app/src/main/java/io/legado/app/help/config/AppearanceKitImporter.kt
- 建议测试：解压到/foo/backup时，../backup2/x和绝对路径条目必须拒绝。；合法嵌套目录仍能导入，条目/大小上限生效。

### MNT-2EFA4 · [中] [u01] — 三个源控制器各自重复解析、校验并写入 JSON，规则变化容易只改到其中一处。

- 简述：三个源控制器各自重复解析、校验并写入 JSON，规则变化容易只改到其中一处。
- 详细问题：书源、订阅源和替换规则控制器复制相同的输入处理流程
- 专家 / section：maintainability / simplify
- 位置：`app/src/main/java/io/legado/app/api/controller/BookSourceController.kt:25`
- 置信度：high · kind：plan
- 证据：BookSourceController.kt:25-38 先检查空值、GSON.fromJsonObject、再检查必填字段并调用 DAO；RssSourceController.kt:25-37 复制同一流程但错误文案略有差异；ReplaceRuleController.kt:25-36 也复制空值/反序列化/DAO写入结构。三者均由 ReaderProvider.kt:82-101 分派。
- 影响：新增字段校验、统一错误格式或批量写入策略时需要同步修改多个控制器；当前错误文案已出现“数据不能为空/数据为空”和“转换源失败”差异，后续 API 行为容易漂移。
- 修复摘要：抽出保持各实体校验差异的通用 JSON 解析/结果包装边界，减少控制器中的重复编排。
- 修复文件：app/src/main/java/io/legado/app/api/controller/BookSourceController.kt、app/src/main/java/io/legado/app/api/controller/RssSourceController.kt、app/src/main/java/io/legado/app/api/controller/ReplaceRuleController.kt、app/src/main/java/io/legado/app/api/ReaderProvider.kt
- 建议测试：覆盖 null、畸形 JSON、字段缺失和成功保存的三类控制器测试。；覆盖 ReaderProvider 对 book/rss 路由的现有回归测试。

### MNT-579D4 · [中] [u10] — 分页数据源接口直接从全局 ReadBook 取页码，使排版和阅读视图依赖隐式单例状态。

- 简述：分页数据源接口直接从全局 ReadBook 取页码，使排版和阅读视图依赖隐式单例状态。
- 详细问题：DataSource 的 pageIndex 默认实现读取 ReadBook 全局状态
- 专家 / section：maintainability / coupling
- 位置：`app/src/main/java/io/legado/app/ui/book/read/page/api/DataSource.kt:8`
- 置信度：high · kind：plan
- 证据：DataSource.kt:3 导入 ReadBook，:8 的 pageIndex 默认 getter 直接返回 ReadBook.durPageIndex；ReadView.kt:62 实现 DataSource，而 PageFactory.kt:3-17、TextChapterLayout.kt 等排版组件通过 DataSource 协作。该接口没有页码参数或显式状态提供者。
- 影响：排版、翻页和单元测试无法仅凭 DataSource 实例重放页码，必须先设置共享 ReadBook；并行预览、旋转重建或未来多阅读会话会扩大隐式状态耦合，改变全局字段时还要联动所有实现。
- 修复摘要：把当前页码改为阅读会话/数据源的显式状态，保留现有翻页顺序和 ReadBook 持久化副作用。
- 修复文件：app/src/main/java/io/legado/app/ui/book/read/page/api/DataSource.kt、app/src/main/java/io/legado/app/ui/book/read/page/api/PageFactory.kt、app/src/main/java/io/legado/app/ui/book/read/page/ReadView.kt、app/src/main/java/io/legado/app/ui/book/read/page/provider/TextChapterLayout.kt
- 建议测试：新增无 Android 全局状态的 DataSource/pageIndex 单元测试。；运行阅读翻页和章节切换回归测试；本报告未执行。

### MNT-EE1A1 · [低] [u07] — ALiYun 对象只有空的 getToken 占位方法，项目内没有调用或文档入口。

- 简述：ALiYun 对象只有空的 getToken 占位方法，项目内没有调用或文档入口。
- 详细问题：阿里云库留下无行为的公开占位 API
- 专家 / section：maintainability / cleanup
- 位置：`app/src/main/java/io/legado/app/lib/aliyun/ALiYun.kt:3`
- 置信度：medium · kind：plan
- 证据：ALiYun.kt:3-9 仅声明 object ALiYun 与空函数 getToken()；对 app/src 范围的符号搜索只返回该声明，没有调用点、测试或文档引用，属于 LIKELY_DEAD（公开符号仍可能被外部脚本/第三方调用，不能直接删除）。
- 影响：维护者会误以为存在可用的阿里云令牌能力，调用后却没有返回值；占位 API 还会阻碍依赖和功能清理的判断。
- 修复摘要：确认是否有外部兼容需求后，将占位 API 移除或改为明确的未实现契约并记录归属。
- 修复文件：app/src/main/java/io/legado/app/lib/aliyun/ALiYun.kt、modules/rhino/src/main/java/com/script/rhino/ScriptPermissionAccess.kt
- 建议测试：若删除，运行编译与符号引用检查；若保留，补 getToken 契约测试。

### MNT-D335F · [低] [u01] — Provider 枚举和分派保留了 SaveBookProgress，但没有任何 URI 注册，代码路径不可达。

- 简述：Provider 枚举和分派保留了 SaveBookProgress，但没有任何 URI 注册，代码路径不可达。
- 详细问题：ReaderProvider 的 SaveBookProgress 分支与路由表脱节
- 专家 / section：maintainability / cleanup
- 位置：`app/src/main/java/io/legado/app/api/ReaderProvider.kt:22`
- 置信度：high · kind：plan
- 证据：ReaderProvider.kt:22-26 的 RequestCode 包含 SaveBookProgress；:32-49 的 sMatcher.addURI 列表没有任何对应 progress 路径；:78-109 的 insert when 仍保留 RequestCode.SaveBookProgress 分支。未知 URI 在 :79 直接返回 null，因此外部无法得到该分支。
- 影响：路由能力的唯一事实来源分散在枚举、注册表和分派三处，维护者可能误判“保存阅读进度”已对外开放；新增或删除路由时还要排查不可达分支，增加 API 漂移成本。
- 修复摘要：明确该能力是否属于 Provider 契约，并让枚举、URI 注册和分派保持一致。
- 修复文件：app/src/main/java/io/legado/app/api/ReaderProvider.kt、app/src/main/java/io/legado/app/api/controller/BookController.kt
- 建议测试：覆盖已注册和未知 URI 的 insert/query/delete 行为；本报告未执行。

### MNT-E1B1D · [低] [u02] — 视频设置弹窗携带 Context 和空回调接口，但实现完全不使用它们，造成误导性的构造 API。

- 简述：视频设置弹窗携带 Context 和空回调接口，但实现完全不使用它们，造成误导性的构造 API。
- 详细问题：视频 SettingsDialog 保留未使用的 context 与空 CallBack
- 专家 / section：maintainability / simplify
- 位置：`app/src/main/java/io/legado/app/ui/video/config/SettingsDialog.kt:7`
- 置信度：high · kind：plan
- 证据：SettingsDialog.kt:7 声明 private val context 与 callBack，:11-15 的 DialogContent 只调用 VideoSettingsContent(onDismiss)，不读取二者；:17-18 的 CallBack 接口为空。源码调用点 VideoPlayerActivity.kt:109、:786 与 VideoPlayer.kt:647 仅传入 Activity/默认 null，且未提供回调行为。
- 影响：调用者需要理解并实现无效的 callback 类型，构造函数暗示存在上下文/回调依赖却无法传递任何设置结果；未来修改设置时容易沿用错误扩展点。
- 修复摘要：删除未使用参数和空接口，或把真正需要的设置结果回调设计成明确的单向事件。
- 修复文件：app/src/main/java/io/legado/app/ui/video/config/SettingsDialog.kt、app/src/main/java/io/legado/app/ui/video/VideoPlayerActivity.kt、app/src/main/java/io/legado/app/ui/video/player/VideoPlayer.kt
- 建议测试：覆盖设置弹窗打开、保存和关闭；本报告未执行。

### PRF-9990E · [低] [u04] — 缓存较多章节的音视频书籍在统计缓存或打开章节列表时，会重复翻查同一份清单并读取本可跳过的文件。

- 简述：缓存较多章节的音视频书籍在统计缓存或打开章节列表时，会重复翻查同一份清单并读取本可跳过的文件。
- 详细问题：媒体缓存批量核对逐章线性搜索清单，且sequenceOf参数提前执行文件兜底读取
- 专家 / section：perf / hot-path
- 位置：`app/src/main/java/io/legado/app/help/book/CacheManifestHelper.kt:240`
- 置信度：high · kind：plan
- 证据：静态证据C：CacheManifestHelper.kt:240 val recorded = manifest?.let { manifestMediaUrl(it, chapter) }；:241 return sequenceOf(chapter.resourceUrl, recorded, contentMediaUrl(book, chapter))；:258-261 contentMediaUrl执行file.isFile及file.readText()；:266-267 manifest.chapters.firstOrNull { it.index == chapter.index } ?: manifest.chapters.firstOrNull { it.url == chapter.url }。调用链：CacheManageViewModel.kt:145-153 load -> fillCacheInfo，:220-221 calcCacheInfo -> countCachedMediaChapters，:311-317遍历manifest.chapters，:347-355 -> cachedMediaUrl；章节弹窗:447 mergeResourceUrls后:459-466又逐章判定；CacheManifestHelper.kt:453-454 mergeResourceUrls本身逐章调用cachedMediaUrl。StorageCalculator.kt:205-207和CacheViewModel.kt:109-112也批量调用。规模/公式：对有n个唯一索引、顺序相同且全部已缓存的清单，一轮需要sum(1..n)=n(n+1)/2次索引比较；章节弹窗的两轮为n(n+1)。即使resourceUrl已经可用，每次仍先求值contentMediaUrl；有旧版正文缓存时增加n次文件读取（新媒体缓存不落正文时仍有n次文件存在性检查）。n=1000是建议验证夹具、不是scope中的用户数据：单轮500500次比较，弹窗两轮1001000次比较。scope仅含代码文件规模，未提供实际章节数量，未测设备耗时，故严重度保守标为low。
- 影响：媒体缓存管理、存储统计、章节弹窗和清单刷新随单书章节数平方增长；打开章节弹窗时两轮重复核对，增加后台CPU与磁盘访问，使缓存状态填充和章节呈现等待变长。没有证据声称必然ANR、秒级卡顿或内存溢出。
- 修复摘要：为每次批量核对建立共享索引，并把文件兜底改为前面地址均不可用时才执行。
- 修复文件：app/src/main/java/io/legado/app/help/book/CacheManifestHelper.kt、app/src/main/java/io/legado/app/ui/book/storage/CacheManageViewModel.kt、app/src/main/java/io/legado/app/help/storage/StorageCalculator.kt、app/src/main/java/io/legado/app/ui/book/cache/CacheViewModel.kt
- 建议测试：1000章全部命中的批量核对：清单匹配从500500次线性比较降为一次O(n)建表加n次查找；1000->10000章的操作数应近似10倍而非100倍。；当前resourceUrl均命中时，contentMediaUrl调用数和正文文件读取数均应为0；清单命中时同样不读正文。；旧正文兜底、URL迁移、章节改名、无清单和部分缓存条件下，缓存判定结果必须与原行为一致。；实施后运行gradle test和./gradlew test，并在真实设备记录章节弹窗和缓存统计p95；本报告未执行这些测试。

## 转交 deferred

- 没有跨专家转交项。

## 机器提示（仅供参考）

- 没有检测到明显的跨专家重复候选。

## 交给主编

1. 读本文件与原始 handoff；不要只依赖机器提示。
2. 合并重复项，保留最可信的证据；被合并的 ID 记入 verdict.dropped。
3. 写 `verdict.json`（schemaVersion 2、findings、coverage、dropped），再写 `report.md`。
4. `latest` 由 `verdict.mjs` 在默认五专家完整且 contract 通过后自动发布；不要手动复制。
5. 工作区根目录：`C:\Legado_Max`；运行目录：`C:/Legado_Max/.logistics/runs/20261202-045203-cc890b-master`。
