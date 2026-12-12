package io.legado.app.help.config

import java.io.File

/** 将主题资源引用统一为受管目录内的规范路径，清理时不触碰外部原图或仍有引用的文件。 */
internal object ThemeAssetFiles {
    data class Background(val path: String?, val night: Boolean)

    /**
     * 返回 [removed] 对应且已无引用的受管背景文件，调用方负责实际删除。
     * 相对文件名按日夜目录定位，网络地址通过 [urlFileName] 映射；外部原图不属于候选。
     * 任一引用或目录的规范路径无法解析时返回空列表，避免把无法判定误当成无引用。
     */
    fun orphanBackgrounds(
        removed: Background,
        references: List<Background>,
        dayDirectory: File,
        nightDirectory: File,
        urlFileName: (String) -> String,
    ): List<File> = runCatching {
        val roots = listOf(dayDirectory.canonicalFile, nightDirectory.canonicalFile)
        fun resolve(background: Background): File? {
            val path = background.path?.takeIf { it.isNotBlank() } ?: return null
            val root = roots[if (background.night) 1 else 0]
            return when {
                path.startsWith("https://", true) || path.startsWith("http://", true) ->
                    File(root, urlFileName(path))
                !path.contains('/') && !path.contains('\\') -> File(root, path)
                else -> File(path)
            }.canonicalFile
        }
        val target = resolve(removed) ?: return@runCatching emptyList()
        if (!target.isFile || roots.none { target.path.startsWith(it.path + File.separator) }) {
            return@runCatching emptyList()
        }
        if (references.any { resolve(it) == target }) return@runCatching emptyList()
        listOf(target)
        // 无法解析任一引用时，不能据此认定文件已无人使用。
    }.getOrDefault(emptyList())

    /** 组件 ID 只能定位根目录的直接子目录，避免导入的异常 ID 扩大删除范围。 */
    fun componentDirectory(root: File, id: String): File? {
        if (id.isBlank() || id == "." || id == ".." || id.any { it == '/' || it == '\\' }) return null
        return runCatching {
            val parent = root.canonicalFile
            File(parent, id).canonicalFile.takeIf { it.parentFile == parent }
        }.getOrNull()
    }

    /** 导入图标的目录名可能与配置 ID 不同；从实际路径定位目录，并保留其他配置共用的目录。 */
    fun orphanComponentDirectories(
        root: File,
        removedIds: List<String>,
        removedPaths: List<String>,
        remainingIds: List<String>,
        references: List<String>,
    ): List<File> = runCatching {
        val parent = root.canonicalFile
        fun assetDirectory(path: String): File? {
            var file = File(path).canonicalFile
            if (!file.path.startsWith(parent.path + File.separator)) return null
            while (file.parentFile != parent) file = file.parentFile ?: return null
            return file.takeIf { it.isDirectory }
        }
        val candidates = (removedIds.mapNotNull { componentDirectory(parent, it) } +
            removedPaths.filter { it.isNotBlank() }.mapNotNull(::assetDirectory))
            .filter { it.isDirectory }.distinct()
        val protectedDirectories = remainingIds.mapNotNull { componentDirectory(parent, it) }
        val protectedFiles = references.filter { it.isNotBlank() }.map { File(it).canonicalFile }
        candidates.filter { directory ->
            directory !in protectedDirectories && protectedFiles.none { file ->
                file == directory || file.path.startsWith(directory.path + File.separator)
            }
        }
    }.getOrDefault(emptyList())
}
