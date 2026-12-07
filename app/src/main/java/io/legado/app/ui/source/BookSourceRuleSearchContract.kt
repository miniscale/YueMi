package io.legado.app.ui.source

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * 书源规则搜索的纯字段契约，供书源管理与代码编辑两个入口共用。
 * 字段键与书源 JSON 的真实保存结构保持一致，避免界面标签名被误当成序列化键。
 */
object BookSourceRuleSearchContract {

    val tabNames: Map<String, String> = mapOf(
        "base" to "基本",
        "search" to "搜索",
        "explore" to "发现",
        "info" to "详情",
        "toc" to "目录",
        "content" to "正文"
    )

    val tabFields: Map<String, List<Pair<String, String>>> = mapOf(
        "base" to listOf(
            "bookSourceUrl" to "源地址",
            "bookSourceName" to "源名称",
            "bookSourceGroup" to "源分组",
            "bookSourceComment" to "源注释",
            "loginUrl" to "登录地址",
            "loginUi" to "登录界面",
            "loginCheckJs" to "登录检查JS",
            "coverDecodeJs" to "封面解密JS",
            "bookUrlPattern" to "书籍URL正则",
            "header" to "请求头",
            "variableComment" to "变量说明",
            "concurrentRate" to "并发率",
            "jsLib" to "jsLib"
        ),
        "search" to listOf(
            "searchUrl" to "搜索地址",
            "checkKeyWord" to "校验关键字",
            "bookList" to "书籍列表",
            "name" to "书名",
            "author" to "作者",
            "kind" to "分类",
            "wordCount" to "字数",
            "lastChapter" to "最新章节",
            "intro" to "简介规则",
            "coverUrl" to "封面规则",
            "bookUrl" to "书籍URL"
        ),
        "explore" to listOf(
            "exploreUrl" to "发现地址",
            "bookList" to "书籍列表",
            "name" to "书名",
            "author" to "作者",
            "kind" to "分类",
            "wordCount" to "字数",
            "lastChapter" to "最新章节",
            "intro" to "简介规则",
            "coverUrl" to "封面规则",
            "bookUrl" to "书籍URL"
        ),
        "info" to listOf(
            "init" to "初始化",
            "name" to "书名",
            "author" to "作者",
            "kind" to "分类",
            "wordCount" to "字数",
            "lastChapter" to "最新章节",
            "intro" to "简介规则",
            "coverUrl" to "封面规则",
            "tocUrl" to "目录URL",
            "canReName" to "允许修改书名作者",
            "downloadUrls" to "下载地址"
        ),
        "toc" to listOf(
            "preUpdateJs" to "更新之前JS",
            "chapterList" to "目录列表规则",
            "chapterName" to "章节名称",
            "chapterUrl" to "章节URL",
            "formatJs" to "格式化规则",
            "isVolume" to "Volume标识",
            "updateTime" to "更新时间",
            "isVip" to "是否VIP",
            "isPay" to "购买标识",
            "hasImage" to "含图片",
            "hasVideo" to "含视频",
            "chapterBadge" to "章节徽标",
            "nextTocUrl" to "目录下一页规则"
        ),
        "content" to listOf(
            "content" to "正文内容",
            "nextContentUrl" to "正文下一页URL规则",
            "subContent" to "字内容规则",
            "replaceRegex" to "替换正则",
            "title" to "章节名称规则",
            "sourceRegex" to "资源正则",
            "imageStyle" to "图片样式",
            "imageDecode" to "图片解密",
            "webJs" to "WebView JS",
            "payAction" to "购买操作",
            "callBackJs" to "回调操作"
        )
    )

    /** 按书源字段所属板块读取 JSON 值；不存在或显式 null 的字段不参与搜索。 */
    fun getFieldValue(jsonObject: JsonObject, tabKey: String, fieldKey: String): String? {
        val element = when (tabKey) {
            "base" -> jsonObject.get(fieldKey)
            "search" -> if (fieldKey == "searchUrl") {
                jsonObject.get("searchUrl")
            } else {
                nestedRuleValue(jsonObject, "ruleSearch", fieldKey)
            }
            "explore" -> if (fieldKey == "exploreUrl") {
                jsonObject.get("exploreUrl")
            } else {
                nestedRuleValue(jsonObject, "ruleExplore", fieldKey)
            }
            "info" -> nestedRuleValue(jsonObject, "ruleBookInfo", fieldKey)
            "toc" -> nestedRuleValue(jsonObject, "ruleToc", fieldKey)
            "content" -> nestedRuleValue(jsonObject, "ruleContent", fieldKey)
            else -> null
        }
        return element?.toSearchText()
    }

    private fun nestedRuleValue(jsonObject: JsonObject, ruleKey: String, fieldKey: String): JsonElement? {
        val rule = jsonObject.get(ruleKey)?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return null
        return rule.get(fieldKey)
    }

    private fun JsonElement.toSearchText(): String? = when {
        isJsonNull -> null
        isJsonPrimitive -> asString
        else -> toString()
    }
}
