package io.legado.app.model

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTaskProtocolNotificationTest {

    @Test
    fun disabledNotificationsAreReportedWithoutStoppingLaterActions() = runTest {
        val context = mockk<Context>()
        val manager = mockk<NotificationManagerCompat>()
        every { manager.areNotificationsEnabled() } returns false
        mockkStatic(NotificationManagerCompat::class)
        try {
            every { NotificationManagerCompat.from(context) } returns manager
            val result = AutoTaskProtocol.handle(
                """
                [
                  {"type": "notify", "title": "first", "content": "a"},
                  {"type": "notify", "title": "second", "content": "b"}
                ]
                """.trimIndent(),
                context,
            )

            assertTrue(result.handled)
            assertEquals(listOf("通知未发送: first", "通知未发送: second"), result.details)
            verify(exactly = 2) { manager.areNotificationsEnabled() }
        } finally {
            unmockkStatic(NotificationManagerCompat::class)
        }
    }
}
