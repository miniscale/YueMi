# CI/CD 配置参考（GitHub Actions）

> 本文档记录 `.github/workflows/` 下各 workflow 的职责与触发条件，属**工程配置参考**。
> **什么时候读**：CI 报错、要调整 workflow、想确认发版 / 构建流程时。
> 注意：CI 中 lint 与编译通过视为"完成"的一部分（本地 `:app:lintAppMaxDebug`、`compileDebugSources` 也要能过）；格式检查（spotless）为可选，不阻塞 CI，见下方清单。

## 当前 workflows

| 文件                   | 名称                          | 触发                                                   | 作用                                                                                                        |
| ---------------------- | ----------------------------- | ------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------- |
| `test.yml`             | Test Build                    | push / pull_request / workflow_run / workflow_dispatch | 构建全部 3 个 release flavor；自动创建 GitHub/Gitee 发布，正文 = `updateLog.md` 摘要 + 自动生成的贡献者章节 |
| `web.yml`              | Build Web                     | push / pull_request / workflow_dispatch                | `modules/web/` 有过改动时构建 Vue 前端，并把产物提交到 `app/src/main/assets/web/vue/`                       |
| `cronet.yml`           | Update Cronet                 | schedule / workflow_dispatch                           | 更新 Cronet 原生库                                                                                          |
| `lint.yaml`            | Quick Lint and Compile        | push / pull_request                                    | commit 规范(commitlint) + 编译 + spotless 格式检查(可选) + Android lint + 帮助文档映射校验                  |
| `unit-test.yaml`       | Unit Test                     | push / pull_request                                    | appMax 与 book 模块 JVM 单元测试                                                                            |
| `build-onlyDebug.yaml` | Build Debug APK               | push / pull_request                                    | 构建 Debug APK                                                                                              |
| `release.yml`          | Release Build 双包打包        | workflow_dispatch                                      | 手动触发，打双包发布（同样带自动生成的贡献者章节）                                                          |
| `stale.yml`            | closeStaleIssue               | schedule / workflow_dispatch                           | 清理 stale issue                                                                                            |
| `sync-upstream.yml`    | Sync Upstream（保留本地修改） | schedule（每 6 小时）/ workflow_dispatch               | 合并配置的上游 main；有新提交时推送 origin/main 并请求触发 test.yml。上游地址与目标分支以该文件为准         |
| `build-visibility.yml` | APK build controller          | workflow_call                                          | 预检、临时公开、调度并监控新运行、恢复私有                                                                  |
| `validate-apk.yml`     | Validate APK worker           | workflow_call                                          | 核验父运行、目标提交和公开状态，不传管理令牌                                                                |

## 可选：APK 发布期间临时公开

`PUBLIC_DURING_BUILD` 是 **Variables** 中的仓库变量，不是 Secret。未设置或不为 `true` 时，`main` 直接构建，`controller` 跳过，但 `validate` 必须成功，再依次执行 `prepare → draft → build → 发布`。不要让 `prepare` 绕过已跳过的 `validate`，否则后续作业可能全部跳过。开启后父运行仅负责调度，实际构建在子运行中查看。

- 默认关闭。启用前核查所有分支、历史、日志和签名材料。旧签名文件 `.github/workflows/legado.jks` 已停止跟踪，但仍可从历史提交中取回；有敏感内容时不要开启。公开期间任何人都能克隆，恢复私有不能收回副本，同仓库 Release 也将不再公开。不要假定中途切换会减免 Actions 费用。
- 在仓库 Actions Secrets 配置 `GH_VISIBILITY_TOKEN`（仅本仓库的 fine-grained PAT，Administration 读写），再将 Actions 仓库变量 `PUBLIC_DURING_BUILD` 设为 `true`。只对 main 的 test 推送、手动构建、本仓库非 PR 的 Build Web 后续构建及手动 release 生效，不改默认分支或首页。
- 先将四份工作流一起部署到默认分支 `main`，再启用。手动运行原入口时留空全部输入。关闭时直接构建；启用后父运行要求 `main` 为默认分支、仓库私有且提交仍是分支最新版本。父运行共享并发组，运行中不自动取消；后续排队运行可能替换先前排队运行。
- 确认公开后通过 `workflow_dispatch` 新建同一工作流的子运行，使用独立并发组避免死锁。子运行校验 `parent`、`target`、父工作流来源和公开状态；`before` 用于保留推送提交范围。父运行按返回的运行 ID 等待最多两小时，等待本身可能消耗私有额度。
- 异常时尝试取消子运行，独立 `always()` 作业最多尝试 5 次恢复私有。强制取消、令牌失效或服务异常可能阻止恢复，须核对实际状态，必要时立即在 Settings → General → Danger Zone 手动设为私有。重试请从原入口重新发起，不要单独重跑子作业。

## 发布说明（Release Notes）的组成

发布正文由两段拼成，分别对应「面向用户的变化」和「谁贡献了什么」：

| 段落       | 来源                                                             | 维护方式                               |
| ---------- | ---------------------------------------------------------------- | -------------------------------------- |
| 更新内容   | `app/src/main/assets/web/help/md/updateLog.md` 首个日期分组      | 人工维护，规范见 `update-log-rules.md` |
| 贡献者章节 | `.github/scripts/release-notes.mjs`（Node 20，仅用全局 `fetch`） | CI 每次发布自动生成，无需人工维护      |

贡献者章节的生成规则：

- **区间**：以上一次已发布 Release（跳过草稿与「本次正在发布的 tag」）为基线，`compare(base...head)` 取本次发布包含的提交；没有 Release 时退化为最近 100 个提交。
- **PR 归属**：对每个提交调 `GET /commits/{sha}/pulls` 反查已合并 PR（默认最多 250 次，超出部分只列提交不列 PR）。
- **过滤**：跳过合并提交（多父提交）与自动化账号提交（`*[bot]`、`github-actions`、`actions-user`、`web-flow` 等），跳过的条数会在正文里注明。
- **分组**：PR 记在 PR 作者名下，提交记在提交作者名下；`Co-authored-by` 尾注能映射到 GitHub 账号时补出协作贡献者，其提交标注「（协作）」。
- **账号显示**：能映射到 GitHub 账号的贡献者输出裸 `@login` 提及；无法映射时保留姓名或主页链接，不拼装头像地址。
- **输出结构**：`### 🤝 本次发布的贡献者` → 汇总（PR 数 / 提交数 / 贡献者数 + 对比范围链接）→ `#### 📌 PR 一览` 表格（PR、标题、贡献者）→ `#### 👤 按贡献者查看`（每人列出其 PR 与提交记录）。
- **降级**：任一 API 失败都只写一句提示，退出码仍为 0，绝不阻塞发版；生成结果同时写进 job 日志便于排查。
- **落地渠道**：GitHub Release（正式 + 预发布）与 Gitee Release 的正文；Telegram 频道只推更新内容（单条消息有长度上限，不追加贡献者明细）。

本地调试（无 token 时受 GitHub 未认证 60 次/小时的限流约束，可先传 `--base` 缩小范围）：

```bash
node .github/scripts/release-notes.mjs --repo Suml-1/Legado_Max --base <tag> --head main \
  --out notes.md --max-pr-lookups 20
```

## 检查项与工具链清单

CI 里用到的检查工具分散在各 workflow 中，这里集中登记，方便对照「配置在哪、谁在用、是否必过」。

| 工具 / 检查项                  | 作用                                                                                                             | 配置位置                                                                                                                                           | 在 CI 中的使用                                                                                          | 状态                                                                                     |
| ------------------------------ | ---------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------- |
| commitlint                     | 提交消息规范（Conventional Commits，中文）                                                                       | `.commitlintrc.js`（含 `ignores` 放行历史遗留裸「更新日志」「调整日志」）                                                                          | lint.yaml「Check Commit Messages」，`commitlint --from origin/main --to HEAD`                           | 硬性必过                                                                                 |
| husky + lint-staged + prettier | 本地 git 钩子：commit-msg 调 commitlint、pre-commit 对 js/ts/jsx/tsx/vue/md 跑 prettier + help-doc-sync 映射校验 | `.husky/`、`package.json` 的 `lint-staged` 段                                                                                                      | 仅本地生效（CI 不跑 prettier，`npm ci --ignore-scripts` 是为了跑 commitlint）                           | 硬性（本地）                                                                             |
| spotless + ktlint              | Kotlin 格式检查（尾随逗号、导入、换行等）                                                                        | 根 `build.gradle` 的 `spotless` 块（`ratchetFrom origin/main`；`editorConfigOverride` 关闭的多项冲突规则清单见 build-commands.md Kotlin 格式一节） | lint.yaml「Kotlin Format Check」，`./gradlew spotlessCheck`                                             | **可选**（`continue-on-error`，只警示不阻塞；本地可 `./gradlew spotlessApply` 自动修复） |
| Android Lint                   | 静态分析（可用性 / 性能 / API 兼容等）                                                                           | 模块 `build.gradle`（`lint` 选项）                                                                                                                 | lint.yaml「Android Lint」，`:app:lintAppMaxDebug`                                                       | 硬性必过                                                                                 |
| help-doc-sync                  | 校验 `docs/help-doc-sync/map.json` 映射的有效性                                                                  | `docs/help-doc-sync/`（机制说明见该目录 `pre-commit-hook自动运行机制.md`）                                                                         | lint.yaml「Help Doc Map Verify」，`node scripts/help-doc-sync.mjs --verify`；同时为本地 pre-commit 钩子 | 硬性必过                                                                                 |
| JVM 单元测试                   | 纯函数与 ViewModel 单测                                                                                          | app 模块 `src/test/java/`                                                                                                                          | unit-test.yaml（Gradle test 任务）                                                                      | 硬性必过                                                                                 |

配套说明：

- CI 中 commitlint 与 help-doc-sync 依赖 Node 环境：lint.yaml 先 `npm ci --ignore-scripts` 安装（`package-lock.json` 已入库，勿忽略）。
- Gradle 构建 job 使用 `actions/cache`：主 key 以 workflow 标识、`run_id`、`run_attempt`、runner OS 和（矩阵 job 的）变体隔离本次 attempt；`restore-keys` 保留旧 `gradle-${{ runner.os }}-` 前缀，只读恢复历史共享缓存。成功 job 在 cache post-save 后由独立 cleanup 按完整主 key 与当前 ref 删除本次 attempt 写入的对象，不删恢复的旧缓存；新主 key 不跨 run 复用。PR 不创建/清理缓存；`test.yml` 的 PR `prepare` 被跳过，其 build 矩阵也随之 skipped。清理 job 单独获得 `actions: write`，其余 job 不授该权限；Gradle build 与 cleanup 的 checkout 关闭凭据持久化，失败清理不覆盖 build 结论。`gradle/actions/setup-gradle` 内置缓存关闭，避免第二套无法归属的缓存。
- 六个 Java 构建工作流（test、release、build-onlyDebug、unit-test、lint、cronet）的 setup-java 统一安装 JDK 25（temurin）；app、book、rhino 的编译工具链及 JVM 目标也统一为 25。`gradle/gradle-daemon-jvm.properties` 当前被 Git 忽略，不能把本地 Daemon criteria 当作 CI 的配置来源。六个入口在执行构建任务前输出 `java -version` 与 `./gradlew --version`，核对启动器和 Daemon 的实际 JVM；三个 Android 模块的 Lint toolchain 显式绑定 25。工作流改动必须随构建脚本一起提交；旧作业若仍显示 `Set up JDK 17`，应先核对该作业使用的提交，再在包含修正的提交上发起构建。完整说明及升级验收要求见 [build-commands.md](./build-commands.md)。

## 构建失败与 APK 产物检查

- `test.yml` 和 `release.yml` 的 APK 矩阵固定使用 `ubuntu-24.04`，避免 `ubuntu-latest` 跨发行版漂移。变体各用独立 runner；共用 `.github/scripts/build-apk.sh`，每台机器只用一个 Gradle worker，禁用项目并行和常驻 Gradle daemon。[Kotlin 在 Gradle 进程内编译](https://kotlinlang.org/docs/compiler-execution-strategy.html)，共用 6 GiB 堆，元空间上限为 1 GiB，避免[独立 Kotlin 守护进程继承同样的堆上限](https://kotlinlang.org/docs/gradle-compilation-and-caches.html#gradle-daemon-arguments-inheritance)。这些参数只适用于 CI 打包，不改变本地默认值或跳过 Release Lint、R8。
- 看到退出码 143 时，下载完整的 `build` 作业日志，检查步骤日志之外是否有 `The runner has received a shutdown signal`。这表示执行器收到停止信号，不能仅凭该信息断定内存不足或最后一条编译警告导致失败。结合构建开始时的磁盘统计、每分钟的内存与交换区采样、父运行状态和平台事件排查。执行器已关闭时，需从原入口新建运行，不要单独重跑已清理草稿的构建作业。
- `test.yml` 的缓存主 key 由 workflow、run、attempt、runner OS 和 matrix type 生成；历史共享缓存通过旧 `gradle-${{ runner.os }}-` restore prefix 恢复，不依赖构建中可能改写的工作区文件来重建清理 key。
- `test.yml` 的 `Build With Gradle` 仅在退出码为 1 且本次失败日志出现 Maven Central 的 GET / HEAD 请求返回 HTTP 429 时重试，依次等待 30–45 秒、60–75 秒。信号退出、其他错误或第三次失败立即返回失败码，不使用 `continue-on-error`。失败时在日志中显示每份 R8 `missing_rules.txt` 的前 100 行，不再上传 mapping 和诊断制品。
- APK 产物检查使用 Bash `nullglob` 数组计数，兼容零个、一个及多个 ABI 包；直传脚本拒绝空文件、符号链接及无 APK 的目录。
- KSP 插件解析优先使用仅匹配 `com.google.devtools.ksp` 的 Maven Central 仓库；插件标记与实现均从该官方仓库获取，不修改版本目录中的 KSP 版本。遇到解析失败时先看 `Build With Gradle` 的首个错误，不要把“找不到 APK”当作编译根因。

## Release 签名输入

- Release 打包必须显式提供 `RELEASE_STORE_FILE`、`RELEASE_KEY_ALIAS`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_PASSWORD`（Gradle project properties 或同名环境变量）。不再自动使用仓库 keystore、默认别名或默认口令；缺项/空值或文件不存在时，在 Release 打包任务执行前失败。Debug 使用 Android 本地 debug keystore，IDE 同步和单元测试不需要发布密钥。
- `test.yml` 与 `release.yml` 使用 GitHub Actions secrets：`RELEASE_KEYSTORE_BASE64`（原有发布 keystore 的 Base64）、`RELEASE_KEY_ALIAS`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_PASSWORD`。由 `.github/scripts/prepare-release-signing.sh` 恢复到 runner 临时目录，并通过 `ORG_GRADLE_PROJECT_RELEASE_*` 传给 Gradle；不写入仓库 `gradle.properties`，构建后始终清理临时 keystore。`test.yml` 的 debug 分支跳过密钥准备。
- 配置 secrets 前必须核对线上证书与现有安装的升级兼容性；此流程不生成或轮换证书。未配置 secrets 时发布会失败，不会自动换密钥。
- keystore 准备步骤只通过 `GITHUB_ENV` 导出临时文件路径，并拒绝路径中的 CR/LF；别名和口令直接绑定到实际执行 Gradle 的 step，不依赖前一步的 `env` 继承，也不写入环境文件。
- 签名配置回归：`node --test scripts/release-signing.test.mjs`；不启动 Gradle，覆盖默认回退禁用、Release 任务门禁、Debug 独立性、独立 step 的签名输入传递和环境文件注入防护。

## 发布附件上传

- `test.yml` 和 `release.yml` 不经 Actions Artifact 中转。`draft` 为本次运行创建唯一的 GitHub Release 草稿；各矩阵任务用 `.github/scripts/apk-release.mjs` 按 ID 直传 APK，核对大小与 SHA-256。构建任务因此需要 `contents: write`，checkout 不保留凭据，仓库管理令牌不传入构建。
- 所有矩阵任务成功后才发布。自动构建要求 beta、plus、compat、debug 四类，手动发布只要三个 Release 变体。已有同名标签时拒绝覆盖（版本精度为小时，同小时重复发布相同类型可能冲突）。失败时只尝试删除本次运行、提交和临时标签都匹配的未发布草稿。强制取消后可能需要手动核查残留草稿。
- 蓝奏云、Telegram、Gitee 与存储仓库分发依赖 GitHub 发布成功，按发布 ID 下载并校验同一份 APK；存储仓库只选 releaseS。Gradle 缓存与其他工作流不受影响。

- `test.yml` 与 `release.yml` 的 `gitee` job 各自 checkout 并安装 Node 20 后调用 `.github/scripts/upload-release-assets.mjs`；其他 job 的工作区和运行时不能作为其前置条件。
- 上传逐一检查 HTTP 状态及返回附件的 ID、名称和下载 URL；任意附件拒收、网络失败或无效响应都使步骤失败。日志只报告状态，不输出响应正文或认证信息。
- 本地回归：`node --test scripts/release-upload.test.mjs scripts/release-signing.test.mjs`，使用本地假服务覆盖成功、拒收、断连和混合结果，不调用真实发布服务。

## 使用注意

- workflow 文件以推送分支为准，本地改动后推到对应分支才会触发。
- 发布签名密钥不得提交到仓库；发布相关改动要核对 `release.yml`、`test.yml`、`.github/scripts/prepare-release-signing.sh` 与受保护的 secrets 配置。
- 新加 workflow 后在本表登记，保持索引与实际文件一致（与 project-rules 维护约定一致）。
