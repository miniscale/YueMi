# Web服务代码架构

> 适用范围：内嵌 Web 服务（HTTP / WebSocket）的代码结构与数据流。**有效**。

## 核心文件结构

```
app/src/main/java/io/legado/app/
├── service/
│   ├── WebService.kt          # Web服务主服务（后台运行、通知管理）
│   └── WebTileService.kt      # 快捷设置开关（Android 7.0+）
├── web/
│   ├── HttpServer.kt          # HTTP服务器（NanoHTTPD）
│   ├── WebSocketServer.kt     # WebSocket服务器（NanoWSD）
│   ├── ReadMe.md              # 说明文档
│   ├── socket/
│   │   ├── BookSourceDebugWebSocket.kt   # 书源调试WebSocket
│   │   ├── RssSourceDebugWebSocket.kt    # RSS源调试WebSocket
│   │   └── BookSearchWebSocket.kt        # 书籍搜索WebSocket
│   └── utils/
│       └── AssetsWeb.kt       # 静态资源服务
└── api/
    ├── ReturnData.kt          # API返回数据封装
    └── controller/
        ├── BookController.kt       # 书籍相关API
        ├── BookSourceController.kt # 书源相关API
        ├── RssSourceController.kt  # RSS源相关API
        └── ReplaceRuleController.kt # 替换规则API
```

## 服务架构

| 组件               | 端口               | 功能                            |
| ------------------ | ------------------ | ------------------------------- |
| WebService.kt      | -                  | 后台服务管理，WakeLock/WifiLock |
| HttpServer.kt      | 配置端口(默认1122) | REST API服务                    |
| WebSocketServer.kt | HTTP端口+1         | 实时通信服务                    |

## 访问认证

HTTP 管理 API 与 WebSocket 调试/搜索端点共用访问令牌认证。首次启用服务时默认开启认证并生成高熵令牌；只有用户明确关闭认证后才保持未认证模式。网页会话通过 Authorization Bearer 请求头携带令牌。静态网页资源仍可用于加载登录界面，但受保护的管理 API 与 WebSocket 连接在认证成功前不会执行操作。

内容提供器是独立的 Android 跨应用边界：读写操作需要应用签名级权限，同一应用 UID 的调用仍允许。Web 令牌不替代 Provider 的 Android 权限。

### 网页服务切换与会话边界

`modules/web/src/components/AuthSettings.vue` 以候选地址和候选 Bearer 单独验证 `getReadConfig`，验证期间不覆盖当前标签页凭据或 API 入口。只有严格的 `isSuccess=false` 且 `errorMsg=没有配置` 表示新服务没有保存阅读配置、可使用默认值；401、网络错误、其他业务错误与非法 JSON 均拒绝切换，成功配置必须解析为非空对象。

验证前及验证完成后都会触发可取消的 `legado:before-service-change`；正文卡片设置页在请求中或草稿未允许放弃时阻止离开，同地址更换令牌也遵守此保护。验证通过后保存规范化服务地址（用户选择优先于 `VITE_API`），令牌以 `legado.web.auth:<normalized service base>` 为键保存在当前标签页的 sessionStorage，区分主机、端口和路径。`authSession.persistToken` 仅为下一 document 保存新凭据，旧 document 的同地址请求仍使用旧凭据。

切换不调用 `setApiEntryPoint`，而由 `serviceNavigation.ts` 清除 `readingRecent` 和六个 session 阅读定位字段，并阻止旧阅读监听重新写回；随后通过 `history.replaceState` 将地址改为书架 `#/`，再调用 `location.reload()` 完整重建 document、Pinia、路由及设置快照。单独替换 hash 不会重建 document，不能作为服务切换。旧页 visibility/unload 的进度请求仍持原服务 API 与原 token，旧请求和 socket 回调不能污染新 document。保存或导航同步抛错时逆序恢复 token 的持久值与 document 凭据状态、服务地址、阅读定位、导航标记以及原 URL/history state；即使某一恢复步骤失败也继续尝试其余步骤，并明确提示部分恢复失败。导航标记始终撤销；凭据恢复失败时旧 document 仍固定使用原 token，避免新凭据污染继续工作的旧页面。

## HTTP API接口

### GET 请求

| 路径               | 功能          |
| ------------------ | ------------- |
| `/getBookSource`   | 获取单个书源  |
| `/getBookSources`  | 获取所有书源  |
| `/getBookshelf`    | 获取书架列表  |
| `/getChapterList`  | 获取章节目录  |
| `/refreshToc`      | 刷新目录      |
| `/getBookContent`  | 获取正文内容  |
| `/cover`           | 获取封面图片  |
| `/image`           | 获取正文图片  |
| `/getReadConfig`   | 获取阅读配置  |
| `/getRssSource`    | 获取RSS源     |
| `/getRssSources`   | 获取所有RSS源 |
| `/getReplaceRules` | 获取替换规则  |

### POST 请求

| 路径                 | 功能         |
| -------------------- | ------------ |
| `/saveBookSource`    | 保存书源     |
| `/saveBookSources`   | 批量保存书源 |
| `/deleteBookSources` | 删除书源     |
| `/saveBook`          | 保存书籍     |
| `/deleteBook`        | 删除书籍     |
| `/saveBookProgress`  | 保存阅读进度 |
| `/addLocalBook`      | 添加本地书籍 |
| `/saveReadConfig`    | 保存阅读配置 |
| `/saveRssSource`     | 保存RSS源    |
| `/saveReplaceRule`   | 保存替换规则 |
| `/testReplaceRule`   | 测试替换规则 |

`POST /testReplaceRule` 对普通字符串和正则模式均拒绝空 `pattern`，返回 `isSuccess=false`、`errorMsg=替换规则不能为空`，不产生预览内容；合法规则仍按原模式替换。正则编译或替换执行抛错时也返回失败，错误信息放在 `errorMsg`，`data` 保持为空，避免把异常堆栈当成成功预览。

## 正文卡片设置

网页书架的「基本设定 → 正文卡片设置」使用 `GET /getReviewCardSettings` 和 `POST /saveReviewCardSettings`，两条路径均进入现有 Web 服务认证检查。令牌按上述标签页会话规则隔离，通过 Authorization Bearer 请求头发送。

接口共用 `NativeReviewCardSettings` 的严格快照校验和原子持久化；仅允许四类正文卡片的显示、旧 SVG 转换、样式与排版字段，不能写任意偏好。ReturnData 的 data 为完整快照 JSON **字符串**，浏览器将 Long revision 保持为十进制字符串，提交时恢复数字字面量，避免 JavaScript 精度损失。

保存必须携带读取时的 revision，冲突、校验失败或写盘失败返回 isSuccess=false，页面保留草稿；重新读取或离开前须明确允许放弃编辑。保存成功后清理图片缓存并通知阅读页重新排版，不修改 Android 编辑页的私有草稿。加载损坏配置时接口返回错误，不提供可写的临时回退快照。

页面通过 `ReviewCardPreview.vue` 显示可收起的实时预览悬浮面板：桌面在右侧为面板预留空间，窄屏在底部展示并为表单末尾预留滚动空间。四类卡片使用明确标注的示例数据；几何尺寸、头像、标题占位符及 19 项文字排版直接读取当前草稿，不触发接口或自动保存。混排文案的段间距使用非空文字项的最大值应用到外层段落。CSS 像素近似映射 sp/dp，字体度量、配色和最终效果以 Android 阅读页为准。

## WebSocket接口

| 路径               | 功能      |
| ------------------ | --------- |
| `/bookSourceDebug` | 书源调试  |
| `/rssSourceDebug`  | RSS源调试 |
| `/searchBook`      | 书籍搜索  |

网页源调试组件从保存源开始持有本地会话，直到 WebSocket 真正关闭才允许下一次调试。重复回车或按钮请求不会创建额外连接；保存前捕获源、地址和关键词，业务保存失败不启动调试。网络错误只完成一次界面状态，并请求关闭连接；组件卸载时解除回调、关闭连接，迟到保存结果和旧连接回调不能重新启动或回填该组件。

此限制针对同一组件。服务端调试仍使用全局 `Debug`，书源和订阅源 WebSocket 的关闭处理尚无会话所有权校验；浏览器关闭事件也不是服务端清理完成的确认。跨标签页、离开后立即重开等场景仍需后端会话隔离，不能将前端去重视为已解决这些竞争。

## 关键扩展点

### 新增HTTP API

1. 在 `HttpServer.kt` 的 `when(uri)` 中添加新路由
2. 在 `controller/` 下创建对应的Controller

### 新增WebSocket服务

1. 继承 `NanoWSD.WebSocket`
2. 在 `WebSocketServer.kt` 注册新路径

### 修改服务配置

- 端口：`PreferKey.webPort`（默认1122）
- WakeLock：`PreferKey.webServiceWakeLock`

### 前端页面

- 静态资源位于 `assets/web/` 目录
- Vue前端源码位于 `modules/web/`

## 核心类说明

### WebService.kt

- 继承 `BaseService`，作为Android后台服务运行
- 管理HTTP和WebSocket服务器的生命周期
- 处理网络状态变化，动态更新通知栏IP地址
- 支持WakeLock和WifiLock保持服务运行

### HttpServer.kt

- 继承 `NanoHTTPD`，轻量级HTTP服务器
- 处理GET/POST请求，路由到对应Controller
- 支持CORS跨域请求
- 大数据响应使用Pipe流式传输

### WebSocketServer.kt

- 继承 `NanoWSD`，WebSocket服务器
- 根据URI路径创建不同的WebSocket处理器
- 用于实时调试和搜索功能

### ReturnData.kt

- API统一返回格式
- 字段：`isSuccess`、`errorMsg`、`data`
