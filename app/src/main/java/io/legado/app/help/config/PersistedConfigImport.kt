package io.legado.app.help.config

/** 调用方持有配置锁；保存成功前不发布成功，保存失败则还原内存，方便重试。 */
internal fun <T> replaceConfigAndPersist(
    configs: MutableList<T>,
    incoming: T,
    name: (T) -> String,
    persist: () -> Unit
) {
    val index = configs.indexOfFirst { name(it) == name(incoming) }
    val previous = configs.toList()
    if (index >= 0) configs[index] = incoming else configs.add(incoming)
    try {
        persist()
    } catch (error: Throwable) {
        configs.clear()
        configs.addAll(previous)
        throw error
    }
}
