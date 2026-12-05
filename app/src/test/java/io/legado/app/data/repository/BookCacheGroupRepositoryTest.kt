package io.legado.app.data.repository

import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.entities.BookGroup
import io.legado.app.domain.model.BookCacheGroup
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class BookCacheGroupRepositoryTest {
    @Test
    fun groupsKeepOrderAndHiddenGroupsWithoutInternalAllAndRootEntries() = runBlocking {
        val source = MutableStateFlow(
            listOf(
                BookGroup(BookGroup.IdAll, "全部"),
                BookGroup(2L, "隐藏组", show = false),
                BookGroup(BookGroup.IdRoot, "根"),
                BookGroup(BookGroup.IdNetNone, "未分组"),
                BookGroup(1L, "自定义"),
            )
        )
        val repository = repository(source)
        assertEquals(
            listOf(BookCacheGroup(2L, "隐藏组"), BookCacheGroup(BookGroup.IdNetNone, "未分组"), BookCacheGroup(1L, "自定义")),
            repository.observeGroups().first(),
        )
    }

    @Test
    fun renamedAndDeletedGroupsAreReadFromLatestSource() = runBlocking {
        val source = MutableStateFlow(listOf(BookGroup(1L, "旧名称")))
        val repository = repository(source)
        assertEquals(listOf(BookCacheGroup(1L, "旧名称")), repository.observeGroups().first())
        source.value = listOf(BookGroup(2L, "新名称"))
        assertEquals(listOf(BookCacheGroup(2L, "新名称")), repository.observeGroups().first())
        source.value = emptyList()
        assertEquals(emptyList<BookCacheGroup>(), repository.observeGroups().first())
    }

    private fun repository(source: MutableStateFlow<List<BookGroup>>): BookCacheGroupRepository {
        val dao = Proxy.newProxyInstance(
            BookGroupDao::class.java.classLoader,
            arrayOf(BookGroupDao::class.java),
        ) { _, method, _ ->
            check(method.name == "flowAll") { "非预期 DAO 调用: ${method.name}" }
            source
        } as BookGroupDao
        return BookCacheGroupRepository(dao)
    }
}
