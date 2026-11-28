package io.legado.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeReviewAvatarCacheTest {
    @Test
    fun `only literal HTTP URLs are accepted without source options or expressions`() {
        for (url in listOf(
            "javascript:alert(1)", "file:///tmp/avatar", "data:image/png;base64,AA==",
            "https://example.invalid/a,{\"js\":\"cache.putMemory('native-avatar-probe','1'); result\"}",
            "https://example.invalid/{{java.getString('secret')}}", "https://example.invalid/a\nX: header",
            " https://example.invalid/a", "https://user:password@example.invalid/a", "https:///a",
            "https://example.invalid/" + "a".repeat(4096)
        )) assertNull(url, NativeReviewAvatarCache.literalUrl(url))
        assertEquals("https://example.com/a.png?q=1", NativeReviewAvatarCache.literalUrl("https://example.com/a.png?q=1")?.toString())
        assertEquals("http://127.0.0.1:9876/avatar", NativeReviewAvatarCache.literalUrl("http://127.0.0.1:9876/avatar")?.toString())
    }
}
