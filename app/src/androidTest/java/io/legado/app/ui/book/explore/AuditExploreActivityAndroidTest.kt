package io.legado.app.ui.book.explore

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.ui.book.explore.compose.ExploreShowController
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** 真实Activity/LiveData/Compose状态桥：缺源错误和显式重试；debug超时关闭，不能当作60秒超时测试。 */
class AuditExploreActivityAndroidTest {
    @Test
    fun missingSourceEndsLoadingAndExplicitRetryReportsErrorAgain() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, ExploreShowActivity::class.java)
            .putExtra("sourceUrl", "https://audit-missing-${UUID.randomUUID()}.invalid/")
            .putExtra("exploreUrl", "https://audit.invalid/list")
        ActivityScenario.launch<ExploreShowActivity>(intent).use { scenario ->
            fun awaitError() {
                val until = System.nanoTime() + 10_000_000_000L
                var seen = false
                while (System.nanoTime() < until && !seen) {
                    scenario.onActivity { activity ->
                        val controller = controller(activity)
                        seen = controller.footer.isError && !controller.footer.isLoading
                        if (seen) assertTrue(controller.footer.message.orEmpty().contains("发现书源不存在"))
                    }
                    if (!seen) Thread.sleep(50)
                }
                assertTrue("Real Activity footer did not reach error terminal state", seen)
            }
            awaitError()
            scenario.onActivity { activity ->
                val controller = controller(activity)
                controller.requestLoadNext(forceLoad = true)
                assertTrue(controller.footer.isLoading)
                assertFalse(controller.footer.isError)
            }
            awaitError()
        }
    }

    private fun controller(activity: ExploreShowActivity): ExploreShowController =
        ExploreShowActivity::class.java.getDeclaredMethod("getController").apply { isAccessible = true }.invoke(activity) as ExploreShowController
}
