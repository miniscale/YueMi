# Data URL 使用指南

适用：AnalyzeUrl 的 `data:` 分支。字符串请求返回内联字节的**十六进制字符串**，不是可直接交给 HTML 选择器的文本；二进制 `getByteArray` 路径要求 Base64。网页、封面和正文图片还各有自己的加载器，不能以此保证所有位置均完整支持所有 Data URL 形式。

## 构造文本

```javascript
var html = "<h1>中文测试</h1>";
var url = "data:text/html;charset=utf-8;base64," + java.base64Encode(html);
```

格式为 `data:媒体类型[;base64],内容`。推荐用应用的编码函数生成完整 Base64，不要复制带省略号的字符串，也不要在 Base64 后混入原始 HTML。直接文本模式的逗号、百分号及 URL 选项拆分会增加歧义，复杂内容优先 Base64。

## 读取并解码文本响应

下面是书源 Rhino JS 中的示例数据，仅演示 UTF-8 文本的构造、读取和解码，不是可直接导入的完整书源：

```javascript
var html = "<h1>中文测试</h1>";
var url = "data:text/html;charset=utf-8;base64," + java.base64Encode(html);
var hex = java.ajax(url);
if (hex == null || !/^(?:[0-9a-fA-F]{2})*$/.test(String(hex))) {
  throw new Error("未取得有效的十六进制响应");
}
var decoded = java.hexDecodeToString(String(hex));
java.log(decoded);
```

`java.ajax` 直接取 `getStrResponse().body`；在 `data:` 分支，这个 body 是字节的十六进制表示。示例解码后才得到原来的 `<h1>中文测试</h1>`。普通 HTTP 文本响应不具有这一约定，不能不加区分地调用 `hexDecodeToString`。

将 Data URL 用于搜索、详情、目录或正文 URL 时，相应解析入口也会收到十六进制内容，必须先转换成目标文本再解析。直接使用 `bookList: "tag.h1"`、`chapterList: "tag.li"` 或 `content: "@js:result"` 不会自动完成解码；只修改正文规则也不能修复前面几个阶段。本节不提供未经完整链路验证的书源 JSON。

## 行为边界

- Data URL 是内联数据，不天然具有可解析相对路径的 HTTP 基址。嵌入资源与跳转应使用完整 URL。
- `data:` 分支先于本地调试、普通网络和 WebView 请求分支执行，解码字节后立即包装为十六进制响应。追加 WebView 选项不会让它执行页面脚本；需要浏览器执行时使用对应 WebView API 并核对返回语义。
- 上面的 `hexDecodeToString` 用于 UTF-8 文本。其他字符集或二进制内容应按原始字节及实际编码处理，不要当作 UTF-8 HTML。
- Base64 会扩大体积；大数据会增加书源序列化、日志和内存开销，不承诺固定容量上限或性能收益。
- data 响应可能使用合成状态码，不能据此验证某个远程服务成功。不要用 `data:book/1` 这类无逗号、无内容的伪地址冒充可请求页面。

源码：`model/analyzeRule/AnalyzeUrl.kt` 的 `getDataUrlHexContent` 与 `getByteArrayAwait` 分支；`help/JsExtensions.kt` 的 `ajax`、`base64Encode` 与 `hexDecodeToString`。

[URL 与规则](ruleHelp.md) · [JS 函数](jsHelp.md) · [网络接口](legado_network_api.md)
