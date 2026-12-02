package io.legado.app.help.config

import java.util.UUID

/** 导入视为复制，与原配置及同毫秒创建的配置保持独立身份。 */
internal fun newNavigationBarId(): String = "custom_${UUID.randomUUID()}"

/** 保留首条身份以兼容激活项；重复或空身份重新分配，不丢弃用户配置。 */
internal fun uniqueNavigationBarIds(ids: List<String?>): List<String> {
    val reserved = ids.filterNotNull().toMutableSet()
    val seen = mutableSetOf<String>()
    return ids.map { id ->
        if (!id.isNullOrBlank() && seen.add(id)) {
            id
        } else {
            var replacement: String
            do { replacement = newNavigationBarId() } while (!reserved.add(replacement))
            seen.add(replacement)
            replacement
        }
    }
}
