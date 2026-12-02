# 可维护性审查报告

本报告覆盖 scope.json 中的全部 12 个单元。每个单元至少读取 30 个文件，并包含该单元全部 core 路径；大文件采用有界片段读取。审查仅提出可维护性问题，不修改源码。

## 覆盖单元

- **u01 其他模块（app）**：sampled，读取 30 个文件；核心文件全部包含。
- **u02 其他模块（app） 2**：sampled，读取 30 个文件；核心文件全部包含。
- **u03 其他模块（app） 3**：sampled，读取 30 个文件；核心文件全部包含。
- **u04 其他模块（app） 4**：sampled，读取 31 个文件；核心文件全部包含。
- **u05 其他模块（.androidpe、.claude、(root) 等） 2**：sampled，读取 30 个文件；核心文件全部包含。
- **u06 modules（小模块合集 121 文件）**：sampled，读取 30 个文件；核心文件全部包含。
- **u07 app (4/15)**：sampled，读取 30 个文件；核心文件全部包含。
- **u08 app (5/15)**：sampled，读取 30 个文件；核心文件全部包含。
- **u09 app (6/15)**：sampled，读取 30 个文件；核心文件全部包含。
- **u10 app (7/15)**：sampled，读取 30 个文件；核心文件全部包含。
- **u11 app (8/15)**：sampled，读取 30 个文件；核心文件全部包含。
- **u12 app (9/15)**：sampled，读取 30 个文件；核心文件全部包含。

## 发现项

### MNT-001｜三个源控制器各自重复解析、校验并写入 JSON，规则变化容易只改到其中一处。

- **详细问题**：书源、订阅源和替换规则控制器复制相同的输入处理流程
- **位置**：`app/src/main/java/io/legado/app/api/controller/BookSourceController.kt:25`
- **证据**：BookSourceController.kt:25-38 先检查空值、GSON.fromJsonObject、再检查必填字段并调用 DAO；RssSourceController.kt:25-37 复制同一流程但错误文案略有差异；ReplaceRuleController.kt:25-36 也复制空值/反序列化/DAO写入结构。三者均由 ReaderProvider.kt:82-101 分派。
- **影响**：新增字段校验、统一错误格式或批量写入策略时需要同步修改多个控制器；当前错误文案已出现“数据不能为空/数据为空”和“转换源失败”差异，后续 API 行为容易漂移。
- **修复**：抽出保持各实体校验差异的通用 JSON 解析/结果包装边界，减少控制器中的重复编排。
  - 步骤：先为三类单条保存记录缺失、JSON 格式错误、实体校验失败和成功写入的现有返回值。；提取只负责 null/解析/异常映射的通用辅助函数，实体必填校验仍由各控制器显式提供。；让 ReaderProvider 现有路由继续调用同一公开控制器入口，避免改变外部 ContentProvider 行为。；运行控制器单测和 Provider 路由测试，确认返回文案与 DAO 副作用保持不变。
  - 文件：app/src/main/java/io/legado/app/api/controller/BookSourceController.kt, app/src/main/java/io/legado/app/api/controller/RssSourceController.kt, app/src/main/java/io/legado/app/api/controller/ReplaceRuleController.kt, app/src/main/java/io/legado/app/api/ReaderProvider.kt
  - 验证：覆盖 null、畸形 JSON、字段缺失和成功保存的三类控制器测试。；覆盖 ReaderProvider 对 book/rss 路由的现有回归测试。

### MNT-002｜分页数据源接口直接从全局 ReadBook 取页码，使排版和阅读视图依赖隐式单例状态。

- **详细问题**：DataSource 的 pageIndex 默认实现读取 ReadBook 全局状态
- **位置**：`app/src/main/java/io/legado/app/ui/book/read/page/api/DataSource.kt:8`
- **证据**：DataSource.kt:3 导入 ReadBook，:8 的 pageIndex 默认 getter 直接返回 ReadBook.durPageIndex；ReadView.kt:62 实现 DataSource，而 PageFactory.kt:3-17、TextChapterLayout.kt 等排版组件通过 DataSource 协作。该接口没有页码参数或显式状态提供者。
- **影响**：排版、翻页和单元测试无法仅凭 DataSource 实例重放页码，必须先设置共享 ReadBook；并行预览、旋转重建或未来多阅读会话会扩大隐式状态耦合，改变全局字段时还要联动所有实现。
- **修复**：把当前页码改为阅读会话/数据源的显式状态，保留现有翻页顺序和 ReadBook 持久化副作用。
  - 步骤：先列出所有 DataSource 实现和 pageIndex 读取点，补充使用不同当前页的纯 JVM 测试夹具。；在 DataSource 或具体实现中注入 pageIndex/state provider，默认适配器暂时桥接 ReadBook 以保持行为。；逐步让 ReadView/PageFactory/排版调用使用注入状态，最后移除默认全局读取。；验证翻页、章节切换、旋转重建和保存进度行为与当前一致。
  - 文件：app/src/main/java/io/legado/app/ui/book/read/page/api/DataSource.kt, app/src/main/java/io/legado/app/ui/book/read/page/api/PageFactory.kt, app/src/main/java/io/legado/app/ui/book/read/page/ReadView.kt, app/src/main/java/io/legado/app/ui/book/read/page/provider/TextChapterLayout.kt
  - 验证：新增无 Android 全局状态的 DataSource/pageIndex 单元测试。；运行阅读翻页和章节切换回归测试；本报告未执行。

### MNT-003｜ALiYun 对象只有空的 getToken 占位方法，项目内没有调用或文档入口。

- **详细问题**：阿里云库留下无行为的公开占位 API
- **位置**：`app/src/main/java/io/legado/app/lib/aliyun/ALiYun.kt:3`
- **证据**：ALiYun.kt:3-9 仅声明 object ALiYun 与空函数 getToken()；对 app/src 范围的符号搜索只返回该声明，没有调用点、测试或文档引用，属于 LIKELY_DEAD（公开符号仍可能被外部脚本/第三方调用，不能直接删除）。
- **影响**：维护者会误以为存在可用的阿里云令牌能力，调用后却没有返回值；占位 API 还会阻碍依赖和功能清理的判断。
- **修复**：确认是否有外部兼容需求后，将占位 API 移除或改为明确的未实现契约并记录归属。
  - 步骤：检查发布文档、外部集成和历史版本是否把 ALiYun 当作公开 API。；若无兼容需求，删除对象及相关模块登记；若需保留，改为返回明确结果并补测试/文档。；在模块依赖清单中标注阿里云能力的真实实现位置，避免新调用继续依赖空方法。
  - 文件：app/src/main/java/io/legado/app/lib/aliyun/ALiYun.kt, modules/rhino/src/main/java/com/script/rhino/ScriptPermissionAccess.kt
  - 验证：若删除，运行编译与符号引用检查；若保留，补 getToken 契约测试。

### MNT-004｜Provider 枚举和分派保留了 SaveBookProgress，但没有任何 URI 注册，代码路径不可达。

- **详细问题**：ReaderProvider 的 SaveBookProgress 分支与路由表脱节
- **位置**：`app/src/main/java/io/legado/app/api/ReaderProvider.kt:22`
- **证据**：ReaderProvider.kt:22-26 的 RequestCode 包含 SaveBookProgress；:32-49 的 sMatcher.addURI 列表没有任何对应 progress 路径；:78-109 的 insert when 仍保留 RequestCode.SaveBookProgress 分支。未知 URI 在 :79 直接返回 null，因此外部无法得到该分支。
- **影响**：路由能力的唯一事实来源分散在枚举、注册表和分派三处，维护者可能误判“保存阅读进度”已对外开放；新增或删除路由时还要排查不可达分支，增加 API 漂移成本。
- **修复**：明确该能力是否属于 Provider 契约，并让枚举、URI 注册和分派保持一致。
  - 步骤：查阅现有客户端/文档确认是否需要对外暴露阅读进度路由。；若不属于契约，删除不可达枚举和 insert 分支并保留现有未知 URI 行为。；若属于契约，补 URI 注册、参数协议、返回语义和 Provider 回归测试，不能只恢复枚举分支。
  - 文件：app/src/main/java/io/legado/app/api/ReaderProvider.kt, app/src/main/java/io/legado/app/api/controller/BookController.kt
  - 验证：覆盖已注册和未知 URI 的 insert/query/delete 行为；本报告未执行。

### MNT-005｜视频设置弹窗携带 Context 和空回调接口，但实现完全不使用它们，造成误导性的构造 API。

- **详细问题**：视频 SettingsDialog 保留未使用的 context 与空 CallBack
- **位置**：`app/src/main/java/io/legado/app/ui/video/config/SettingsDialog.kt:7`
- **证据**：SettingsDialog.kt:7 声明 private val context 与 callBack，:11-15 的 DialogContent 只调用 VideoSettingsContent(onDismiss)，不读取二者；:17-18 的 CallBack 接口为空。源码调用点 VideoPlayerActivity.kt:109、:786 与 VideoPlayer.kt:647 仅传入 Activity/默认 null，且未提供回调行为。
- **影响**：调用者需要理解并实现无效的 callback 类型，构造函数暗示存在上下文/回调依赖却无法传递任何设置结果；未来修改设置时容易沿用错误扩展点。
- **修复**：删除未使用参数和空接口，或把真正需要的设置结果回调设计成明确的单向事件。
  - 步骤：确认 VideoSettingsContent 是否已有持久化/事件入口，记录当前 dismiss 和保存行为。；若无调用者依赖，简化构造为无参对话并更新三个调用点。；若需要通知播放器，定义具体事件/回调方法并补保存后的回归测试，避免保留空接口。
  - 文件：app/src/main/java/io/legado/app/ui/video/config/SettingsDialog.kt, app/src/main/java/io/legado/app/ui/video/VideoPlayerActivity.kt, app/src/main/java/io/legado/app/ui/video/player/VideoPlayer.kt
  - 验证：覆盖设置弹窗打开、保存和关闭；本报告未执行。

## 耦合度

审查范围覆盖 app API/controller、阅读分页、服务/定时任务、Web 前端、modules/book 与 modules/rhino，以及 debug/config UI。主要依赖方向是 UI/服务 → model/help/data，Web → api/store/router，ReaderProvider → controller；未在抽样中确认新的模块循环。已确认的维护成本耦合是 DataSource 默认 getter 直接读取 model.ReadBook 单例（MNT-002），以及 Provider 将 URI 注册、枚举和 controller 分派分散在同一类（MNT-004）。数据库与文件配置由 data/help/config 共享；修改阅读状态、备份结构或 Provider 契约通常需要联动多个层次文件，因而建议优先建立显式状态/路由契约。

## 抽样与未验证说明

本次是只读静态审查，不运行 Gradle、lint、设备或浏览器测试，也未宣称构建通过。scope.testCommands 中 `gradle test` 与 `./gradlew test` 均标记 not-run。搜索用于确认入口和调用者；ALiYun 仅发现声明，仍保留公开 API 兼容风险。

## 建议修复顺序

1. 先处理 MNT-001，统一三类控制器的解析/返回边界并用现有 Provider/控制器测试锁定行为。
2. 处理 MNT-002，先加显式 pageIndex 测试和兼容适配，再逐步降低对 ReadBook 单例的依赖。
3. 处理 MNT-004，先决定 Provider 是否公开阅读进度路由，再删除不可达分支或补齐完整契约。
4. 最后确认 MNT-003 的外部兼容性并清理占位 API，同时简化 MNT-005 的视频设置构造面。
