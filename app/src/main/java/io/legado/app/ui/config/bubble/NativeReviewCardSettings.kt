package io.legado.app.ui.config.bubble

import io.legado.app.help.config.AppConfig

/** 原生评论卡片的持久化开关，允许在状态测试中替换 Android 配置访问。 */
interface NativeReviewCardSettings {
    var enabled: Boolean
}

/** 保留现有 AppConfig 存储语义，仅在实际读取或写入时访问配置。 */
internal class AppConfigNativeReviewCardSettings : NativeReviewCardSettings {
    override var enabled: Boolean
        get() = AppConfig.nativeReviewCardEnabled
        set(value) {
            AppConfig.nativeReviewCardEnabled = value
        }
}
