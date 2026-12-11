# 后台 WebJs 与网络回退边界

适用范围：`BackstageWebView` 的 WebJs 规则宿主和 `CronetInterceptor` 跨引擎回退。本文描述当前实现；真实 Android WebView 与 Release/R8 行为仍需设备验收，JVM/Node 探针不能替代该验收。

## 受信规则与外站内容

`AnalyzeRule.getWebJsResult` 将不受信 HTML 交给 `BackstageWebView(isRule = true)`。规则可以使用用户授权书源的 `source`、`java`、`cache` 同步接口，因此不能让外站主动脚本与这些接口共享一个可执行文档。随机接口名只是名称隐藏，不是权限边界。

规则路径创建独立的一次性 WebView，不从 `WebViewPool` 获取，也不归还池。`StaticWebJsDocument.prepare` 用现有 Jsoup 解析并净化输入，删除子框架、base/meta、SVG/MathML、事件属性和可执行协议；保留 script 数据文本，JSON 类型保持选择器兼容，其余脚本改为惰性类型。文档 head 首位加入 CSP，禁止页面脚本、子框架、导航表单和外部资源。

原生宿主同时禁用文件/content/网络加载、拦截资源请求并拒绝导航。受信解析规则从原生 `evaluateJavascript` 入口执行，保留原有同步桥。调用结束、异常或取消后清除延迟回调、移除桥并销毁实例，避免带桥实例复用给主动网页。

普通后台网页/嗅探继续使用通用池，可执行网站脚本，但此路径不注册上述敏感桥。需要网站脚本生成 DOM 的书源，应先经普通 `java.webView` 得到 HTML，再交给 WebJs 静态解析。依赖子框架、SVG、base、外部样式或规则动态插入脚本的旧书源可能需要适配；创建独立实例也有额外成本，尚未测量设备耗时。

`result` 不再经过共享的 `webview_result` 内存键中转。它作为调用内字符串，以 JSON 字面量转义后注入，并处理 U+2028/U+2029；保持原 String 契约，不能将响应文本直接拼成可执行表达式。

## Cronet 的跨引擎回退

实际 HTTP 客户端安装的是 `CronetInterceptor`。引擎不可用且尚未尝试网络请求时，直接沿 OkHttp 原链执行；已经尝试 Cronet 后，`CronetFallbackPolicy.canReplay` 只允许未取消、无请求体的 GET、HEAD、OPTIONS 回退。POST、PUT、PATCH、DELETE 和未知方法不自动跨引擎重发，即使客户端没有收到响应，也不能推断服务端没有处理。

不允许重放时抛出带原始原因的 IOException；实际拦截器的安全读取回退也失败时，将 Cronet 错误附加为 suppressed exception。此策略不为其他层的业务重试或服务端幂等性作保证。写操作失败后应核对服务端结果再决定手动重试。

## 封面与异步选择的相邻约束

封面缓存由帮助层 `CoverCacheStore` 唯一持有，`CoverImageView` 的公开访问器保留为兼容委托，`CoverLoader` 和恢复流程直接访问帮助层。容量保持 33 个文字位图、99 个绘制判定；仅清 HTML 与清全部的失效范围保持区别。

首页长按条目的 RSS 类型经 `HomepageEntryGateway`/Repository 在 IO 查询，结果包含 origin、bookUrl，并用选择代次拒绝乱序回填；关闭和同身份重选同样推进代次。Compose 等结果匹配当前身份后才展示对应操作。

## 非打包验证与后续设备验收

本次对真实生产源作独立 Kotlin/Java 编译；JVM 净化探针检查主动入口，Node 仅检查同上下文桥与字符串模型。Cronet 故障探针提取实际 intercept 方法体，将传输替换为本地 TCP 服务，验证写入被接受后断开只提交一次、安全 GET 可以回退及双路径错误保留。它未加载 Android Cronet 原生引擎。

设备验收应使用哨兵登录资料而非真实凭据，覆盖主动脚本/事件/解析混淆、重定向与框架、取消及池复用、同步桥正常调用、并发 result 隔离，并分别验证 Debug 和 Release/R8。尤其需要确认 CSP 与原生 evaluateJavascript 的交互。本轮用户禁止构建安装包，因此这些项目仍为待验证。
