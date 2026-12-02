package io.legado.app.lib.permission

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class RequestCleanupTest {

    @After
    fun resetPlugins() {
        RequestPlugins.sRequestCallback = null
        RequestPlugins.sResultCallback = null
    }

    @Test
    fun clearReleasesAllPageCapturingFields() {
        val request = populatedRequest()

        request.clear()
        request.clear()

        assertCallbacksCleared(request)
    }

    @Test
    fun clearRemovesTheCompletedRequestFromPlugins() {
        val request = populatedRequest()
        RequestPlugins.setOnRequestPermissionsCallback(request)

        request.clear()

        assertNull(RequestPlugins.sRequestCallback)
    }

    @Test
    fun clearPreservesANewerRequestInPlugins() {
        val completed = populatedRequest()
        val next = Request()
        RequestPlugins.setOnRequestPermissionsCallback(next)

        completed.clear()

        assertSame(next, RequestPlugins.sRequestCallback)
        assertCallbacksCleared(completed)
    }

    @Test
    fun errorNotifiesQueueAndReleasesRequestWhenPageCallbackThrows() {
        val request = populatedRequest()
        val callbackFailure = IllegalStateException("page callback failed")
        request.setOnErrorCallBack(object : OnErrorCallback {
            override fun onError(e: Exception) {
                throw callbackFailure
            }
        })
        val error = IllegalArgumentException("permission failed")
        var resultCalls = 0
        RequestPlugins.setOnRequestPermissionsCallback(request)
        RequestPlugins.setOnPermissionsResultCallback(object : OnPermissionsResultCallback {
            override fun onPermissionsGranted() = Unit
            override fun onPermissionsDenied(deniedPermissions: Array<String>?) = Unit
            override fun onError(e: Exception) {
                assertSame(error, e)
                resultCalls++
                request.clear()
            }
        })

        try {
            request.onError(error)
            fail("The page callback exception should retain its existing propagation")
        } catch (e: IllegalStateException) {
            assertSame(callbackFailure, e)
        }

        assertEquals(1, resultCalls)
        assertNull(RequestPlugins.sRequestCallback)
        assertCallbacksCleared(request)
    }

    @Test
    fun errorStillNotifiesPageBeforeQueue() {
        val request = Request()
        val calls = mutableListOf<String>()
        request.setOnErrorCallBack(object : OnErrorCallback {
            override fun onError(e: Exception) {
                calls.add("page")
            }
        })
        RequestPlugins.setOnPermissionsResultCallback(object : OnPermissionsResultCallback {
            override fun onPermissionsGranted() = Unit
            override fun onPermissionsDenied(deniedPermissions: Array<String>?) = Unit
            override fun onError(e: Exception) {
                calls.add("queue")
                request.clear()
            }
        })

        request.onError(IllegalArgumentException("permission failed"))

        assertEquals(listOf("page", "queue"), calls)
        assertCallbacksCleared(request)
    }

    private fun populatedRequest() = Request().apply {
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

    private fun assertCallbacksCleared(request: Request) {
        // Check the retaining edges directly instead of relying on nondeterministic GC timing.
        for (name in listOf("grantedCallback", "deniedCallback", "errorCallback", "rationale")) {
            val field = Request::class.java.getDeclaredField(name)
            field.isAccessible = true
            assertNull(name, field.get(request))
        }
    }
}
