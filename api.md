# 阅读[API](/app/src/main/java/io/legado/app/api/controller)

## 对于[Web](/app/src/main/java/io/legado/app/web/)的配置

您需要先在设置中启用"Web 服务"。

## 使用

### Web

以下说明假设您的操作在手机本机进行，且 HTTP 端口为1234。实际默认端口为1122，以 Web 服务显示的地址为准；WebSocket 使用 HTTP 端口加1。\
如果您要从其他设备访问阅读，请将`127.0.0.1`替换成手机IP。

#### 鉴权与请求格式

开启 Web 服务鉴权后，以下 HTTP API（包括封面、正文图片）和 WebSocket 握手都需要携带设置中的令牌。支持以下三种方式，按列出的顺序取第一个存在的值：

- 查询参数`token=令牌`
- 请求头`Authorization: Bearer 令牌`
- 请求头`token: 令牌`

HTTP 鉴权失败返回状态码`401`，正文为`{"isSuccess":false,"errorMsg":"Unauthorized: invalid or missing token"}`。WebSocket 鉴权失败不会建立连接。静态 Web 页面不经过此 API 鉴权。

除另行说明外，POST 请求BODY直接传 UTF-8 编码的 JSON 文本，不是表单字段，也不是再用引号包裹一次的 JSON 字符串。当前 JSON BODY 读取依赖`Content-Length`，最大32 MiB；无此请求头时按无BODY处理。URL 查询参数中的源地址、书籍地址和图片地址等应进行 URL 编码，避免其中的`&`、`#`等被当作外层 URL 的一部分。

#### 返回格式

普通 HTTP API 返回[ReturnData](/app/src/main/java/io/legado/app/api/ReturnData.kt)的 JSON 对象，字段为`isSuccess`（是否成功）、`errorMsg`（错误信息）和`data`（结果）。失败时`data`可能省略，不能只凭 HTTP 状态码判断业务成功。具体`data`类型由接口决定：书源、书架、目录通常为对象或数组，正文为字符串；空书源列表、空书架目前返回业务失败。

封面和正文图片成功时直接返回图片内容（PNG，正文气泡图片也可能为 SVG），失败时可能返回上述 JSON。WebSocket 不使用此包装：调试接口发送日志文本，搜索接口分批发送搜索结果 JSON 数组，也可能发送错误文本。

#### 插入单个书源or订阅源

请求BODY内容为单个`JSON`对象，\
书源格式参考[BookSource](/app/src/main/java/io/legado/app/data/entities/BookSource.kt)，订阅源格式参考[RssSource](/app/src/main/java/io/legado/app/data/entities/RssSource.kt)。源名称和源地址不能为空。

```
URL = http://127.0.0.1:1234/saveBookSource
URL = http://127.0.0.1:1234/saveRssSource
Method = POST
```

#### 插入多个书源or订阅源

请求BODY内容为`JSON`数组，\
元素格式分别参考[BookSource](/app/src/main/java/io/legado/app/data/entities/BookSource.kt)和[RssSource](/app/src/main/java/io/legado/app/data/entities/RssSource.kt)。`data`返回实际保存的源数组；名称或地址为空的元素会跳过。

```
URL = http://127.0.0.1:1234/saveBookSources
URL = http://127.0.0.1:1234/saveRssSources
Method = POST
```

#### 获取书源or订阅源

`url`为已保存的源地址，不是用于下载源JSON的导入链接。

```
URL = http://127.0.0.1:1234/getBookSource?url=xxx
URL = http://127.0.0.1:1234/getRssSource?url=xxx
Method = GET
```

#### 获取所有书源or订阅源

```
URL = http://127.0.0.1:1234/getBookSources
URL = http://127.0.0.1:1234/getRssSources
Method = GET
```

#### 删除多个书源or订阅源

请求BODY内容为`JSON`数组，\
元素格式分别参考[BookSource](/app/src/main/java/io/legado/app/data/entities/BookSource.kt)和[RssSource](/app/src/main/java/io/legado/app/data/entities/RssSource.kt)，不是源地址字符串数组。

```
URL = http://127.0.0.1:1234/deleteBookSources
URL = http://127.0.0.1:1234/deleteRssSources
Method = POST
```

#### 调试源

`tag`为已保存的源地址。书源调试的`key`不能为空，用作调试关键词；订阅源调试的`key`可为空。以下`String`表示字符串值，发送时须使用合法JSON。

```
URL = ws://127.0.0.1:1235/bookSourceDebug
URL = ws://127.0.0.1:1235/rssSourceDebug
Message = { "key": "String", "tag": "String" }
```

#### 获取替换规则

`data`为序列化后的规则数组JSON字符串，需再解析一次才能得到数组。

```
URL = http://127.0.0.1:1234/getReplaceRules
Method = GET
```

#### 替换规则管理

请求BODY内容为`JSON`对象，\
替换规则参考[这个文件](/app/src/main/java/io/legado/app/data/entities/ReplaceRule.kt)。以下`ReplaceRule`表示单个规则对象，`String`表示字符串值，均为类型占位符。

##### 删除

```
URL = http://127.0.0.1:1234/deleteReplaceRule
Method = POST
Body = ReplaceRule
```

##### 插入

```
URL = http://127.0.0.1:1234/saveReplaceRule
Method = POST
Body = ReplaceRule
```

##### 测试

`data`返回测试文本`text`的替换结果。

```
URL = http://127.0.0.1:1234/testReplaceRule
Method = POST
Body = { "rule": ReplaceRule, "text": String }
```

#### 搜索在线书籍

若想获取对应书籍的目录正文，请先**插入书籍**；搜索结果本身不会加入书架。如果试读后决定不保留，请**删除书籍**，同时清理缓存。

```
URL = ws://127.0.0.1:1235/searchBook
Message = { "key": "String" }
```

#### 插入书籍

请求BODY内容为单个`JSON`对象，\
格式参考[这个文件](/app/src/main/java/io/legado/app/data/entities/Book.kt)。

```
URL = http://127.0.0.1:1234/saveBook
Method = POST
```

#### 删除书籍

请求BODY同样为单个[Book](/app/src/main/java/io/legado/app/data/entities/Book.kt)对象，通过`bookUrl`定位书架记录；删除时也会清理该书缓存。

```
URL = http://127.0.0.1:1234/deleteBook
Method = POST
```

#### 获取所有书籍

```
URL = http://127.0.0.1:1234/getBookshelf
Method = GET
```

获取APP内的所有书架书籍。

#### 获取书籍章节列表

```
URL = http://127.0.0.1:1234/getChapterList?url=xxx
Method = GET
```

`url`为书籍的`bookUrl`。返回指定图书的章节列表；目录尚未缓存时会尝试刷新，需要先将书籍保存到书架。

#### 刷新书籍章节列表

```
URL = http://127.0.0.1:1234/refreshToc?url=xxx
Method = GET
```

重新获取并保存指定书架图书的目录，`data`返回章节数组。

#### 获取书籍内容

```
URL = http://127.0.0.1:1234/getBookContent?url=xxx&index=1
Method = GET
```

`url`为书籍的`bookUrl`，`index`使用目录返回的章节序号（从0开始），不是章节URL。先获取章节列表，再请求指定章节；`data`为处理后的正文字符串，可能含图片标记。可选参数`includeTitle=true`用于包含章节标题，默认不包含。

#### 获取封面

`path`为封面地址，成功时直接返回PNG图片。

```
URL = http://127.0.0.1:1234/cover?path=xxxxx
Method = GET
```

#### 获取正文图片

`url`为已保存书籍的`bookUrl`，`path`为图片地址；`width`默认640，允许范围为1至8192。

```
URL = http://127.0.0.1:1234/image?url=${bookUrl}&path=${picUrl}&width=${width}
Method = GET
```

#### 保存书籍进度

请求BODY内容为单个`JSON`对象，\
格式参考[这个文件](/app/src/main/java/io/legado/app/data/entities/BookProgress.kt)。通过`name`和`author`匹配已保存的书籍。

```
URL = http://127.0.0.1:1234/saveBookProgress
Method = POST
```

其他 HTTP 接口的完整路径与方法分派见[HttpServer](/app/src/main/java/io/legado/app/web/HttpServer.kt)，入参及返回值见对应[Controller](/app/src/main/java/io/legado/app/api/controller)。

### 一键导入URL

[一键导入](/app/src/main/java/io/legado/app/ui/association/OnLineImportActivity.kt)通过 Android 链接唤起APP并显示导入界面，不依赖 Web 服务。支持`legado`和`yuedu`两种 scheme，例如：

```
legado://import/bookSource?src=URL_ENCODED_SOURCE_URL
legado://import/rssSource?src=URL_ENCODED_SOURCE_URL
legado://import/replaceRule?src=URL_ENCODED_SOURCE_URL
```

`src`是供APP下载导入内容的地址，应将完整地址作为一个查询参数值进行URL编码，不是源对象内部的`bookSourceUrl`或`sourceUrl`。HTTP 的`saveBookSource(s)`、`saveRssSource(s)`接收源JSON对象或数组，不会把BODY中的URL字符串当作导入地址下载。

### [Content Provider](/app/src/main/java/io/legado/app/api/ReaderProvider.kt)

- 当前[Manifest](/app/src/main/AndroidManifest.xml)导出的`ReaderProvider`未配置读写权限，不要求原文档所述的`io.legado.READ_WRITE`权限，也不使用 Web 服务令牌。
- `providerHost`为实际安装包的`applicationId + ".readerProvider"`，不同flavor及debug/release可能不同，请勿固定使用其他版本的包名。
- 以下出现的`providerHost`请自行替换；不需要先启动 Web 服务。
- 查询返回一行一列（列名`result`）的Cursor。先检查Cursor非空并调用`moveToFirst()`，再用`Cursor.getString(0)`取出完整`ReturnData` JSON，而不是直接得到`data`。
- `insert`当前返回`null`；`delete`对匹配的删除接口返回`0`，未匹配的URI返回`-1`，这些返回值不能作为业务成功的确认。

#### 插入单个书源or订阅源

创建`Key="json"`的`ContentValues`，值为单个源对象的`JSON`文本，\
元素格式分别参考[BookSource](/app/src/main/java/io/legado/app/data/entities/BookSource.kt)和[RssSource](/app/src/main/java/io/legado/app/data/entities/RssSource.kt)。

```
URL = content://providerHost/bookSource/insert
URL = content://providerHost/rssSource/insert
Method = insert
```

#### 插入多个书源or订阅源

创建`Key="json"`的`ContentValues`，值为源对象的`JSON`数组文本，\
元素格式分别参考[BookSource](/app/src/main/java/io/legado/app/data/entities/BookSource.kt)和[RssSource](/app/src/main/java/io/legado/app/data/entities/RssSource.kt)。

```
URL = content://providerHost/bookSources/insert
URL = content://providerHost/rssSources/insert
Method = insert
```

#### 获取书源or订阅源

获取指定`url`对应的源信息。`url`为已保存的源地址，应进行URL编码。\
用`Cursor.getString(0)`取出返回结果。

```
URL = content://providerHost/bookSource/query?url=xxx
URL = content://providerHost/rssSource/query?url=xxx
Method = query
```

#### 获取所有书源or订阅源

获取APP内的所有书源或订阅源。\
用`Cursor.getString(0)`取出返回结果。

```
URL = content://providerHost/bookSources/query
URL = content://providerHost/rssSources/query
Method = query
```

#### 删除多个书源or订阅源

将源对象的`JSON`数组文本作为`ContentResolver.delete(uri, selection, selectionArgs)`的`selection`参数传入，`selectionArgs`不使用。这里不接收`ContentValues`，`selection`也不是SQL筛选条件。\
元素格式分别参考[BookSource](/app/src/main/java/io/legado/app/data/entities/BookSource.kt)和[RssSource](/app/src/main/java/io/legado/app/data/entities/RssSource.kt)。

```
URL = content://providerHost/bookSources/delete
URL = content://providerHost/rssSources/delete
Method = delete
```

#### 插入书籍

创建`Key="json"`的`ContentValues`，值为单个书籍对象的`JSON`文本，\
格式参考[这个文件](/app/src/main/java/io/legado/app/data/entities/Book.kt)。

```
URL = content://providerHost/book/insert
Method = insert
```

#### 获取所有书籍

获取APP内的所有书架书籍。\
用`Cursor.getString(0)`取出返回结果。

```
URL = content://providerHost/books/query
Method = query
```

#### 获取书籍章节列表

获取指定图书的章节列表，`url`为书籍的`bookUrl`。\
用`Cursor.getString(0)`取出返回结果。

```
URL = content://providerHost/book/chapter/query?url=xxx
Method = query
```

#### 刷新书籍章节列表

重新获取并保存指定书架图书的目录，返回结果从Cursor读取。

```
URL = content://providerHost/book/refreshToc/query?url=xxx
Method = query
```

#### 获取书籍内容

获取指定图书的第`index`章节的正文，`url`为书籍的`bookUrl`，`index`使用目录返回的序号（从0开始）。\
用`Cursor.getString(0)`取出返回结果。Provider目前只转发`url`、`index`和`path`参数，不支持HTTP接口的`includeTitle`参数。

```
URL = content://providerHost/book/content/query?url=xxx&index=1
Method = query
```

#### 获取封面

此URI同样返回Cursor中的`ReturnData` JSON，不是图片流。如需直接获取PNG图片，请使用Web的`/cover`接口。

```
URL = content://providerHost/book/cover/query?path=xxxx
Method = query
```
