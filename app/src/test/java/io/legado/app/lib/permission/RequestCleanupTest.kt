package io.legado.app.lib.permission

import org.junit.Assert.*
import org.junit.Test

class RequestCleanupTest {
    @Test
    fun clearReleasesAllPageCapturingFieldsAndKeepsIdentity() {
        val request = Request().apply {
            setOnGrantedCallback(object : OnPermissionsGrantedCallback {
                override fun onPermissionsGranted() = Unit
            })
            setOnDeniedCallback(object : OnPermissionsDeniedCallback {
                override fun onPermissionsDenied(deniedPermissions: Array<String>) = Unit
            })
            setOnErrorCallBack(object : OnErrorCallback {
                override fun onError(e: Exception) = Unit
            })
            setRationale(StringBuilder("page-owned rationale"))
        }
        val id = request.id
        request.clear()
        request.clear()
        assertEquals(id, request.id)
        for (name in listOf("grantedCallback", "deniedCallback", "errorCallback", "rationale")) {
            val field = Request::class.java.getDeclaredField(name)
            field.isAccessible = true
            assertNull(name, field.get(request))
        }
    }

    @Test
    fun idsAreStableAndDistinctAndLateFinishCannotRemoveNextOwner() {
        val first = Request()
        val next = Request()
        assertNotEquals(first.id, next.id)
        val queue = PermissionRequestQueue<Request>()
        queue.add(first.id, first)
        queue.add(next.id, next)
        assertNull(queue.finish(next.id))
        assertSame(first, queue.finish(first.id))
        first.clear()
        assertNull(queue.finish(first.id))
        assertSame(next, queue.current(next.id))
    }
}
