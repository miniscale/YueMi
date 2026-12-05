package io.legado.app.model

/** 阅读正文中的视频元数据；地址可附带书源约定的请求选项 JSON，不在这里请求媒体。 */
data class ReaderVideo(
    val src: String,
    val poster: String? = null,
    val title: String? = null,
    val mimeType: String? = null,
)
