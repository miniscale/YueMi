# 协程使用规范（项目级约定）

> 本文件是 Legado_Max 的强制协程约定。项目有一套**自研的链式协程包装**（`io.legado.app.help.coroutine.Coroutine`），
> 与原生 `launch`/`async` 的用法和语义都不同。新人不看本文档极易写错。

## 1. 项目协程 API 总览

所有 `execute` 方法最终都收敛到 `Coroutine.async()`：

```kotlin
// BaseViewModel.kt（execute/executeLazy/submit 仅定义于 BaseViewModel、BaseDialogFragment、BaseService）
fun <T> execute(
    scope: CoroutineScope = viewModelScope,   // 各宿主类默认值不同，见下
    context: CoroutineContext = Dispatchers.IO,   // 业务逻辑执行线程
    start: CoroutineStart = CoroutineStart.DEFAULT,
    executeContext: CoroutineContext = Dispatchers.Main, // 回调执行线程
    semaphore: Semaphore? = null,
    block: suspend CoroutineScope.() -> T
): Coroutine<T>
```

| 宿主类               | `scope` 默认值   | 文件                         |
| -------------------- | ---------------- | ---------------------------- |
| `BaseViewModel`      | `viewModelScope` | `base/BaseViewModel.kt`      |
| `BaseDialogFragment` | `lifecycleScope` | `base/BaseDialogFragment.kt` |
| `BaseService`        | `lifecycleScope` | `base/BaseService.kt`        |

> ⚠️ `BaseActivity` / `BaseFragment` **不提供** `execute`/`executeLazy`/`submit`（实测调用会报 `Unresolved reference 'execute'`）。
> Activity / Fragment 侧的一次性任务：优先下沉到 `ViewModel` 用 `execute`；确需在界面就地做的（如即时读取），
> 用 `lifecycleScope.launch { withContext(IO) { … } }`（参考 `BookSourceEditActivity.alertGroups`）。

返回的 `Coroutine<T>` 是本项目的**链式包装类**（见 [`Coroutine.kt`](../../app/src/main/java/io/legado/app/help/coroutine/Coroutine.kt)），不要与原生 `launch` 返回的 `Job`、`async` 返回的 `Deferred<T>` 混淆。支持链式方法：

```kotlin
execute {
    // Dispatchers.IO 上执行，suspend 写法
    repository.loadBook()
}
.timeout(8_000)              // 可选，超时控制
.onStart { /* 开始回调，默认 Main */ }
.onSuccess { value ->        // 默认 Dispatchers.Main 回调
    updateUI(value)
}
.onError { t ->              // 默认 Dispatchers.Main 回调
    toastIt(t)
}
.onFinally { /* 收尾回调；取消后不要依赖其中的挂起工作 */ }
.onErrorReturn(fallback)     // 非 null 兜底值走 onSuccess；null 不消费异常
```

每个回调可单独指定 `context` 参数切换线程，例如 `.onSuccess(context = Dispatchers.Default) { ... }`。

`.timeout(timeMillis)` 仅将本任务自身的超时转换为 `java.util.concurrent.TimeoutException`，进入 `onError` 并执行收尾；父作用域取消或父层超时仍保持 `CancellationException`，不能当成业务失败重试。合法的 nullable 返回值（包括 `null`）仍是成功结果。错误提示、重试入口和 loading 收尾必须分别覆盖这些情况，不能把超时显示为成功空结果。

## 2. 强制规则

1. **`ViewModel`（继承 `BaseViewModel`）里启动一次性任务，用 `execute`，不要裸 `viewModelScope.launch { }`。**
   理由：项目里 99% 的现有代码是 `execute` 链式风格，错误处理、线程切换、取消语义已统一。混用裸 `launch` 会让错误处理散落各处。
   **Activity / Fragment 没有 `execute` 可用**：一次性任务优先下沉到 `ViewModel` 用 `execute`（UI 持有 `viewModel` 即可 `viewModel.execute { … }`）；确需在界面就地做的用 `lifecycleScope.launch { withContext(IO) { … } }`。
   **例外——Compose 屏幕**：Compose 侧的 ViewModel 不继承 `BaseViewModel`，没有 `execute` 可用；一次性增删改用 `viewModelScope.launch` + `try-catch`（更新 `UiState` + 抛 `Event`），见 `compose/state-events.md` §4.1.1。两者不冲突：`execute` 的 scope 默认就是 `viewModelScope`，取消语义相同，区别只在错误出口（回调链 vs try-catch）。
2. **`execute` 内禁止在 UI 线程做耗时操作。** 默认 `context = Dispatchers.IO`，网络/DB/文件 IO 直接写；CPU 密集（EPUB 解析、大量文本处理）显式传 `context = Dispatchers.Default`。
   `runOnUI` 是可从任意线程调用的主线程调度边界，以方法上的 `@AnyThread` 明确调用方契约、参数上的 `@MainThread` 明确回调契约；回调仅在主线程执行。不要把回调内 View / Toast 的线程要求反向传播为后台调用方的 Main 限制，也不要用注解代替实际线程切换。Lint 不能识别其 `Looper` 线程身份校验时，只在已确认主线程的直接回调调用语句上局部豁免 `ThreadConstraint`，保留方法及参数契约，并用真机测试覆盖主线程同步执行、后台线程转交主线程两条路径。位图压缩、`Bitmap.sameAs` 及文件写入仍应在工作线程执行，仪器测试同样遵守。
3. **禁止 `GlobalScope`、禁止 `CoroutineScope(Dispatchers.Main + SupervisorJob())` 手动全局 scope。**
   需要 Application 级后台任务（如缓存清理、定时同步）用 **WorkManager**，不要用长生命周期协程硬扛。
4. **禁止 `runBlocking` 出现在任何非测试代码中。**
5. **`Coroutine<T>` 的坑（源码注释原话）：如果协程太快完成，回调可能不执行。**
   即 `onSuccess` 依赖"任务还没完成时挂上回调"这个时序。不要在 `execute { }` 返回后**另起一个延迟任务**再去挂 `.onSuccess`。回调必须在返回值的同步链上挂完。
   需要稍后启动的场景，用 `executeLazy`（`CoroutineStart.LAZY`），先挂完回调再显式调用 `.start()`。`submit` 只是包装 `Deferred.await()`，仍使用默认启动方式，不能用于规避晚注册回调的时序问题（见 [`BaseViewModel.kt`](../../app/src/main/java/io/legado/app/base/BaseViewModel.kt)）。
6. **取消跟随 Scope 走**：`viewModelScope` 在 ViewModel clear 时取消，`lifecycleScope` 在宿主销毁时取消。不要在 `onDestroy` 里手动 cancel 这些 scope。
   需要手动取消单个任务时，持有 `execute` 返回的 `Coroutine<T>` 实例调用其取消方法。

## 3. Flow 使用位置

- **Repository 层**对外暴露 `Flow`（数据库监听、网络流），ViewModel 层消费。
- ViewModel 中按其类型用 `execute { collect { … } }` 或 `viewModelScope` 消费 Flow；View 界面用宿主的 `lifecycleScope` + `repeatOnLifecycle(STARTED)` 控制收集。Compose 状态用 `collectAsStateWithLifecycle()`，不要把界面的 `lifecycleScope` 当作 ViewModel 自身的 Scope。
- **禁止**在 Composable 函数体内直接 `collect` 或读数据库；用 `collectAsStateWithLifecycle()` 之类的桥接。
- 访问记录等页面专属的持续观察，上游也必须跟随可见生命周期停止；只在 UI 使用生命周期收集不能取消 ViewModel 自行启动的观察。需要立即停止查询时，显式取消页面观察 Job，并在恢复可见时重新订阅；分页查询保持固定窗口，不累积无界实体列表。
- 调度器监控的超时只报告未完成探针，不得每次超时再向堵塞的调度器提交新探针。每个目标最多保留一个在途探针，完成后再开始下一轮；关闭监控或重新初始化时取消其子任务。
- 一次性事件（导航、toast）不要塞进 `StateFlow`：View 侧走 `LiveEventBus`，Compose 侧走 `Channel<Event>`（缓冲区分档见 compose/state-events.md §4.1，双轨选型裁决见 live-event-bus-rules.md §3 与 README 速查表）。

## 4. Compose 场景红线

Compose 侧的规则以 compose 目录为准，本文件不再重复维护：

- Composable 禁止直接读 DB / 做耗时计算、`remember` / `derivedStateOf` 使用边界 → [compose/performance.md](compose/performance.md)
- 状态收集必须 `collectAsStateWithLifecycle()`、`LazyColumn` key + stable 参数、事件消费绑定生命周期 → [compose/state-events.md](compose/state-events.md)

## 5. 反面示例（看到就改）

```kotlin
// ❌ GlobalScope
GlobalScope.launch { ... }

// ❌ UI 线程读文件
override fun onCreate(...) {
    val txt = File(path).readText()   // 文件在 UI 线程读，ANR 预定
}

// ❌ 裸 launch 且不处理异常
viewModelScope.launch {
    val book = repo.load()
    updateUI(book)   // 抛异常直接崩，无人接
}

// ✅ 项目标准写法
execute {
    repo.load()
}.onSuccess { book -> updateUI(book) }.onError { t -> toastIt(t) }
```

## 6. 测试

- 单测中用 `kotlinx-coroutines-test` 的 `runTest`，配合 `Dispatchers.setMain`。
- `execute` 链在测试中通过 `context = UnconfinedTestDispatcher` 注入，验证 `onSuccess`/`onError` 链路。
