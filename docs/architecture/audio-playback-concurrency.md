# 音频播放请求与进度并发边界

> 适用范围：`app/src/main/java/io/legado/app/model/AudioPlay.kt` 的播放 URL 加载、播放器绑定和播放进度保存。本文记录当前实现的并发不变量；源码是最终契约。

## 播放选择身份

一次播放选择由 `AudioPlaybackKey(bookUrl, chapterIndex, generation)` 标识。切书、切章和显式 seek 都会产生新的 generation，因此相同章节索引不会把不同书籍或不同选择视为同一个请求。`loadingChapters` 保存完整 key，而不是裸章节索引。

`PlaybackBinding` 同时捕获 key、`Book` 和 `BookSource`，供网络回调、播放器采样和进度保存使用；回调不得重新读取可变的全局书籍坐标来决定是否发布结果。

## URL 加载状态机

`PlayUrlLoad.loadingKey` 是请求入场时固定的清理凭证；`PlayUrlLoad.binding` 可在同一选择的 seek 后更新，以便同一个 URL 请求使用最新播放器绑定，但不改变原请求的清理身份。

- 相同选择的重复 `loadOrUpPlayUrl()` 不得发起第二次网络请求。
- 旧请求完成时只清理自己的 `loadingKey`，不能移除新 generation 的同章请求。
- `finishPlayUrlLoad` 在 `progressSaveLock` 下通过 `finished` 标记幂等；`onCancel` 和 `onFinally` 重复到达时，后到回调不得再次清理重试请求。
- 空结果、失败提示、加载指示器和歌词回调只有在 `isCurrent(load.binding)` 时才能触达 UI；请求完成后的凭证清理不受当前性限制。

## 锁与协程边界

`progressSaveLock` 保护选择、绑定、坐标快照及 pending URL 状态；`loadingChapters` 的集合操作使用 `AudioPlay` 监视器。生产路径只按 `progressSaveLock → AudioPlay` 顺序嵌套，锁内不执行网络、数据库、规则脚本或 UI 回调。

进度保存先在锁内复制不可变标量和 `Book` 快照，再通过项目的 `Coroutine` 链提交到串行进度 dispatcher。章节标题解析在该串行写入器之外执行，完成后再次用 key 校验，避免旧选择覆盖当前标题或数据库状态。

## 回归覆盖

`AudioPlayUrlSeekRegressionTest` 覆盖：

- 同一章节 seek 两次仍只发起一次 URL 请求，并采用最后一次绑定；
- 同章节跨书请求并行存在，A→B→A 的旧完成不能清理当前 A；
- 同 generation 的重复 finish/重试不会清理新请求；
- 旧请求的空结果或失败不会发布歌词、toast 或清除当前加载指示器。

测试使用 JVM 协程调度器和 MockK 隔离网络、数据库及服务边界；未替代设备/端到端播放验证。
