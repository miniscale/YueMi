# pre-commit hook 自动运行机制

**问题**：意思是以后 git commit 的提交的时候会自动运行这个 hook？

**回答**：

对，每次 `git commit` 都会自动触发。

前提是先在项目根目录运行 `npm install`，让 `prepare` 执行 Husky 初始化。本项目使用 Husky 9：正常初始化后 `core.hooksPath = .husky/_`，Git 先调用该目录下生成的包装脚本，再经 `.husky/_/h` 执行受版本管理的 `.husky/pre-commit`。不是把脚本复制到 `.git/hooks/`，也不要手改生成的 `_` 目录。可用只读命令 `git config --get core.hooksPath` 检查入口；若依赖或初始化被跳过，不能仅凭脚本文件存在认定门禁生效。

流程是：

```
git commit -m "feat: xxx"
  → 1. 运行 .husky/pre-commit
       → npx lint-staged          （格式化）
       → node scripts/help-doc-sync.mjs   （文档同步检查）
  → 2. 两个都通过 → 继续写 commit message
  → 3. 运行 .husky/commit-msg   （commitlint 校验提交格式）
  → 4. 全部通过 → 提交成功
```

任意一步失败，commit 就会被中断，不会产生提交。

同一映射规则列出多个文档时，脚本要求其中至少一个有同步改动，并非每个都必须修改；应选择与行为变化直接相关的文档。映射的 `*` 匹配单层路径，`**` 可跨目录，维护后可运行 `node scripts/help-doc-sync.mjs --verify` 检查映射目标与源码命中。

所以以后你只要正常 `git commit`，不用额外做什么，这个门禁自己就会跑。只有两种情况需要你主动干预：

- **被拦住了** → 按提示要么补文档，要么加 `SKIP_DOC_SYNC=1`
- **想临时关掉** → `git commit --no-verify`（会同时跳过 lint-staged 和 commitlint，不推荐）

---

## AI 能否读到拦截原因

**问题**：被 hook 拦截了，AI 能读到为啥被拦截吗？

**回答**：

能。只要 hook 的输出走了 stderr，而且 commit 是通过 Bash 工具跑的，我就能在工具结果里看到完整的拦截信息。

比如刚才测试时，hook 输出了：

```
[help-doc-sync] ❌ 拦截提交：以下代码改动未同步对应帮助文档。

  📄 源文件：app/src/main/java/io/legado/app/model/analyzeRule/test_e2e.kt
     应同步文档：ruleHelp.md、xpathHelp.md、regexHelp.md、jsHelp.md、jsVariableHelp.md、书源字段规则类型.md、订阅源字段规则类型.md

  处理方式（二选一）：
  1) 修改对应的帮助文档后重新提交
  2) 确认本次改动不涉及文档内容，提交时加环境变量跳过：
     SKIP_DOC_SYNC=1 git commit ...
```

我直接读到了，而且知道是哪个源文件、缺了哪些文档、该怎么处理。

不过有个前提：**得是通过 Bash 工具跑的 commit**。如果你在终端手动敲 `git commit`，我看不到终端输出，那就得你把报错贴给我，我才能帮你分析。
