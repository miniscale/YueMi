# 原生评论卡片 v1

> 适用范围：阅读页块级 SVG 评论卡片；当前有效。原生卡片是 Canvas 阅读器中的独立图片列绘制计划，不是 dp 数字气泡，也不是 WebView/Compose 评论页面。

## 兼容协议

保留原 `data:image/svg+xml;base64,...` 与原 URL 尾部选项，新增字符串 `nativeCard`，其内容为 UTF-8 JSON 的 Base64。仅 `style=full` 的 v1 元数据参与原生排版。关闭独立开关、未知版本、损坏/超限数据、不可容纳的完整卡片均保留原 SVG。原 SVG 的生成、图片地址、点击脚本与文件缓存保持不变。

`kind` 支持 `godReview`、`authorReview`、`authorSay`、`chapterSay`，字段契约见 [接入帮助](../../app/src/main/assets/web/help/md/bubbleHelp.md)。源端提供完整文字而不是 SVG 中已经截断的摘要。ID、群号和时间保留字符串；计数为非负整数。起点脚本采用 JavaScript 安全整数上限，拒绝舍入后的计数。

## 排版与绘制

1. `NativeReviewCard` 有界解析 URL 选项和 JSON；限制源/编码/解码长度、文本、列表、深度、重复字段及 Unicode 合法性，不运行脚本、不请求资源。
2. `TextChapterLayout` 在普通正文、全 TEXT 模式及 HTML 图片入口识别卡片，避免强制气泡/气泡 JS 预处理误识别。原图片仍写文件缓存，保留点击地址。
3. `NativeReviewCardRenderer.prepare` 按可用宽度、当前阅读字体快照和主题色创建 StaticLayout。作者正文、群说明、本章说全部测量，超页高回退原 SVG；神评可省略为单行摘要。首版不跨页拆卡、不加载头像，采用固定初字占位。
4. `ImageColumn` 持有绘制计划，不持有 Bitmap；`ImageProvider.getNativeCard` 使用独立 LRU 键缓存位图，驱逐后调用 `Prepared.render` 重新生成。缓存键包含数据、尺寸、字体、字号、文字/背景色与渲染版本。

卡片仍是正文外的图片块，页面文本只保留原图片占位空格，不把评论全文混入正文字数、TTS、正文段落号或字符位置。整卡点击沿用原脚本及用户图片点击设置，首版没有内部独立动作或文字选择。

## 回退与导出

图片缓存和原 src 不变，因此预览、保存和导出使用原 SVG，而不是原生卡片截图。原生分支不能仅跳过文件缓存；未知元数据也不能转成 dp 气泡。用户刷新章节后才会获得脚本新产生的元数据，不迁移历史章节缓存。

## 验证

- JVM：`NativeReviewCardTest` 检查 schema、文本保真、非法 UTF-8/JSON/Base64、重复字段、深度和资源边界。
- Android：`NativeReviewCardRendererTest` 检查实际文字测量、超高完整回退、画笔快照、缓存键及重绘。
- 外部脚本：离线 fixture 对照生成前后原 SVG、style/click、三个卡片数据、缓存版本、序列化失败回退及计数/编码边界；原脚本保留只读基线。
- 集成回归：普通/全 TEXT/HTML、日夜和字体切换、滚动/分页、图片点击设置、朗读定位、原 SVG 文件预览/保存/导出。
