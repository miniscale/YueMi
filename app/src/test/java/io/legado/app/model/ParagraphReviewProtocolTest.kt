package io.legado.app.model

import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.domain.model.ParagraphReviewContext
import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewProtocolTest {
    private val comment = """{"id":"9007199254740993","userId":"3","userName":"读者","content":"正文 <script>不执行</script>","likes":5,"replyCount":2,"imageUrl":"https://example.org/a.jpg","audioUrl":"https://example.org/a.mp3","replies":[{"id":"r1","content":"回复"}]}"""
    private fun page(items: String = comment, extra: String = ""): String =
        """{"version":1,"page":0,"items":[$items],"hasMore":true,"pageKey":"p1","quote":"段落", "total":25$extra}"""

    @Test fun `只有明确声明协议的段评标记才能使用原生入口`() {
        assertEquals("12", ParagraphReviewProtocol.parseMarker("""dp:99+,{"nativeReview":"qidian-paragraph-v1","paragraphId":"12","pclick":"showBrowser(12)"}"""))
        assertEquals("12", ParagraphReviewProtocol.parseMarker("""bubble:99+,{"nativeReview":"qidian-paragraph-v1","paragraphId":"12"}"""))
        assertNull(ParagraphReviewProtocol.parseMarker("""dp:5,{"pclick":"showBrowser(12)"}"""))
        assertNull(ParagraphReviewProtocol.parseMarker("""https://example.org/img,{"paragraphId":"12"}"""))
        assertNull(ParagraphReviewProtocol.parseMarker("""dp:5,{"nativeReview":"qidian-paragraph-v1","paragraphId":"1);evil()"}"""))
        assertNull(ParagraphReviewProtocol.parseMarker("""dp:5,{"nativeReview":"qidian-paragraph-v2","paragraphId":"12"}"""))
    }

    @Test fun `原生作家说与本章说标记只允许约定的特殊段落`() {
        for (id in listOf("-10", "0", "12")) {
            assertEquals(id, ParagraphReviewProtocol.parseMarker("""native://review,{"nativeReview":"qidian-paragraph-v1","paragraphId":"$id","click":"showBrowser($id)"}"""))
            assertEquals(ParagraphReviewContext("1", "2", id), ParagraphReviewProtocol.parseContext("""{"version":1,"bookId":"1","chapterId":"2","paragraphId":"$id"}"""))
        }
        assertNull(ParagraphReviewProtocol.parseMarker("""native://review,{"nativeReview":"qidian-paragraph-v1","paragraphId":"-11"}"""))
    }

    @Test fun `标题段落保留负一且不归并本章说`() {
        assertEquals("-1", ParagraphReviewProtocol.parseMarker("""dp:标题,{"nativeReview":"qidian-paragraph-v1","paragraphId":"-1"}"""))
        assertEquals(ParagraphReviewContext("1", "2", "-1"), ParagraphReviewProtocol.parseContext("""{"version":1,"bookId":"1","chapterId":"2","paragraphId":"-1"}"""))
        assertNull(ParagraphReviewProtocol.parseMarker("""dp:标题,{"nativeReview":"qidian-paragraph-v1","paragraphId":"-2"}"""))
    }

    @Test fun `远程图片标记必须明确声明协议并通过媒体地址安全校验`() {
        val options = """,{"nativeReview":"qidian-paragraph-v1","paragraphId":"-1","click":"showBrowser(-1)"}"""
        for (url in listOf("https://example.org/title.png", "http://example.org/image?id=42&sign=abc%2F123")) {
            assertEquals("-1", ParagraphReviewProtocol.parseMarker(url + options))
            assertNull(ParagraphReviewProtocol.parseMarker(url))
            assertNull(ParagraphReviewProtocol.parseMarker(url + """,{"paragraphId":"-1"}"""))
        }
        for (url in listOf("javascript:evil()", "file:///secret", "content://private/image", "//example.org/image", "https://user:pass@example.org/image", "https:///image", "https://example.org/\nimage", "https://example.org/" + "a".repeat(8_192))) {
            assertNull(url.take(100), ParagraphReviewProtocol.parseMarker(url + options))
        }
    }

    @Test fun `上下文必须关联有效书籍章节和正文段落`() {
        assertEquals(ParagraphReviewContext("1", "2", "3"), ParagraphReviewProtocol.parseContext("""{"version":1,"bookId":"1","chapterId":"2","paragraphId":"3"}"""))
        assertNull(ParagraphReviewProtocol.parseContext("null"))
        assertNull(ParagraphReviewProtocol.parseContext("""{"version":1,"bookId":"1","chapterId":"2","paragraphId":"-9999"}"""))
        assertNull(ParagraphReviewProtocol.parseContext("""{"version":2,"bookId":"1","chapterId":"2","paragraphId":"3"}"""))
        assertNull(ParagraphReviewProtocol.parseContext("<html>error</html>"))
    }

    @Test fun `读取结构化评论并保留长ID回复和分页`() {
        val result = ParagraphReviewProtocol.parsePage(page(), 0)
        assertEquals("9007199254740993", result.items.single().id)
        assertEquals("r1", result.items.single().replies.single().id)
        assertEquals(5L, result.items.single().likes)
        assertEquals("https://example.org/a.jpg", result.items.single().imageUrl)
        assertEquals("https://example.org/a.mp3", result.items.single().audioUrl)
        assertEquals("段落", result.quote)
        assertEquals(25L, result.total)
        assertTrue(result.hasMore)
    }

    @Test fun `媒体只允许无凭据的http地址`() {
        val item = """{"id":"1","avatar":"file:///secret","imageUrl":"javascript:alert(1)","audioUrl":"https://user:secret@example.org/audio"}"""
        val result = ParagraphReviewProtocol.parsePage(page(item), 0).items.single()
        assertNull(result.avatar)
        assertNull(result.imageUrl)
        assertNull(result.audioUrl)
    }

    @Test fun `合法头像与带查询参数的媒体地址保持原样`() {
        val url = "http://example.org/media?id=42&sign=abc%2F123"
        val item = """{"id":"1","avatar":"$url","imageUrl":"$url","audioUrl":"$url"}"""
        val result = ParagraphReviewProtocol.parsePage(page(item), 0).items.single()
        assertEquals(url, result.avatar)
        assertEquals(url, result.imageUrl)
        assertEquals(url, result.audioUrl)
    }

    @Test fun `协议缺失分页标志和越界列表字段必须拒绝`() {
        val badMore = page().replace("\"hasMore\":true", "\"hasMore\":\"true\"")
        val tooMany = page(List(201) { """{"id":"$it"}""" }.joinToString(","))
        val tooLong = page("""{"id":"1","content":"${"x".repeat(32_001)}"}""")
        for (json in listOf(badMore, tooMany, tooLong, " ".repeat(2_000_001))) {
            assertThrows(IllegalArgumentException::class.java) { ParagraphReviewProtocol.parsePage(json, 0) }
        }
    }

    @Test fun `空页没有原始key时终止且去除重复评论`() {
        val empty = """{"version":1,"page":0,"items":[],"hasMore":true,"pageKey":""}"""
        assertFalse(ParagraphReviewProtocol.parsePage(empty, 0).hasMore)
        assertFalse(ParagraphReviewProtocol.parsePage(empty.replace("\"pageKey\":\"\"", "\"pageKey\":\"   \""), 0).hasMore)
        assertEquals(1, ParagraphReviewProtocol.parsePage(page("$comment,$comment"), 0).items.size)
    }

    @Test fun `空过滤页有原始key时保留分页标记`() {
        val result = ParagraphReviewProtocol.parsePage(page(""), 0)
        assertTrue(result.items.isEmpty())
        assertTrue(result.hasMore)
        assertEquals("p1", result.pageKey)
        assertFalse(ParagraphReviewProtocol.parsePage(page("").replace("\"hasMore\":true", "\"hasMore\":false"), 0).hasMore)
    }

    @Test fun `读取头像框徽章楼层作者状态与回复关联长ID`() {
        val longId = "184467440737095516151234"
        val decorated = """{"id":"1","avatarFrame":"https://example.org/frame.png","badges":["旧徽章"],"badgeDetails":[{"name":"盟主","imageUrl":"http://example.org/badge.png?token=opaque","description":"徽章说明 <script>仅文本</script>","highlighted":true}],"floor":9007199254740993,"isGod":true,"authorLiked":true,"authorName":"作者","replyToName":"读者甲","replyToId":"$longId","replies":[{"id":"r1","avatarFrame":"https://example.org/reply.png","floor":2,"replyToName":"读者乙","replyToId":"$longId"}]}"""
        val item = ParagraphReviewProtocol.parsePage(page(decorated), 0).items.single()
        assertEquals("https://example.org/frame.png", item.avatarFrame)
        assertEquals(listOf("旧徽章"), item.badges)
        assertEquals(ParagraphReviewBadge("盟主", "http://example.org/badge.png?token=opaque", "徽章说明 <script>仅文本</script>", true), item.badgeDetails.single())
        assertEquals(9007199254740993L, item.floor)
        assertTrue(item.isGod)
        assertTrue(item.authorLiked)
        assertEquals("作者", item.authorName)
        assertEquals("读者甲", item.replyToName)
        assertEquals(longId, item.replyToId)
        assertEquals("https://example.org/reply.png", item.replies.single().avatarFrame)
        assertEquals(2L, item.replies.single().floor)
        assertEquals("读者乙", item.replies.single().replyToName)
        assertEquals(longId, item.replies.single().replyToId)
    }

    @Test fun `旧v1与空装饰字段保持全部默认值`() {
        val old = ParagraphReviewProtocol.parsePage(page(), 0).items.single()
        val nullable = """{"id":"1","avatarFrame":null,"badgeDetails":null,"floor":null,"isGod":null,"authorLiked":null,"authorName":null,"replyToName":null,"replyToId":null}"""
        for (item in listOf(old, old.replies.single(), ParagraphReviewProtocol.parsePage(page(nullable), 0).items.single())) {
            assertNull(item.avatarFrame)
            assertTrue(item.badgeDetails.isEmpty())
            assertNull(item.floor)
            assertFalse(item.isGod)
            assertFalse(item.authorLiked)
            assertEquals("", item.authorName)
            assertEquals("", item.replyToName)
            assertEquals("", item.replyToId)
        }
        assertEquals(ParagraphReviewBadge("普通"), ParagraphReviewProtocol.parsePage(page("""{"id":"1","badgeDetails":[{"name":"普通"}]}"""), 0).items.single().badgeDetails.single())
    }

    @Test fun `装饰图片与已有媒体共用安全URL边界`() {
        val unsafe = listOf("javascript:evil()", "file:///secret", "content://private/frame", "data:image/png;base64,AAAA", "//example.org/frame.png", "https://user:secret@example.org/frame.png", "https://example.org/" + "a".repeat(8_192))
        for (url in unsafe) {
            val json = """{"id":"1","avatarFrame":"$url","badgeDetails":[{"name":"徽章","imageUrl":"$url"}]}"""
            val item = ParagraphReviewProtocol.parsePage(page(json), 0).items.single()
            assertNull(item.avatarFrame)
            assertNull(item.badgeDetails.single().imageUrl)
            assertEquals("徽章", item.badgeDetails.single().name)
        }
    }

    @Test fun `徽章明细数量类型文本及状态必须受限`() {
        val limit = List(32) { """{"name":"徽章$it"}""" }.joinToString(",")
        assertEquals(32, ParagraphReviewProtocol.parsePage(page("""{"id":"1","badgeDetails":[$limit]}"""), 0).items.single().badgeDetails.size)
        val fields = listOf(
            """"badgeDetails":[$limit,{"name":"超限"}]""",
            """"badgeDetails":"not-array"""",
            """"badgeDetails":[null]""",
            """"badgeDetails":[{"name":"${"x".repeat(32_001)}"}]""",
            """"badgeDetails":[{"description":"${"x".repeat(32_001)}"}]""",
            """"authorName":"${"x".repeat(32_001)}"""",
            """"replyToName":"${"x".repeat(32_001)}"""",
            """"isGod":"true"""",
            """"authorLiked":1""",
            """"badgeDetails":[{"highlighted":"false"}]""",
        )
        for (field in fields) {
            assertThrows(IllegalArgumentException::class.java) { ParagraphReviewProtocol.parsePage(page("""{"id":"1",$field}"""), 0) }
        }
    }

    @Test fun `楼层仅接受正整数字符串或Long其余回落为空`() {
        for (floor in listOf("null", "0", "-1", "1.5", "9223372036854775808", "\"unknown\"", "true", "[]")) {
            assertNull(ParagraphReviewProtocol.parsePage(page("""{"id":"1","floor":$floor}"""), 0).items.single().floor)
        }
        assertEquals(Long.MAX_VALUE, ParagraphReviewProtocol.parsePage(page("""{"id":"1","floor":"9223372036854775807"}"""), 0).items.single().floor)
    }

    @Test fun `不支持的数据格式与错页不能伪装为正常空列表`() {
        for (json in listOf("{}", "<li>旧页面</li>", page().replace("\"version\":1", "\"version\":2"), page().replace("\"page\":0", "\"page\":1"), page().replace("\"items\":[", "\"items\":null,\"other\":["))) {
            assertThrows(IllegalArgumentException::class.java) { ParagraphReviewProtocol.parsePage(json, 0) }
        }
    }
}
