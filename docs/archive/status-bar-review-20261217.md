# 阅读面板系统栏沉浸修复审查记录

适用范围：本轮对 `ReadAloudDialog`、`ReadStyleDialog` 及其共用窗口 helper 的未提交改动。状态：代码已收窄到独立 Dialog 窗口，编译待复核；界面未验收，不能将此记录视为截图问题已经解决的证明。

## 根因与方案

- 朗读面板和阅读样式面板都是独立的 `DialogFragment` Window，阅读 Activity 的系统栏设置不会自动传递到它们。
- 新增 `ReaderPanelWindow.kt`，在每个 Dialog 自己的 Window 上同步宿主的布局、状态栏可见性和状态栏图标明暗；导航栏显示状态仍独立读取 `ReadBookConfig.hideNavigationBar`。
- helper 保留浮动 `WRAP_CONTENT` 窗口对顶部和两侧的默认 Insets 避让，仅在 API R+ 放开底部 fit；没有加入 `FLAG_LAYOUT_IN_SCREEN` 或无条件的导航栏 padding fallback，避免改变浮窗尺寸和横屏侧边避让。
- 两个面板 root 使用现有 `applyNavigationBarPadding(withInitialPadding = true)`，配置完成后请求 Insets 重新派发，以处理透明导航栏下的底部内容避让。
- API Q+ 的状态栏颜色及对比度设置继承宿主 Window，保留关闭透明状态栏偏好时宿主设置的不透明色；导航栏保持透明并关闭对比度遮罩。导航栏图标明暗按面板底色计算，状态栏图标明暗继承宿主状态。

## 规范审查（Standards）

- helper 只使用现有 AndroidX Window API 和项目内已有配置/扩展，未新增依赖；高版本 API 均位于对应 SDK 分支。独立审查发现宿主可能关闭透明状态栏偏好，已改为继承宿主 Window 的状态栏颜色及 contrast enforcement。
- 宿主布局标志的复制包含 `LAYOUT_STABLE`、`LAYOUT_FULLSCREEN`、`LAYOUT_HIDE_NAVIGATION` 以及 `FULLSCREEN`、`IMMERSIVE`、`IMMERSIVE_STICKY`，随后调用 `WindowCompat.setDecorFitsSystemWindows(false)`，避免先调用兼容 API 再覆盖宿主标志。
- 新增注释使用简体中文；目标源码应通过 `git diff --check`，但未跟踪的 helper 需单独检查。
- 本记录是人工审查；不声称运行过不可用的审查技能或设备验证。

## 需求审查（Spec）

- 本轮目标是修复朗读面板和阅读样式面板独立 Dialog 的系统栏沉浸与底部色带问题，改动已落在两个 Dialog 及共用 Window helper 上。
- 透明状态栏、透明导航栏、对比度遮罩和导航栏可见性均在 Dialog 自己的 Window 上配置；不能仅凭 Activity 层设置认定面板窗口已经正确。
- SDK 37 的 `DecorView` 行为显示，浮动 `WRAP_CONTENT` 窗口会消费顶部/底部 Insets；因此方案没有强制全屏布局标志，也没有添加未经设备复现支持的额外 padding。
- 仍缺少真实设备上的完整画面证据，无法确认不同 Android API、导航模式和两个沉浸开关组合下的最终视觉结果。

## 验证记录

- 早期候选版本曾执行过 `assembleAppMaxDebug`，不作为本轮最终验证依据；用户已明确不构建安装包。
- 当前轮第一次执行 `gradlew.bat :app:compileAppMaxDebugKotlin --console=plain`，在 `:app:kspAppMaxDebugKotlin` 失败：KSP 报 `app/build/kspCaches/appMaxDebug/symbolLookups/counters.tab` 不存在，任务未到 Kotlin 编译阶段。当时同一工作区有 `gradlew test` 进程运行；待它结束后按相同命令重试。
- 重试通过 KSP 阶段，但在 `:app:compileAppMaxDebugKotlin` 失败：`ParagraphReviewList.kt:89` 的 `LocalParagraphReviewDisplay` 未解析。后续只读检查确认该符号定义在父包 `paragraphReview`，而该文件未导入它；这是并发段评改动中的独立编译问题，超出本次面板修复范围。按文件归属协调要求未修改该文件。未运行 `assemble*`、安装或删除 APK。
- 多轮设备检查均未发现连接设备；`emulator -list-avds` 也没有已配置的 AVD。当前没有可用于采集修复后 Dialog 全屏截图的目标。
- 因此本轮不能声称 UI 验收通过，也不能声称已验证顶部状态栏和底部导航区域的实际表现。
- 全项目主编要求 baseline 收集完成并通知构建空闲后再运行同目录 Gradle。最后复查仍有 Gradle daemon PID 23156；本轮遵从协调，不启动新 Gradle 或终止该进程。

## 接续条件

需要可调试的 Android 设备或已有可运行目标，再分别打开朗读面板和阅读样式面板，采集包含顶部状态栏与底部导航区域的完整画面；同时记录 Android API、导航模式、状态栏沉浸开关和导航栏沉浸开关。遵守用户“不构建安装包”约束；设备连接本身不授权重新打包或安装。

本轮保留工作区其他改动，不提交或推送，不结束其他构建进程。
