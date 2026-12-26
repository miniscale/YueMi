package io.legado.app.ui.book.source.usedapi

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ApiUsageLocationKeyTest {
    @Test
    fun `同一字段重复调用产生相同片段时每处命中都有稳定的唯一键`() = runTest {
        fun scan() = ApiUsageScanner.scan("""{"jsLib":"java.ajax(url); java.ajax(url)"}""")
            .single { it.type == ApiType.FUNCTION }
            .items.single { it.name == "ajax" }.locations

        val hits = scan()
        assertEquals(2, hits.size)
        assertEquals(hits.first(), hits.last())
        val keys = hits.mapIndexed(::apiUsageLocationKey)
        assertEquals(2, keys.distinct().size)
        assertEquals(keys, scan().mapIndexed(::apiUsageLocationKey))
    }
}
