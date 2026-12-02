# 预注入 JS 机制详解

适用：订阅源 preloadJs 与使用 WebJsExtensions 的网页容器。它不是所有 WebView、所有书源规则都自动拥有的能力。Rhino 的 @js: 和网页中的 JavaScript 是不同运行环境。

## 注入范围

订阅真实网页通过配置 preloadJs 接入脚本桥；订阅 startHtml 与本地 HTML 详情还有强制注入基础桥的路径，即使 preloadJs 为空也可能可用。具体入口以 ReadRssViewModel.clHtml / loadStartHtml 为准，不能由其中一个入口推断所有网页行为。

WebJsExtensions.JS_INJECTION 把 java/source/cache 与异步封装放在 IIFE 局部作用域。preloadJs 在这个作用域内执行；网页要使用某个局部函数，必须主动导出到 window。

## 最小示例

以下为示例数据；把这段填入预注入 JS：

```javascript
window.appAjax = ajaxAwait;
```

网页脚本中再调用已导出的函数（地址需换成自己的服务）：

```javascript
window
  .appAjax("https://example.com/")
  .then(function (text) {
    document.getElementById("content").textContent = text;
  })
  .catch(function (error) {
    document.getElementById("content").textContent = String(error);
  });
```

页面需自行提供 id 为 content 的元素。仅导出需要的能力；不应向不可信网页暴露完整 java 对象。

## 同步桥与异步封装的差异

Rhino 的 java.get/head/post 接收 Java Map，返回 Jsoup Connection.Response；WebJsExtensions 同名同步桥接收 JSON 字符串请求头，get/post 返回 body 字符串，head 返回响应头 JSON 文本。不能把一种环境的示例原样复制到另一种。

ajaxAwait、getAwait、postAwait、connectAwait 等通过请求编号桥接回调返回 Promise。connectAwait 返回 body 文本，不是带 code()/headers() 的 StrResponse 对象。异步封装的参数以 WebJsExtensions.kt 的 request 分派为准。

## 边界与排查

- `java` 是宿主桥，不是浏览器内置对象；缺少注入时会不可用。
- preloadJs 先于页面业务代码运行不代表 DOM 已完整；访问节点需等待相应 DOM 事件。
- 原生 HTTP 桥与网页 fetch/XHR 的同源、认证和错误语义不同。
- 页面切换、销毁或任务取消时，请处理 Promise 失败，不保证回调永远到达。
- 未做测量时不能承诺固定延迟或性能提升。

源码：`help/webView/WebJsExtensions.kt`、`ui/rss/read/ReadRssViewModel.kt`。

[订阅源规则](rssRuleHelp.md) · [订阅机制](订阅源机制详解.md) · [网络接口](legado_network_api.md)
