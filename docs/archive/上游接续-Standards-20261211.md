# 上游接续 Standards 审查

范围：2026-12-11 接续时发现的导入候选重名编译阻断；不重复替代此前 MCP 与 14 项修复的审查报告。运行时调用 code-review 返回 unknown，以下为主代理人工规范审查，非独立审计。

- `ImportInputReader.kt` 的单类型 `ImportCandidate<T>` 已由字典、HTTP TTS 及其测试使用；保留其 `source/existing/selected` 契约。
- `ImportCandidates.kt` 的双类型记录改名为 `ComparedImportCandidate<I, E>`，三类 Dialog 的 Adapter 和 convert 参数同步引用。集合容器仍名为 `ImportCandidates`，ViewModel 与测试入口未改名。
- 字段、默认值、比较与勾选算法不变；没有依赖、数据库或协程 API 变化，不需要迁移存储。
- 候选六项行为回归用当前源码重新编译运行，exit 0。相关 association 范围 `git diff --check` 为 exit 0。
- 根目录 `settings.gradle` 为接手时既有修改，不作语义更改。整体换行告警另列验收限制。

结论：此次类型命名修复未发现规范阻断；整工程单测与 Lint 的状态以接续验收记录为准。

## 接续独立 Standards 复核

2026-12-11，由只读子代理 standards 独立完成；code-review 技能仍返回 unknown，以下不冒称技能审计。范围仅为候选类型区分、三类 Dialog 参数引用及标签测试夹具，不外推到全部上游功能。

- `ImportCandidates.kt:4` 的 `ComparedImportCandidate<I, E>` 与 `ImportInputReader.kt:19` 的 `ImportCandidate<T>` 分离；字典/TTS 保留后者，未见错误混用。
- 三类 Dialog Adapter/convert 类型同步：`ImportBookSourceDialog.kt:251`、`ImportReplaceRuleDialog.kt:189`、`ImportRssSourceDialog.kt:241`；字段、容器及选择算法未因命名改变。
- `BookshelfTagMcpToolsTest.kt:124` 用51个字符串触发数量限制，仍断言 `at most 50`；`:132` 独立验证嵌套数组返回 `tags must contain strings`。生产校验 `BookshelfTagMcpTools.kt:487` 和 `BookTagRepository.kt:178` 的上限50保持不变。
- 审查者未运行Gradle、未改文件；限定已跟踪Dialog/input-reader范围的 diff检查 exit0，未跟踪候选和测试通过直接读取审查，不混入该diff检查结论。

独立结论：限定范围未发现有证据支持的规范阻断。
