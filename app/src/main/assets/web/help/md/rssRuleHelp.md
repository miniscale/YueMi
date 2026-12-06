# 订阅源规则帮助

- [阅读3.0(Legado)规则说明](https://mgz0227.github.io/The-tutorial-of-Legado/)　
- [书源帮助文档](https://mgz0227.github.io/The-tutorial-of-Legado/Rule/source.html)　
- [订阅源帮助文档](https://mgz0227.github.io/The-tutorial-of-Legado/Rule/rss.html)　
- 辅助键盘❓中可插入URL参数模板,打开帮助,js教程,正则教程,选择文件
- 规则标志, {{......}}内使用规则必须有明显的规则标志,没有规则标志当作js执行

```
@@ 默认规则,直接写时可以省略@@
@XPath: xpath规则,直接写时以//开头可省略@XPath
@Json: json规则,直接写时以$.开头可省略@Json
: regex规则,不可省略,只可以用在书籍列表和目录列表
```

- 小白如何添加某个网址作为订阅源

> 只需要把单URL的可选框勾选上，然后把源名称和源URL填写好即可。

- jsLib、并发率、CookieJar、登录UI、请求头代理、封面解密等重复说明见书源帮助

- 列表规则留空时的默认解析

> 列表规则为空或仅含空白时，按 RSS XML 中的 `<item>` 条目解析，读取标题、链接、描述、发布时间和 `content:encoded` 内容；图片可来自 `media:thumbnail`、图片类型的 `enclosure`，也可从描述或内容中提取。
>
> 默认解析不读取 Atom 的 `<entry>`，也不返回下一页地址。Atom、普通网页或需要翻页的订阅源，应填写相应的列表及字段规则；需要翻页时还需配置下一页规则。

- 订阅源类型

> 网页：用内置浏览器加载正文内容。\
> 图片：链接规则或正文规则得到图片链接，点击文章就会显示链接对应的图片。\
> 视频：链接规则或正文规则得到视频链接，点击文章就会使用内置视频播放器进行播放。

- 预加载

> 启用后会提前预加载相邻分类内容，瀑布流样式时会提前加载下一页内容。

- 优先加载缓存

> 启用后加载网页会优先加载缓存内容，而不是从网络加载。如果缓存不存在才从网络加载。\
> **应用场景**：
>
> 1. RSS阅读界面：用户阅读文章正文时，WebView会优先加载缓存的网页内容。\
> 2. 规则执行：`java.webView()` 等方法使用各自的 `cacheFirst` 参数（默认 false），不会因为勾选此项而自动改为 true。\
>    **实际效果**：
>    启用时：如果之前访问过相同URL，直接从缓存读取，加载速度快，节省流量。\
>    未启用时（默认）：按照标准HTTP缓存策略，由WebView根据缓存控制头决定是否使用缓存。

- 网页JS

> `window.close()` 关闭浏览器界面。\
> `screen.orientation.lock()` 全屏后可控制屏幕方向。

- 预注入Js规则

> 在网页加载前就注入到网页的js代码。

- 在预注入Js规则额外支持的内置浏览器函数

> 需要在其它地方调用的话，在预注入Js规则将需要的函数挂到window上，类似于使用声明。

```js
//在预注入Js规则里
window.ajaxAwait = ajaxAwait;
window.run = run;
//在网页内容
window.ajaxAwait("https://example.com").then((r) => alert(r));
run("java.toast('调用阅读函数')");
```

> 异步函数，函数参数和返回结果类型均为字符串

```js
//执行阅读函数代码字符串，并返回字符串结果
run("java.toast('执行成功');'成功'")
  .then((r) => alert(r))
  .catch((e) => alert("执行出错:" + e));
//用java.ajax异步访问
ajaxAwait(url, callTimeout);
//用java.connect异步访问，返回响应体字符串
connectAwait(url, header, callTimeout);
//返回响应体结果
getAwait(url, header, callTimeout);
//返回序列化后的响应头
headAwait(url, header, callTimeout);
//返回响应体结果
postAwait(url, body, header, callTimeout);
//用java.webView异步访问
webViewAwait(html, url, js, cacheFirst);
//用java.webViewGetSourceAwait异步访问
webViewGetSourceAwait(html, url, js, sourceRegex, cacheFirst, delayTime);
//同java.createSymmetricCrypto(transformation, key, iv).decryptStr(data)
decryptStrAwait(transformation, key, iv, data);
//同java.createSymmetricCrypto(transformation, key, iv).encryptBase64(data)
encryptBase64Await(transformation, key, iv, data);
//同java.createSymmetricCrypto(transformation, key, iv).encryptHex(data)
encryptHexAwait(transformation, key, iv, data);
//同java.createSign(algorithm).setPublicKey(publicKey).setPrivateKey(privateKey).signHex(data)
createSignHexAwait(algorithm, publicKey, privateKey, data);
//同java.downloadFile(url)
downloadFileAwait(url);
//同java.readTxtFile(url)
readTxtFileAwait(path);
//同java.importScript(url)
importScriptAwait(url);
//同java.getString(ruleStr, mContent)
getStringAwait(ruleStr, mContent);
```

> 脚本桥的受信范围与旧代码迁移

启动页或预注入页面只向应用初次加载的 HTTP(S) 来源授权，来源包含协议、主机和有效端口。同来源主页面重载仍可调用上述异步函数；跨来源导航和 iframe 的直接消息调用会被拒绝。同来源 iframe 与主页面属于浏览器的同一信任域，不能作为互不信任的内容混载。无法确定来源、非 HTTP(S) 页面或系统 WebView 不支持安全消息桥时不开放该能力，请更新系统 WebView。

页面不再持有同步的 `java`、`source`、`cache` 原生对象，也不通过全局缓存交换异步结果。受信主页面需要执行阅读函数时，改用 `run` 或上面的专用异步函数，参数和结果按字符串传递；`run` 中的阅读脚本仍可使用其原有上下文。

```js
// 在受信主页面调用，等待阅读端脚本执行完成
run("java.put('cs', 'v'); java.toast('调用阅读函数'); '成功'")
  .then((result) => console.log(result))
  .catch((error) => console.error(error));
```
