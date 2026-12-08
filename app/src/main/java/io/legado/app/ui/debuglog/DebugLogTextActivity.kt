package io.legado.app.ui.debuglog

import io.legado.app.ui.code.CodeEditActivity

/**
 * 日志文本的独立只读查看入口。
 *
 * 使用 standard 实例，避免复用 CodeEditActivity 的 singleTask 实例时显示旧内容，
 * 同时保留底层编辑器尚未保存的文本；只读正文沿用 cacheKey 通道加载。
 */
class DebugLogTextActivity : CodeEditActivity()
