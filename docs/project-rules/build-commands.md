# 构建命令与工程配置参考

> 本文档是构建体系的**工程配置参考**（不是强制红线）：构建命令全表、Web 前端命令、Build Variants、SDK/JDK、版本目录。
> **什么时候读**：构建报错、遇到不认识的 flavor / 命令、首次构建、涉及 `gradle/libs.versions.toml` 或 `modules/web/` 时。
> 日常最常用的 6 条命令已放在 CLAUDE.md，这里记录完整矩阵。

## 1. Gradle 构建命令

Gradle wrapper（Windows 下为 `gradlew.bat`）。app、book、rhino 的 JDK toolchain 与 Java source/target 统一配置为 25，Kotlin JVM 目标由 toolchain 推导为 25；三个模块的所有 `JavaCompile`（包括 Hilt 生成的附加编译任务）还通过 `javaCompiler` 显式绑定 25，避免仅修改 Kotlin 工具链后 Java 编译器仍选择旧 JDK；app 的 JVM 单元测试通过 `Test.javaLauncher` 显式使用 JDK 25，其余模块沿用同版本工具链。本地存在 `gradle/gradle-daemon-jvm.properties` 时，由其中的 JVM 25 criteria 控制 Gradle Daemon；该文件目前被 `.gitignore` 排除，CI 不应依赖本地文件，而由六个工作流的 setup-java 安装 Temurin 25。Daemon JVM criteria 优先于 `JAVA_HOME` 与 `org.gradle.java.home`，本地开发应安装 JDK 25。

三个 Android 模块默认通过 `android.lint.toolchain.languageVersion` 固定 Lint 执行 JVM 为 25。仅在显式请求进程内 Lint 且 Gradle 实际运行于 JDK 25 时复用该 JVM（见 [CI 打包配置](./ci-cd.md#构建失败与-apk-产物检查)）；不得关闭 Release Lint 或降低检查范围。

全部目标 25 的配置不能沿用先前“构建 JVM 25、编译目标 17”的基准测试作为兼容性证明。验收须重新覆盖 Debug、单元测试、Release R8、全量 lint 及设备回归；不能为通过构建而跳过 classfile/元数据/API 兼容性检查。

| 命令                                          | 说明                                                                                                                                                            |
| --------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `./gradlew assembleDebug`                     | 聚合 Debug 构建（包含各 flavor）；日常只构建 appMax 用 `assembleAppMaxDebug`                                                                                    |
| `./gradlew assembleRelease`                   | Release 构建（ProGuard + resource shrinking）                                                                                                                   |
| `./gradlew assembleAppMaxDebug`               | appMax（`io.legado.app.yuedu`，共存包）                                                                                                                         |
| `./gradlew assembleAppLegacyRelease`          | appLegacy（`io.legado.app`，与原版一致）                                                                                                                        |
| `./gradlew assembleAppSDebug`                 | appS（`io.legado.app.yuedu.a`）                                                                                                                                 |
| `./gradlew installAppMaxDebug`                | 安装到设备                                                                                                                                                      |
| `./gradlew test`                              | 单元测试                                                                                                                                                        |
| `./gradlew connectedAndroidTest`              | 仪器测试（Instrumented tests）                                                                                                                                  |
| `./gradlew clean`                             | 清理各模块 `build/` 产物（含 `build/intermediates/lint-cache`，会打断 lint/编译增量缓存；仅在构建产物污染、切 flavor 后异常、或 CI 收尾时用，日常迭代别轻易跑） |
| `./gradlew --stop`                            | 停止 Gradle daemon                                                                                                                                              |
| `./gradlew.bat :app:compileAppMaxDebugKotlin` | 语法检查式编译（"Grammar Test"）                                                                                                                                |
| `./gradlew lint`                              | Android Lint（CI 实际入口为 `:app:lintAppMaxDebug` 单变体）。**迭代期用 IDE 内联 lint，CLI 全量作收尾/CI 门禁**；范围自适应见下节                               |
| `./gradlew spotlessCheck`                     | Kotlin 格式检查：只检查自 origin/main 以来的改动（CI 为可选警示，continue-on-error 不阻塞）                                                                     |
| `./gradlew spotlessApply`                     | 自动修正 ratchet 范围内的 Kotlin 格式问题；提交前可手动执行                                                                                                     |
| `./gradlew app:downloadCronet`                | **首次构建前必须执行**，下载 Cronet 原生库                                                                                                                      |
| `./gradlew assembleDebug --warning-mode all`  | 查看 DSL 语法警告（Windows/Mac/Linux 同命令）                                                                                                                   |

### Android Lint 门禁与提速

- **定位**：lint 是本地最后一道门禁（验证顺序：单测 → lint），CI 通过 `.github/workflows/lint.yaml` 跑 `:app:lintAppMaxDebug` 单变体；`abortOnError` 生效——只要出现 **baseline 之外的新增 error** 就 `BUILD FAILED`。
- **存量基线**：`app/lint-baseline.xml` 收录历史问题，lint 只拦新增；存量修复后基线对应项需 `./gradlew :app:lintAppMaxDebug -DupdateBaseline=true`（或 IDE）刷新，勿手改。
- **范围自适应**（配置在 `app/build.gradle` 的 `lintResolveScope()`，按 git 改动路径自动决定，详见 [docs/architecture/android-lint-门禁与提速.md](../architecture/android-lint-门禁与提速.md)）：
  - 只改 `app/src/main/**` → 快跑（关 `checkDependencies` + `checkTestSources`）；触及 `modules/*`、`**/src/test`、`**/src/androidTest`、任意 `build.gradle`、`lint-baseline.xml` 等 → 全量。
  - CI（env `CI`/`GITHUB_ACTIONS`）**永远全量**，门禁不降级。
  - 手动覆盖：`-PlintFast` 强制快跑 / `-PlintFull` 强制全量 / `-PlintBase=<ref>` 指定比较基线（默认 `origin/main`，首次用前需 `git fetch origin main`）。
- **提速真相**：本项目耗时大头是 app 主源码自身分析（单次冷跑约 7 分钟），范围裁剪实测几乎不减墙钟时间。真正有效的做法：**迭代期靠 IDE 内联 lint（按文件增量、改哪查哪）**，别在改代码循环里反复跑 CLI；CLI 全量只在 push 前 / CI 执行。跑 CLI 时尽量保持 daemon 与 `build/intermediates/lint-cache` 存活（反复 `--stop` / `clean` 会打断增量）。

### Kotlin 代码格式（spotless + ktlint）

- 配置位于根 `build.gradle` 的 `spotless {}` 块；`ratchetFrom 'origin/main'` 使检查只覆盖**自 origin/main 以来的改动**，存量代码不强制全量合规。
- **前提**：本地首次使用前需先 `git fetch origin main`（让 `origin/main` ref 存在），否则 `spotlessCheck` 会因找不到基线而报错；CI 通过 `fetch-depth: 0` 满足该前提。
- 与存量惯例冲突的风格类规则已在根 build.gradle 的 `editorConfigOverride` 中显式关闭（完整清单以该配置块为准）：函数/属性命名（Compose 大写组件名、驼峰常量）、import 字母序、wildcard 导入、注释位置类规则、行宽（暂放开）等。需要调整时改根 build.gradle 的 `editorConfigOverride`。
- Kotlin 格式化由 spotless 负责；`prettier`（node）按 package.json `lint-staged` 实配只处理 `js/ts/jsx/tsx/vue/md`，**不碰 `.java` 与 `.kt`**。

## Web 前端（modules/web）

嵌入 HTTP 服务器的前端是 Vue 3 + Vite 应用，构建产物同步到 `app/src/main/assets/web/vue/`。

```bash
cd modules/web
pnpm install        # requires Node >= 20, pnpm >= 9
pnpm dev            # local dev server with HMR
pnpm build          # production build; assets sync only runs in GitHub Actions
pnpm lint:fix       # eslint auto-fix
pnpm format         # prettier
```

本地 `pnpm build` 只更新 `modules/web/dist/`；`scripts/sync.js` 在没有 `GITHUB_ENV` 时跳过复制。需要将本地产物打入 APK 时，先备份 `app/src/main/assets/web/vue/`，再同步本次 dist 并校验入口与散列资源；工作区已有未提交资源时采用加法覆盖，不为触发同步而伪造 CI 环境。

正文的受控 HTML 清理由 Web 依赖 DOMPurify 负责，版本由 `modules/web/package.json` 与 `pnpm-lock.yaml` 共同管理，白名单及验证入口见 `docs/architecture/native-paragraph-review.md`；不要绕过清理直接向 `v-html` 写入书源内容。

## Build Variants（3 个 flavor）

product flavors 维度为 "app"：

| flavor      | 包名                    | 说明                     |
| ----------- | ----------------------- | ------------------------ |
| `appLegacy` | `io.legado.app`         | 与原版 Legado 一致       |
| `appMax`    | `io.legado.app.yuedu`   | 共存包，**主要开发目标** |
| `appS`      | `io.legado.app.yuedu.a` | 另一个共存包             |

- SDK 级别：app、book、rhino 三个 Android 模块统一 minSdk 28（Android 9）；app 的 targetSdk 37 / compileSdk 37；JVM 25 toolchain 与编译目标。Android 7 / 8 设备不可安装新版本。
- `coreLibraryDesugaring` 已开启。JDK/toolchain 版本、语言特性转换与 Java API 回填是不同维度；不能据此认为全部 Java 25 API 都能运行于 API 28；尤其不可把桌面 JDK 新增 API 当作 Android 已提供的 API。新增 API 调用先对照 [API 兼容规范](./api-compat-rules.md) 与实际 desugaring 支持范围。
- debug/release 两种构建类型均追加 `applicationIdSuffix`（`.debug` / `.release`），所以安装包如 `io.legado.app.yuedu.debug`，不是裸 flavor id。
- APK 的 DEX 在所有 flavor、Debug / Release 中统一通过 `android.packaging.dex.useLegacyPackaging = true` 压缩存放，优先控制直接分发的下载体积。minSdk 28 起 AGP 默认不压缩 DEX，不能依赖默认值；这与 Release 的 R8 代码裁剪是不同机制。该选择会放弃未压缩 DEX 避免系统额外解压副本的存储优势，下载体积减少不代表安装占用等比例减少。验收时检查 APK 中所有 `classes*.dex` 的 ZIP 压缩方式为 DEFLATED，而非 STORED；原生库的打包方式不随之调整。
- Release：`minifyEnabled` + `shrinkResources` + ProGuard（`app/proguard-rules.pro`、`app/cronet-proguard-rules.pro`），启用 `android.r8.optimizedResourceShrinking=true`，联合分析代码与资源可达性；Debug：不混淆。
- 无签名凭据时可用 `:app:optimizeAppMaxReleaseResources` 验证 Release R8、资源转换及 AAPT2 优化；它不生成可安装的 Release APK。对比 `-Pandroid.r8.optimizedResourceShrinking=false/true` 时逐轮保存 DEX 和 `optimized_processed_res`，用 `aapt2 dump resources` 检查按名称加载的资源及其引用内容。现有 14 个启动图标（默认图标及 13 个备选入口）同时由 Manifest 静态引用；新增仅动态引用的资源须按实际用途补精确保留规则，不要全量保留资源。

## 版本与 SDK

- 所有依赖版本统一在 `gradle/libs.versions.toml`，在 Groovy `build.gradle` 中按 `libs.xxx` 引用，禁止硬编码版本号。
- Cronet 使用官方离线 JAR + 运行时下载的原生库，版本统一在 `gradle.properties` 的 `CronetVersion` / `CronetMainVersion`（当前 159.0.8154.58 / 159.0.0.0），不走 Maven 版本目录。升级时须成套同步 `app/cronetlib/` 的七个 JAR（包含 native sentinel 与 HttpEngine provider）、四个 ABI 的原生库及 `app/src/main/assets/cronet.json` 校验值。官方 JAR 不内嵌 consumer rules，`downloadCronet` 会汇总同版本 shared / common / native / platform / HttpEngine 五组官方规则到 `app/cronet-proguard-rules.pro`，不可只使用 native golden；shared 中 StatsEvent / StatsLog 的精确例外针对 Android System SDK，不得改成全局 `-dontwarn`；Cronet 159 的最低系统版本为 API 24，`setLibraryLoader` 已不再生效：`CronetLoader.ensureLibraryLoaded()` 先校验并显式加载当前版本原生库，再同步 `CronetLibraryLoader.sLibAlreadyLoaded`，之后仍由引擎执行 JNI 初始化和 Java/native 版本检查。该内部字段的应用层保留规则位于 `app/proguard-rules.pro`；同文件仅为普通 SDK 未包含的 `android.net.http.FinishedRequestTimings` 补充精确 `-dontwarn`（159 上游 consumer rules 尚未覆盖；其 HttpEngine 指标入口由 `SDK_INT >= R` 且 S SDK extension >= 23 门禁保护，旧扩展返回空指标，不影响 native provider）。后续升级须用直接引擎请求的设备测试复核加载链，不能只验证 OkHttp 回退后的成功。不要再反射 `X509Util` 私有字段绕过证书校验；证书错误沿用拦截器的 OkHttp 回退，由 `AppConfig.unsafeSsl` 控制是否忽略证书错误。
- EPUB 导出 JVM 回归使用 `net.sf.kxml:kxml2:2.3.0`（版本目录 `kxml2`），app 与 book 均通过 `testImplementation(libs.kxml2)` 引入真实 XML 序列化器；不进入生产 APK。book 的六个流式资源样本由 JUnit 适配器接入 `:modules:book:testDebugUnitTest`，独立 `main` 探针仍保留；CI 显式运行模块测试并上传报告。测试依赖提供真实 XML 工厂与序列化器，不对工厂插桩，保留实际 EPUB writer，并解析导出的 OPF/NCX 校验文档和章节引用。
- 主版本速览（版本目录声明值，兼容性须按下述流程验证）：AGP 9.5.3 / Gradle 9.6.0、Kotlin（含 Compose 编译插件）2.4.21、KSP 2.3.15、Hilt 2.61、Fragment 1.9.1、Lifecycle 2.11.0、Glide 5.0.10（Compose 接入 1.0.0-beta11）、OkHttp 5.3.2、Room 2.8.5、Coroutines 1.11.0、Compose BOM 2026.09.00、protobuf-javalite 4.36.2、Commons Text 1.15.0、Turbine（仅测试）1.2.1、MockK（仅测试）1.14.13、JS 引擎 HtmlUnit core-js 5.3.0-legado.4-android21.1（`third_party/maven` 离线产物，换版本时须同步 `modules/rhino/consumer-rules.pro` 的 keep 包名）。
- Compose BOM 2026.09.00 的[发布 POM](https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2026.09.00/compose-bom-2026.09.00.pom)对应 UI / foundation 1.12.1、Material3 1.4.0；实际使用版本仍须核对依赖解析结果。Compose 1.13.0 要求 compileSdk 37.1，超出当前 compileSdk 37 的范围，因此当前采用上述 BOM；不得禁用 AAR 元数据检查或强制降低传递依赖来绕过这一兼容边界。
- AGP 采用 9.5 系列的稳定补丁版 9.5.3，配套 Gradle 9.6.0（[官方兼容表及修复清单](https://developer.android.google.cn/build/releases/agp-9-5-0-release-notes?hl=en#compatibility)）；Kotlin / KSP / Hilt 按版本目录配套更新，保留旧 Variant API、签名和 APK 命名逻辑。原有 `minifyEnabled` / `shrinkResources` / ProGuard 配置继续使用，不在升级版本时一并迁移到新的 optimization DSL。AGP 包含的 D8/R8/Lint 会随升级变化，必须以 Debug、单测、Release R8、全量 lint 及核心功能设备回归作为验收依据，不能只以同步成功判断功能兼容。
- Hilt 的 Gradle 插件、运行库、编译器均引用版本目录中的 `hilt`，根项目与 app 使用同一个插件 alias。`android.builtInKotlin=false` / `android.newDsl=false` 保持现有 Kotlin 插件和旧 Variant API 的行为。
- Android 9 依赖基线：Gson 2.15.0、WorkManager 2.12.0、WebKit 1.17.1、ViewPager2 1.1.0、Media3 1.11.1。Media3 的协议、会话、界面和 OkHttp 组件统一由版本目录 bundle 引入，覆盖 GSY 11.3.0 的传递组件并统一到 1.11.1；升级时核查实际依赖图与播放器二进制兼容性。书源对象读取按 Map 接口处理，不依赖 Gson 默认 Map 实现；自定义整数反序列化保持不变。WebKit 兼容库升级不改变 WebView 启动时序，也不默认启用设备可能不支持的新特性。
- 保守更新边界：[Gson 2.15.0 起最低 API 24](https://github.com/google/gson/blob/gson-parent-2.15.0/README.md#minimum-android-api-level)，已满足本项目 minSdk 28 的系统版本门槛，但仍需验证行为兼容性；Jsoup、HtmlUnit 定制脚本引擎及版本目录中明确锁定的依赖不能仅按“有新版”直接升级。Kotlin 升级后须重新核对[官方 Gradle / AGP 兼容范围](https://kotlinlang.org/docs/gradle-configure-project.html)：KGP 2.4.20–2.4.21 完整支持 Gradle 7.6.3–9.7.0、AGP 8.5.2–9.3.1；当前 Gradle 9.6.0 在该范围内，AGP 9.5.3 超出官方完整支持上限，不能宣称此组合获官方完整支持。须实测单测、构建、Release R8 和全量 lint；不得沿用旧 Kotlin 版本的测试范围或把版本可解析等同于官方完整支持。
- 全局原图查看使用 `com.davemorrissey.labs:subsampling-scale-image-view-androidx:3.10.0`（版本目录 `subsamplingScaleImageView`），提供原生分块解码与缩放手势；该 AAR 的 minSdk 为 14，无 native `.so`，兼容本项目 minSdk 28。原图下载继续由 Glide 管理。
- Glide 5.0.10 / Compose 接入 1.0.0-beta11 与 Kotlin 2.4.21、KSP 2.3.15、Hilt 2.61 配套升级；Compose 接入 beta11 要求 Lifecycle 2.11.0，版本目录已显式统一为 2.11.0，升级时须核对实际依赖图。须验证 KSP 代码生成、Hilt Java 编译处理阶段对 Kotlin 元数据的支持、Debug 构建、单元测试、Release R8、全量 lint 以及 API 28 设备图片加载；声明版本已更新不代表这些验证已通过。不能跳过元数据检查或强制降低传递依赖来掩盖兼容问题。
- 新增依赖时同步更新本目录与相关规则文档（见 project-rules README 索引）。
