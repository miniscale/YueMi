package io.legado.app.help.config

import android.util.Base64
import androidx.annotation.Keep
import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.model.ParagraphBubbleTemplate
import io.legado.app.utils.SvgUtils
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 主题独立样式组件。资源复制到私有永久目录；与气泡库、卡片个人偏好及草稿分离。 */
object ApplicationThemeComponents {
    @Keep
    data class Bubble(
        val version: Int = 1,
        val config: BubblePackageManager.Config,
        val assets: Map<String, String> = emptyMap(),
    )

    @Keep
    data class CardStyle(val version: Int = 1, val template: String, val source: String)

    /** 捕获当前卡片样式，不带显示类型、字号、行距或 SVG 转换偏好。 */
    fun captureCard(): CardStyle = NativeReviewCardSettings.current().let {
        check(NativeReviewCardSettings.loadError() == null) { NativeReviewCardSettings.loadError().orEmpty() }
        CardStyle(template = it.template.toJson(), source = it.styleSource)
    }

    /** 捕获完整气泡配置及本地依赖；失败不保存不完整的组件。 */
    fun captureBubble(entry: BubblePackageManager.Entry = BubblePackageManager.currentEntry()): Bubble {
        val assets = linkedMapOf<String, String>()
        references(entry.config).forEach { path ->
            val file = File(path.removePrefix("file://")).takeIf { it.isAbsolute }
                ?: entry.localDir?.resolve(path)
            requireNotNull(file?.takeIf { it.isFile }) { "Missing bubble resource: $path" }
            assets[path] = file.absolutePath
        }
        return persist(Bubble(config = entry.config.copy(), assets = assets))
    }

    /** 严格校验新组件；绝不因非法新载荷改用旧模板或默认值。 */
    fun validate(card: CardStyle) {
        require(card.version == 1 && card.source.length <= 256 && card.template.isNotBlank()) { "Invalid card style component" }
        requireNotNull(NativeReviewCardTemplate.parse(card.template)) { "Invalid card style template" }
    }

    fun validate(bubble: Bubble, requireFiles: Boolean = true) {
        require(bubble.version == 1) { "Unsupported bubble component version" }
        val config = bubble.config
        require(config.name.isNotBlank() && config.svgTemplate.length in 1..262144)
        require(config.audioBadgeSvgTemplate.orEmpty().length <= 262144)
        require(config.sizeScale.isFinite() && config.sizeScale in BubblePackageManager.MIN_SIZE_SCALE..BubblePackageManager.MAX_SIZE_SCALE)
        require(bubble.assets.size <= 32 && references(config).toSet() == bubble.assets.keys) { "Invalid bubble resource references" }
        if (requireFiles) bubble.assets.values.forEach { require(File(it).isFile && File(it).length() <= MAX_ASSET_BYTES) { "Missing bubble resource: $it" } }
        listOf(config.dayNormalColor, config.dayEmphasisColor, config.nightNormalColor, config.nightEmphasisColor)
            .filterNotNull().forEach { android.graphics.Color.parseColor(it) }
        val svg = ParagraphBubbleTemplate.render(
            template = config.svgTemplate,
            text = "12",
            color = "#808080",
            badgeText = "♪",
            audioBadgeSvgTemplate = config.audioBadgeSvgTemplate,
        )
        requireNotNull(SvgUtils.createBitmap(ByteArrayInputStream(svg.toByteArray()), 128, 128)) { "Invalid bubble SVG" }.recycle()
    }

    /** 独立落库不调用 BubblePackageManager.apply，也不覆盖同名活动气泡包。 */
    fun persist(bubble: Bubble): Bubble {
        validate(bubble)
        if (bubble.assets.isEmpty()) return bubble.copy(config = bubble.config.copy(nativeReviewTemplate = null))
        val dir = File(appCtx.filesDir, "applicationThemeComponents/${UUID.randomUUID()}")
        check(dir.mkdirs())
        return try {
            val assets = bubble.assets.entries.mapIndexed { index, (key, path) ->
                val target = File(dir, "$index.${File(path).extension.ifBlank { "bin" }}")
                File(path).copyTo(target)
                key to target.absolutePath
            }.toMap()
            bubble.copy(config = bubble.config.copy(nativeReviewTemplate = null), assets = assets)
        } catch (error: Exception) { dir.deleteRecursively(); throw error }
    }

    /** 从持久化资源导出，不保留设备路径；清单中的引用键与 assets 键始终使用同一归档路径。 */
    fun pack(zip: ZipOutputStream, bubble: Bubble): Bubble {
        validate(bubble)
        val archiveAssets = linkedMapOf<String, String>()
        bubble.assets.entries.forEachIndexed { index, (source, path) ->
            val archivePath = "bubble/assets/$index.${File(path).extension.ifBlank { "bin" }}"
            zip.putNextEntry(ZipEntry(archivePath))
            File(path).inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            archiveAssets[source] = archivePath
        }
        fun remapReferences(svg: String): String = reference.replace(svg) { match ->
            val archivePath = archiveAssets[match.groupValues[2]] ?: match.groupValues[2]
            match.value.replaceRange(
                match.groups[2]!!.range.first - match.range.first,
                match.groups[2]!!.range.last - match.range.first + 1,
                archivePath,
            )
        }
        val remapped = bubble.config.copy(
            svgTemplate = remapReferences(bubble.config.svgTemplate),
            audioBadgeSvgTemplate = bubble.config.audioBadgeSvgTemplate?.let(::remapReferences),
        )
        return bubble.copy(config = remapped, assets = archiveAssets.values.associateWith { it })
    }

    /** 解包仅允许清单声明的有界 ZIP 资源，完成永久落盘后才离开隔离暂存区。 */
    fun unpack(zip: ZipFile, temp: File, bubble: Bubble): Bubble {
        validate(bubble, requireFiles = false)
        val assets = bubble.assets.mapValues { (_, path) ->
            require(path.startsWith("bubble/assets/") && !path.contains(".."))
            val entry = requireNotNull(zip.getEntry(path)) { "Missing bubble resource: $path" }
            require(!entry.isDirectory && entry.size in 0..MAX_ASSET_BYTES)
            val file = File(temp, UUID.randomUUID().toString())
            zip.getInputStream(entry).use { input -> file.outputStream().use { output ->
                val buffer = ByteArray(8192); var total = 0L
                while (true) { val count = input.read(buffer); if (count < 0) break; total += count; require(total <= MAX_ASSET_BYTES); output.write(buffer, 0, count) }
            } }
            file.absolutePath
        }
        return persist(bubble.copy(assets = assets))
    }

    /** 只读预览：资源内联为 AndroidSVG 可读取的图片，不落库、不切换、不通知阅读器。 */
    fun previewConfig(bubble: Bubble): BubblePackageManager.Config {
        validate(bubble)
        val images = bubble.assets.mapValues { (_, path) ->
            val bytes = File(path).readBytes()
            require(bytes.size <= MAX_ASSET_BYTES)
            val mime = when {
                bytes.size >= 8 && bytes.take(8).toByteArray().contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)) -> "image/png"
                bytes.size >= 3 && bytes[0] == (-1).toByte() && bytes[1] == (-40).toByte() -> "image/jpeg"
                bytes.size >= 6 && String(bytes, 0, 3, Charsets.US_ASCII) == "GIF" -> "image/gif"
                else -> error("Unsupported bubble image resource: $path")
            }
            "data:$mime;base64,${Base64.encodeToString(bytes, Base64.NO_WRAP)}"
        }
        fun resolve(svg: String?): String? = svg?.let { text ->
            reference.replace(text) { match ->
                images[match.groupValues[2]]?.let { image ->
                    match.value.replaceRange(
                        match.groups[2]!!.range.first - match.range.first,
                        match.groups[2]!!.range.last - match.range.first + 1,
                        image,
                    )
                } ?: match.value
            }
        }
        return bubble.config.copy(
            svgTemplate = requireNotNull(resolve(bubble.config.svgTemplate)),
            audioBadgeSvgTemplate = resolve(bubble.config.audioBadgeSvgTemplate),
            nativeReviewTemplate = null,
        )
    }

    /** 准备新库条目不选中；调用者可先完成卡片 CAS，再统一切换并只刷新一次。 */
    fun prepare(bubble: Bubble): BubblePackageManager.Entry =
        BubblePackageManager.addOrUpdate(previewConfig(bubble).copy(dirName = "theme_${UUID.randomUUID()}"))

    /** 独立应用的兼容入口；通知仍由 BubblePackageManager 统一发出。 */
    fun apply(bubble: Bubble) = BubblePackageManager.apply(prepare(bubble))

    private const val MAX_ASSET_BYTES = 4L * 1024 * 1024
    private val reference = Regex("(?:href|xlink:href)\\s*=\\s*([\"'])([^\"']+)\\1", RegexOption.IGNORE_CASE)
    private fun references(config: BubblePackageManager.Config): List<String> =
        listOfNotNull(config.svgTemplate, config.audioBadgeSvgTemplate).flatMap { svg ->
            reference.findAll(svg).map { it.groupValues[2] }.filterNot { it.startsWith("#") || it.startsWith("data:") }.toList()
        }.distinct().also { refs -> require(refs.none { it.startsWith("http:", true) || it.startsWith("https:", true) }) { "Remote bubble resources are not supported" } }
}
