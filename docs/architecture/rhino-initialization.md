# Rhino 初始化与并发首次访问

> 适用范围：`modules/rhino` 的 HtmlUnit core-js 引擎，以及 App 启动时的 Java 包装器注册。本文记录当前设计，持续有效；实际实现以代码为准。

## 初始化边界

`RhinoScriptEngine` 是执行入口，也是首次初始化的同步边界。Kotlin 单例类初始化完成后，调用方才可继续；`initialize()` 用于只初始化、不执行脚本的调用方。

初始化按以下顺序进行：

1. 在单例初始化线程调用 `Context.getCurrentContext()`，完成 `Context` 及其依赖的类初始化。
2. 安装自定义全局 `ContextFactory`。后续 `Context.enter()` 创建 `RhinoContext`，保留 ES6、解释模式、ClassShutter、WrapFactory、调试器、指令观察和协程取消检查。
3. `App.initRhino()` 显式等待 `RhinoScriptEngine.initialize()` 返回，再读取 `NativeBaseSource.factory` 等包装器并注册。

预初始化只查询当前上下文，不调用 `Context.enter()`，因此不在线程上绑定上下文，也不提前创建默认工厂的上下文。不得把这一顺序改成只在 App 的异步初始化任务中预热：书源回调、段评和登录等入口可能更早并发执行。

## 为什么必须先完成 Context

实际依赖 HtmlUnit core-js 的静态初始化存在双向引用：

- `Context.<clinit>` 读取 `ScriptRuntime.emptyArgs`。
- `ScriptRuntime.<clinit>` 通过 `Kit.classOrNull` / `Class.forName` 初始化 `Context`。
- Java 包装器的父类 `NativeJavaObject.<clinit>` 会读取 `ScriptRuntime.ObjectClass`。

若一个线程先从包装器进入 `ScriptRuntime`，另一个线程先进入 `Context`，两者可能分别持有类初始化锁并互相等待。引擎单例在允许注册和执行之前，先由同一线程完成这些初始化，消除该交错。不要用请求超时处理这种阻塞：类初始化等待不会因协程取消而自动解除。

## 源码诊断缓存

引擎按源码内容复用诊断名称，用于异常的源码行定位；这不是编译脚本缓存。名称到源码的 LRU 与内容到名称的索引共用一个注册同步边界，命中时直接查询索引并刷新 LRU，避免每次执行都复制、遍历整个缓存。

两份映射共享字符串引用，最多保留 256 条、按 UTF-16 文本与每条 192 字节元数据估算不超过 2 MiB。LRU 字节淘汰、条数淘汰、显式移除与清空都通过 `entryRemoved` 同步清理内容索引；回调只移除仍指向旧名称的映射，避免迟到回调误删新注册。AndroidX 1.5.0 的移除回调在释放内部锁后调用，回调可进入注册使用的外部 monitor。

单份超预算源码不进入缓存，避免冲掉近期脚本；当前执行或已编译脚本仍持有自身源码供异常回退使用。跨脚本异常的上下文受近期缓存预算限制，不能为保留所有历史异常上下文而改回无界缓存。注册逻辑的回归需覆盖等值但不同实例、哈希碰撞、LRU 刷新、两种预算淘汰及并发移除/清空后的索引一致性。

## 回归验证

冷初始化回归必须使用独立 ClassLoader 或新 JVM，保证 `Context` 和 `ScriptRuntime` 尚未初始化；同一测试进程里只重复调用已预热引擎不能验证此问题。验证并发初始化与包装器访问可结束、自定义工厂仍生成 `RhinoContext`、预初始化不遗留线程上下文。

真机需冷启动后立即打开段评和书源登录，确认前者能离开加载状态、后者完成初始化并创建登录页面。若排查卡死，可在间隔后抓取两份 JDWP 全线程栈，检查是否始终分别停在上述 `<clinit>`，并确认受影响业务线程尚未进入网络请求。不要把不同进程或不同构建的栈混作同一故障证据。
