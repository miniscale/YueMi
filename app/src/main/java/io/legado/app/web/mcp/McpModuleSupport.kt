package io.legado.app.web.mcp

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.security.MessageDigest

/** 发现和订阅工具共用严格参数校验；标识符不自动裁剪。 */
internal object McpModuleSupport {
    fun field(type: String, description: String): Map<String, Any> =
        mapOf("type" to type, "description" to description)

    fun tool(name: String, description: String, properties: Map<String, Any>, vararg required: String) =
        mapOf<String, Any>(
            "name" to name, "description" to description,
            "inputSchema" to mapOf("type" to "object", "properties" to properties,
                "required" to required.toList(), "additionalProperties" to false)
        )

    val paging = mapOf("offset" to field("integer", "Local result offset, default 0"),
        "limit" to field("integer", "Local result limit, 1..200, default 50"))
    val timeout = mapOf("timeout_seconds" to field("integer", "Timeout, 1..120 seconds, default 30"))
    val bookSourceGetMaxChars = mapOf(
        "type" to "integer",
        "default" to McpSourceFieldWindow.DEFAULT_FIELD_WINDOW_CHARS,
        "minimum" to 1,
        "maximum" to McpSourceFieldWindow.MAX_FIELD_WINDOW_CHARS
    )
    val urls = mapOf("urls" to mapOf("type" to "array", "minItems" to 1, "maxItems" to 200,
        "items" to field("string", "Exact source identifier")))

    fun validate(name: String, args: JsonObject, definitions: List<Map<String, Any>>) {
        val schema = definitions.single { it["name"] == name }["inputSchema"] as Map<*, *>
        val properties = schema["properties"] as Map<*, *>
        require(args.keySet().all { it in properties }) { "Unknown argument for $name" }
        (schema["required"] as List<*>).forEach { require(args.has(it as String)) { "$it is required" } }
        args.entrySet().forEach { (key, value) ->
            val property = properties[key] as Map<*, *>
            val type = property["type"]
            val valid = when (type) {
                "object" -> value.isJsonObject
                "array" -> value.isJsonArray
                "string" -> value.isJsonPrimitive && value.asJsonPrimitive.isString
                "boolean" -> value.isJsonPrimitive && value.asJsonPrimitive.isBoolean
                "number" -> value.isJsonPrimitive && value.asJsonPrimitive.isNumber &&
                    runCatching { value.asDouble.isFinite() }.getOrDefault(false)
                "integer" -> value.isJsonPrimitive && value.asJsonPrimitive.isNumber &&
                    runCatching { value.asBigDecimal.longValueExact() }.isSuccess
                else -> false
            }
            require(valid) { "$key must be $type" }
            if (type == "integer") {
                val minimum = (property["minimum"] as? Number)?.toInt() ?: Int.MIN_VALUE
                val maximum = (property["maximum"] as? Number)?.toInt() ?: Int.MAX_VALUE
                val number = runCatching { value.asBigDecimal.longValueExact() }.getOrNull()
                require(number != null && number in minimum.toLong()..maximum.toLong()) {
                    "$key must be an integer in $minimum..$maximum"
                }
            }
        }
        if (args.has("offset")) args.int("offset", 0)
        if (args.has("limit")) {
            val maximum = ((properties["limit"] as? Map<*, *>)?.get("maximum") as? Number)?.toInt() ?: 200
            args.int("limit", 50, 1, maximum)
        }
        if (args.has("page")) args.int("page", 1, 1)
        if (args.has("timeout_seconds")) args.int("timeout_seconds", 30, 1, 120)
    }

    fun JsonObject.string(key: String, required: Boolean = false): String? {
        val value = get(key) ?: return if (required) error("$key is required") else null
        require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "$key must be a string" }
        return value.asString.also { require(!required || it.isNotBlank()) { "$key must not be blank" } }
    }

    fun JsonObject.int(key: String, default: Int, min: Int = 0, max: Int = Int.MAX_VALUE): Int {
        val value = get(key) ?: return default
        require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber) { "$key must be an integer" }
        val number = runCatching { value.asBigDecimal.intValueExact() }
            .getOrElse { error("$key must be an integer") }
        require(number in min..max) { "$key must be in $min..$max" }
        return number
    }

    fun JsonObject.bool(key: String, default: Boolean? = null): Boolean? {
        val value = get(key) ?: return default
        require(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) { "$key must be a boolean" }
        return value.asBoolean
    }

    fun JsonObject.obj(key: String): JsonObject {
        val value = get(key)
        require(value?.isJsonObject == true) { "$key must be an object" }
        return value.asJsonObject
    }

    fun JsonObject.identifiers(): List<String> {
        val value = get("urls")
        require(value?.isJsonArray == true && value.asJsonArray.size() in 1..200) { "urls must contain 1..200 identifiers" }
        val values = value.asJsonArray.map {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString.isNotBlank()) { "Invalid source identifier" }
            it.asString
        }
        require(values.distinct().size == values.size) { "Duplicate source identifiers" }
        return values
    }

    fun result(name: String, data: Any?, error: String? = null): Map<String, Any?> = mapOf(
        "ok" to (error == null), "upstream_endpoint" to "native://$name", "normalized_data" to data,
        "raw_upstream" to null, "warnings" to listOfNotNull(error), "session_id" to null
    )

    fun <T> page(items: List<T>, args: JsonObject, key: String): Map<String, Any?> {
        val offset = args.int("offset", 0)
        val limit = args.int("limit", 50, 1, 200)
        val selected = items.drop(offset).take(limit)
        return mapOf(key to selected, "total" to items.size, "offset" to offset, "limit" to limit,
            "next_offset" to (offset + selected.size).takeIf { it < items.size })
    }

    /** 仅转换本工具的超时，父请求取消保持取消语义；装箱保留合法的 null 返回值。 */
    suspend fun <T> timed(args: JsonObject, block: suspend () -> T): T {
        val seconds = args.int("timeout_seconds", 30, 1, 120)
        val result = kotlinx.coroutines.withTimeoutOrNull(seconds * 1000L) { TimedValue(block()) }
            ?: throw java.util.concurrent.TimeoutException("MCP tool timed out after $seconds seconds")
        return result.value
    }

    private data class TimedValue<T>(val value: T)
}

/** 传输偏移以 UTF-16 为单位，窗口边界不得截断代理对。 */
internal fun mcpTextWindow(body: String, offset: Int, maxChars: Int): Map<String, Any?> {
    require(offset >= 0 && maxChars > 0)
    var start = offset.coerceAtMost(body.length)
    if (start in 1 until body.length && body[start].isLowSurrogate() && body[start - 1].isHighSurrogate()) start--
    var end = (start.toLong() + maxChars).coerceAtMost(body.length.toLong()).toInt()
    if (end in 1 until body.length && body[end - 1].isHighSurrogate() && body[end].isLowSurrogate()) {
        // 即使窗口仅一个 UTF-16 单位，遇到表情也必须向前推进。
        if (end - 1 == start) end++ else end--
    }
    return mapOf("content" to body.substring(start, end), "total_chars" to body.length,
        "offset" to start, "next_offset" to end.takeIf { it < body.length })
}

/**
 * 书源大字段（如 jsLib）的分片读取契约，保持纯 JVM 可测。
 * 默认响应只列出超长顶层字符串的长度，全文通过 field + offset/max_chars 拉取，
 * 并用 sha256、total_chars 与 next_offset=null 校验是否完整读取。
 */
internal object McpSourceFieldWindow {

    private val plainGson = Gson()

    /** 超过该 UTF-16 字符数的顶层字符串不再放入默认响应。 */
    const val INLINE_FIELD_CHAR_LIMIT = 32_768

    /** 字段窗口的默认值和单次读取上限。 */
    const val DEFAULT_FIELD_WINDOW_CHARS = 20_000
    const val MAX_FIELD_WINDOW_CHARS = 100_000

    /** 返回超过内联阈值的顶层字符串字段及其 UTF-16 字符数。 */
    fun largeStringFields(
        source: JsonObject,
        minChars: Int = INLINE_FIELD_CHAR_LIMIT
    ): Map<String, Int> = source.entrySet().mapNotNull { (name, element) ->
        if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            element.asString.length.takeIf { it > minChars }?.let { name to it }
        } else {
            null
        }
    }.toMap()

    /**
     * 读取一个字段的 UTF-16 窗口；不存在的字段返回 null。
     * 非字符串字段按 JSON 文本序列化，作为规则对象等字段的兜底读取方式。
     */
    fun readField(
        source: JsonObject,
        field: String,
        offset: Int,
        maxChars: Int
    ): Map<String, Any?>? {
        val element = source.get(field) ?: return null
        val text = if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            element.asString
        } else {
            plainGson.toJson(element)
        }
        val window = mcpTextWindow(text, offset.coerceAtLeast(0), maxChars)
        return mapOf(
            "field" to field,
            "content" to window["content"],
            "offset" to window["offset"],
            "next_offset" to window["next_offset"],
            "total_chars" to window["total_chars"],
            "sha256" to mcpSha256Hex(text)
        )
    }

    fun mcpSha256Hex(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
