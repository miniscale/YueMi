# 上游选择性同步 Standards 审查（2026-12-13）

本报告独立记录工程规范和实现质量，不与同批Spec报告合并。比较范围为本地起点 `5c7b4be92494518e6ebfd0e76f8169dce856eb82` 到本轮工作区，包含六个新增生产文件及新增回归；排除任务开始前的本地构建配置修改。

## 审查方式

运行时调用 `code-review` 返回未注册；主代理读取仓库技能镜像作为流程指引，由只读子代理 `standards` 独立审查。规范来源为CLAUDE.md、项目规则索引、协程规范、API兼容规范、测试及更新日志规范；另按Fowler启发式检查重复、抽象和职责边界，仓库明确约定优先。

## 初审发现

1. **回调锁序风险，阻断项**：`OkHttpStreamFetcher.onLoadFailed` 和 `onStreamReady` 在 `resourceLock` 内调用Glide外部回调，`cancel` 又经 `cleanup` 获取同一锁。本机Glide 5.0.10源码表明，主线程取消可持 `EngineJob` 锁进入fetcher，同步失败回调则可由fetcher反向进入 `EngineJob.onLoadFailed`，存在反向锁序。建议锁内只管理资源、状态和回调快照，将外部回调移到锁外；回归覆盖成功和失败回调阻塞时取消仍能返回。
2. **复杂API函数文档缺失，非阻断项**：`ThemeAssetFiles.orphanBackgrounds` 与 `ImageDownloadCoordinator.withLock` 缺少函数KDoc，未满足CLAUDE.md的复杂API文档要求。应以中文说明受管目录、路径解析失败保留文件、返回语义及等待者取消契约。

生产差异、六个新增生产文件和回归已纳入审查；帮助及用户日志有对应更新。未发现值得单列的Fowler启发式问题。审查代理未运行构建或测试。

## 整合与终验

独立子代理 `standards` 完成修复后只读终审，结论为通过，初审两项均关闭，未发现新增阻断：

- `OkHttpStreamFetcher.kt:238` 在锁内只取得回调快照，失败回调在第241行、成功回调在第262行锁外执行；`cleanup` 锁内摘取资源、锁外关闭，消除资源锁与Glide锁的反向嵌套。取消回归覆盖成功和失败回调阻塞期间取消仍可返回。
- `ThemeAssetFiles.kt:9` 和 `ImageDownloadCoordinator.kt:12` 补齐中文KDoc，包含受管路径、无法解析时保留文件、结果与异常传播、等待者取消契约。
- `ApplicationThemeManager.kt:625` 纳入当前日夜底栏保护；第705行起在 `NonCancellable` 内分别恢复应用主题、阅读主题和底栏快照，恢复失败附加到原异常并重新抛出，未吞掉取消；背景与图标清理保留在成功路径末尾。

主代理执行定向回归17项全部通过，日志 `Temp/upstream-20261213-review-green.log`，退出码0。完整单测1942项通过，提交后27个生产及测试文件与全测前冻结指纹一致。对应实现已保存为漫画提交 `3b1625af45eab40acccf7fff058b3be8141433d3` 和主题提交 `072babb0dc5a0bd46ff59a48647fab5b1657a445`。独立审查代理没有运行测试或构建；完整验证详情与最终Lint结果见同批综合报告。
