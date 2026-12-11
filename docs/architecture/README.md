# docs/architecture 索引

> 本目录存放**长期有效**的模块架构说明、设计方案、技术笔记与测试/验证方法论——回答"这块现在是怎么做的 / 这类事该怎么做"。
> 与之相对：一次性改造方案 / 计划 / 根因分析归 [`docs/archive/`](../archive/)，项目级强制规范归 [`docs/project-rules/`](../project-rules/)。三者不要混。
> **维护约定（与 [docs/project-rules/README.md](../project-rules/README.md) 同理）**：新增文档后必须登记到本索引，不允许文件躺在目录里没人知道；遵循"文档是导航不是契约、以代码为准"。

## 一、模块架构与设计说明

> 想了解某个模块"现在是怎么设计的"，先查这张表。
> ⚠️ 本组包含已落地功能的设计说明与实现快照（并非 archive 历史方案），架构类文档会随代码演进滞后；发现与代码不符时一律**以代码为准**，并顺手修正或标注文档。

| 文件                                                               | 讲什么                                                                                               | 什么时候读                                                                |
| ------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------- |
| [MCP服务架构.md](./MCP服务架构.md)                                 | MCP 鉴权、协议分派、请求预算、标签一致性与服务生命周期                                               | 改 MCP 服务、工具及管理页时                                               |
| [mcp-api.md](./mcp-api.md)                                         | MCP 工具清单、连接认证与接口语义                                                                     | 对接 MCP 客户端、修改工具参数时                                           |
| [Web服务代码架构.md](./Web服务代码架构.md)                         | 内置 HTTP/WebSocket 服务的代码结构与路由                                                             | 改 `web/`、`api/` 或 WebSocket 端点前                                     |
| [数据安全与恢复边界.md](./数据安全与恢复边界.md)                   | 简介脚本隔离、主题包预算、恢复快照、编辑事务与缓存补偿、备份映射和时间线索引                         | 修改这些边界或运行对应回归时                                              |
| [backup-encryption.md](./backup-encryption.md)                     | LGBK2/LGBF2 备份加密布局、KDF 兼容边界、旧格式只读和三出口密码策略                                   | 改备份加密、敏感字段、恢复兼容或导出入口时                                |
| [后台WebJs与网络回退边界.md](./后台WebJs与网络回退边界.md)         | 静态 DOM 规则宿主、敏感桥隔离、跨引擎安全回退与未完成的设备验收                                      | 修改 WebJs、Cronet、共享封面缓存及首页选择查询时                          |
| [cookie-management-design.md](./cookie-management-design.md)       | Cookie 管理设计（存储、作用域、随请求携带）                                                          | 动网络层 Cookie 逻辑、排查登录态问题时                                    |
| [cache-management.md](./cache-management.md)                       | 文件缓存容量与并发、内存有效期、正则编译模式隔离及回归验证                                           | 修改 `ACache`、`CacheManager` 或 `RegexCache` 时                          |
| [audio-playback-concurrency.md](./audio-playback-concurrency.md)   | 音频播放选择 key、URL 加载去重、播放器绑定、进度保存与旧请求隔离                                     | 修改 `AudioPlay`、`AudioPlayService` 或音频进度回归测试时                 |
| [native-review-card.md](./native-review-card.md)                   | 原生评论卡片 v1 协议、Canvas 排版、SVG 回退与验证                                                    | 改 nativeCard、评论卡片图片加载或排版时                                   |
| [review-card-settings-design.md](./review-card-settings-design.md) | 评论与气泡设置说明：显示入口、独立卡片样式与主题迁移；书源草稿测试已移除，附历史离线原型             | 设计神评／作家说等卡片配置或整合阅读／气泡／书源／主题入口前              |
| [native-paragraph-review.md](./native-paragraph-review.md)         | 正文段评原生底部弹窗、主子评论同卡、书源协议、生命周期与旧页面回退                                   | 改段评气泡点击、评论分页/回复/媒体或书源桥接时                            |
| [rhino-initialization.md](./rhino-initialization.md)               | Rhino 冷启动初始化顺序、包装器注册与并发回归                                                         | 修改引擎初始化或排查段评、登录共同卡死时                                  |
| [shared-image-viewer.md](./shared-image-viewer.md)                 | 全局原图查看器、来源兼容、分块解码与文件租约生命周期                                                 | 改 `PhotoDialog`、段评原图预览或公共图片查看组件时                        |
| [highlight-rule-architecture.md](./highlight-rule-architecture.md) | 正文高亮规则架构                                                                                     | 改高亮匹配 / 段落气泡渲染相关代码时                                       |
| [rss-debug-design.md](./rss-debug-design.md)                       | 订阅源（RSS）调试功能的设计与实现结构                                                                | 动 `ui/rss/source/debug/` 或对照书源调试能力时                            |
| [TextMenuCustomization.md](./TextMenuCustomization.md)             | 阅读页文本选择菜单项自定义功能说明                                                                   | 改正文选择菜单、菜单 ID 与 `res/menu/` 映射时                             |
| [日志体系与选型说明.md](./日志体系与选型说明.md)                   | 项目内 5 个日志入口（android.util.Log / DebugLog / LogUtils / TimberLog / AppLog）的去向、开关与选型 | 想知道某行日志会出现在 logcat / 文件 / 日志页哪一处、或新写日志该用哪个时 |

## 二、测试与验证方法论

> 端到端 / 真机验证的操作手册与选型，配合强制规范 [docs/project-rules/e2e-testing-rules.md](../project-rules/e2e-testing-rules.md) 与 [docs/project-rules/testing.md](../project-rules/testing.md) 使用。

| 文件                                                               | 讲什么                                                                                              | 什么时候读                                                       |
| ------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------- |
| [Web服务端到端测试方法.md](./Web服务端到端测试方法.md)             | 内置 Web 服务（传书/备份/书架接口）三层 E2E 验证的操作手册与坑                                      | 改动 Web 服务行为代码后做回归验证（规范见 e2e-testing-rules.md） |
| [adb免点击验证数据驱动功能.md](./adb免点击验证数据驱动功能.md)     | 非 Web 的"数据驱动 + 有内部调试页/logcat 锚点"功能，用 adb 免点击验证（书源/JS 调试页），含现成脚本 | 验证 Rhino JS 引擎、书源解析规则、调试页报错渲染等               |
| [E2E测试概念与自动化框架选型.md](./E2E测试概念与自动化框架选型.md) | E2E 在测试体系的定位、Espresso/UIA/Maestro/Playwright 选型与接入建议                                | 讨论"要不要 / 用什么框架把 E2E 自动化进 CI"时                    |
| [JVM探针测试方法.md](./JVM探针测试方法.md)                         | 本地 JVM 一次性"量尺"测试：不装 APK 跑两段候选代码量化差距并断言等价                                | 优化解析/性能、想在真机前快速验证"改动是否等价 / 快了多少"时     |

## 三、工程 / 构建技术笔记

| 文件                                                                     | 讲什么                                                                                                        | 什么时候读                                                                                   |
| ------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------- |
| [ci-build-parallel-and-r8-notes.md](./ci-build-parallel-and-r8-notes.md) | CI 打包并发控制（Actions Matrix）与 R8 混淆的决策背景笔记                                                     | 调 `.github/workflows/` 并发、排查混淆问题时（实配以 workflow 与 `proguard-rules.pro` 为准） |
| [android-lint-门禁与提速.md](./android-lint-门禁与提速.md)               | Android Lint 门禁机制、范围自适应（`lintResolveScope()`/`-PlintFast`）、排障实录与"为什么慢/怎么真能快"的结论 | lint 跑不过/超慢、调 `app/build.gradle` 的 lint 配置、Windows 下跑 CLI lint 前               |

- [上游增量检查与决策台账](../upstream/README.md)：选择性同步的检查游标、逐提交处理记录、证据指纹及失效复核；检查上游前先读，避免重复移植与覆盖本地增强。

## 四、文档治理方法论

| 文件                                                             | 讲什么                                                               | 什么时候读                                         |
| ---------------------------------------------------------------- | -------------------------------------------------------------------- | -------------------------------------------------- |
| [AI指令文档维护与有效性验证.md](./AI指令文档维护与有效性验证.md) | CLAUDE.md / AGENTS.md / `docs/project-rules/` 的维护方法与有效性验证 | 想改 AI 指令文件、评估"改了规范到底有没有更有效"时 |

## 五、其他目录入口

- [项目规范索引](../project-rules/README.md)：构建、数据层、协程、Compose、兼容与验收规则。
- [UI 文件组织 ADR](../adr/0001-ui-file-organization.md)：已接受的目录归属决策；ADR 记录决策背景，不替代当前文件清单。
- [Git 提交与钩子](../git-hook/commit-spec.md)、[被拦提交示例](../git-hook/invalid-commit-examples.md)：提交约定及实例。
- [帮助文档同步机制](../help-doc-sync/pre-commit-hook自动运行机制.md)、[映射表](../help-doc-sync/map.json)：受管代码与文档的门禁入口。
- [脚本权限](../权限/README.md)：当前全局权限实现及早期按书源提案的边界。
- [WebBook 网络请求笔记](../离线缓存模块/书源网络请求-WebBook.md)、[ExportBookService 导出笔记](../离线缓存模块/导出书籍服务-ExportBookService.md)：长篇走读，先看开头的适用范围与当前源码入口。
- [历史方案索引](../archive/README.md)：历史计划、分析及快照；不作为当前实现契约。
- [顶栏阴影计划](../superpowers/plans/2026-09-04-topbar-shadow-color-fix.md)：保留原位置的专项计划；是否落地以源码与验证为准。
