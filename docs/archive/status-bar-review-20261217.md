# 状态栏沉浸候选修复审查记录

适用范围：本轮对 `app/src/main/java/io/legado/app/utils/ActivityExtensions.kt` 的未提交改动。状态：编译验证通过，界面未验收；不能将此记录视为截图问题已经解决的证明。

## 规范审查（Standards）

- `fullScreen()` 中状态栏和导航栏的对比度配置在 `SDK_INT >= Q` 分支内，未向 API 28 路径加入高版本调用。
- 未新增依赖。保留 `setDecorFitsSystemWindows(!immNav)` 和原有布局标记，未因状态栏透明选项改变导航栏的内容布局策略。
- 新注释使用简体中文。目标文件的 `git diff --check` 返回成功。
- `code-review`、`diagnosing-bugs` 技能在运行时加载返回 unknown；以上为人工审查，不声称运行过对应技能。

## 需求审查（Spec）

- 当前候选改动让 API 29+ 的 `isStatusBarContrastEnforced` 跟随 `transparentStatusBar`，不再以 `immNavigationBar` 为赋值前提；导航栏对比度也按其选项显式赋值。
- 用户第一张截图的布局对应 `ReadAloudDialog`，第二张对应 `ReadStyleDialog`；第一张不是独立的 `ReadAloudActivity`。两者拥有自己的 Dialog 窗口，不能仅凭 Activity 层改动认定面板窗口表现已符合需求。
- 用户提供的截图是底部面板局部图，不包含顶部时间、电量所在的完整状态栏。具体异常位置、复现设备及设置组合仍缺少运行证据。
- SDK 37 的 `Window.java` 文档说明：`setDecorFitsSystemWindows(true)` 会参考旧的布局标记，故不能沿用本轮早期“设为 true 就必然关闭状态栏铺展”的根因结论。
- 修改处理了可疑的系统遮罩配置耦合，但没有证据证明它就是截图问题的完整根因。最终结论为：候选修复，未通过界面验收。

## 验证记录

- 用户提出“不构建安装包”前曾执行 `assembleAppMaxDebug` 并成功；此后代码有收窄调整，该 APK 不作为最终版本验证依据。
- 收窄后的版本执行 `gradlew.bat :app:compileAppMaxDebugKotlin --console=plain`，`BUILD SUCCESSFUL in 2m`，46 个任务：8 executed、38 up-to-date，后台任务 `pwsh-8585e612fed444d9` 返回 exit code 0。未执行 APK 打包、安装。
- SDK 内的 adb 可用，未在 PATH 不代表未安装。多轮 `adb devices -l` 均仅返回标题，无连接设备。
- SDK 模拟器工具可用，但 `emulator -list-avds` 无输出，没有已配置的 AVD。
- 最后一次复查依然无设备；未生成修复后全屏截图，未运行设备 UI 验证。没有运行本轮单测或 lint，不能把其他会话的已有报告作为本轮通过证据。

## 接续条件

需要可调试的 Android 设备或已有可运行目标，再复现两个面板打开与关闭时的系统栏表现，采集包括顶部状态栏和底部导航区域的完整画面；同时记录 Android API、导航模式与两个沉浸开关状态。遵守用户“不构建安装包”约束；设备连接本身并不授权重新打包或安装。

本轮保留工作区其他改动，不提交或推送，不结束其他构建进程。
