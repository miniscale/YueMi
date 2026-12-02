# 全应用架构与学习笔记索引

本目录用于理解阅读 Max 的全应用结构与核心流程；逐模块的长期设计说明见 [docs/architecture](../docs/architecture/README.md)，开发规则见 [docs/project-rules](../docs/project-rules/README.md)。

## 阅读边界与当前源码导航

- 本目录保留历史学习笔记、简化代码和改造构想，不是当前实现或 API 的契约。尤其是 `学习笔记/` 与 `专题分析/` 中的旧目录、调用示例、性能结论和未实现构想，应先与源码核对，不能据此判断功能已实现或缺陷仍存在。
- 当前数据库为 Room `AppDatabase` v103；版本、实体与迁移注册以 [AppDatabase.kt](../app/src/main/java/io/legado/app/data/AppDatabase.kt) 和 [DatabaseMigrations.kt](../app/src/main/java/io/legado/app/data/DatabaseMigrations.kt) 为准。
- Gradle 只包含 `:app`、`:modules:book`、`:modules:rhino`，见 [settings.gradle](../settings.gradle)。`modules/web` 是独立 pnpm/Vite 前端，并非 Gradle 子模块。
- `modules/book` 提供 EPUB/UMD 解析；MOBI 入口为 [MobiFile.kt](../app/src/main/java/io/legado/app/model/localBook/MobiFile.kt)，底层在 [lib/mobi](../app/src/main/java/io/legado/app/lib/mobi/)。PDF 入口为 [PdfFile.kt](../app/src/main/java/io/legado/app/model/localBook/PdfFile.kt)。
- JS 引擎是 HtmlUnit core-js（Rhino 分支），依赖声明见 [rhino/build.gradle](../modules/rhino/build.gradle)，版本见 [版本目录](../gradle/libs.versions.toml)；声明式规则与单文件 JS 书源分别从 [analyzeRule](../app/src/main/java/io/legado/app/model/analyzeRule/) 与 [jsSource](../app/src/main/java/io/legado/app/model/jsSource/) 阅读。
- UI 由 View/ViewBinding 与 Compose 并存；新代码按 [Compose 规范索引](../docs/project-rules/compose/README.md) 与 [协程规范](../docs/project-rules/coroutine-rules.md) 选择对应写法，不直接复制旧教程中的线程和事件处理代码。
- 启动、数据、阅读与网络入口：[App.kt](../app/src/main/java/io/legado/app/App.kt)、[data](../app/src/main/java/io/legado/app/data/README.md)、[ReadBook.kt](../app/src/main/java/io/legado/app/model/ReadBook.kt)、[analyzeRule](../app/src/main/java/io/legado/app/model/analyzeRule/)、[Web 服务](../app/src/main/java/io/legado/app/web/ReadMe.md)、[Web 前端](../modules/web/README.md)。构建与验证命令统一查 [工程手册](../docs/project-rules/build-commands.md)。

## 全应用概览与核心流程

- [架构总结](架构总结.md)
- [架构层次图](架构层次图.md)
- [架构图展示（HTML）](架构图展示.html)
- [模块依赖关系](模块依赖关系.md)
- [应用启动流程](应用启动流程.md)
- [数据库架构](数据库架构.md)
- [书源解析流程](书源解析流程.md)
- [阅读核心流程](阅读核心流程.md)
- [书籍缓存机制](书籍缓存机制.md)
- [网络请求架构](网络请求架构.md)
- [事件总线通信机制](事件总线通信机制.md)

## 专题分析（历史分析与构想）

以下文档保留原分析背景；带“方案”“构想”“缺失”“缺陷”的标题不表示当前仍待实现。当前设计应先查 [architecture 索引](../docs/architecture/README.md)。

- [上传历史界面模块详解](专题分析/上传历史界面模块详解.md)
- [下一页预加载构想](专题分析/下一页预加载构想.md)
- [书源导入存储架构](专题分析/书源导入存储架构.md)
- [书源导入存储架构图（HTML）](专题分析/书源导入存储架构图.html)
- [URL 访问记录功能架构图（HTML）](专题分析/URL访问记录功能架构图.html)
- [事件总线](专题分析/事件总线.md)
- [封面 HTML 预览离屏渲染方案](专题分析/封面HTML预览离屏渲染方案.md)
- [界面组件与主题系统](专题分析/界面组件与主题系统.md)
- [直链上传配置功能缺失](专题分析/直链上传配置功能缺失.md)
- [项目缺陷](专题分析/项目缺陷.md)

## 学习笔记（历史教程与资源）

- [项目学习指南](学习笔记/项目学习指南.md)
- [Legado Plus 模块学习指南](<学习笔记/Legado Plus 模块学习指南.md>)
- [小白循序渐进学习指南](学习笔记/小白循序渐进学习指南.md)
- [安卓小白学习](学习笔记/安卓小白学习.md)
- [安卓 APP 原有架构学习](学习笔记/安卓APP原有架构学习.md)
- [安卓 APP 更好的架构](学习笔记/安卓APP更好的架构.md)
- [Activity/Screen 架构模式](学习笔记/Activity_Screen架构模式.md)
- [Dialog 基础架构分类](学习笔记/Dialog基础架构分类.md)
- [Jetpack Compose 入门指南](学习笔记/Jetpack_Compose入门指南.md)
- [实体类和 ViewModel 学习](学习笔记/实体类和ViewModel学习.md)
- [Android Resource Note](学习笔记/Android_Resource_Note.md)
- [URL 访问记录功能学习记录](学习笔记/URL访问记录功能学习记录.md)
- [URL 访问记录功能架构学习](学习笔记/URL访问记录功能架构学习.md)
- [Gradle 命令](学习笔记/gradle命令.md)
- [响应式 UI 的学习资源](学习笔记/响应式UI的学习资源.md)
- [学习资源](学习笔记/学习资源.md)
- [阅读优化 Skills 使用](学习笔记/阅读优化SKills使用.md)
