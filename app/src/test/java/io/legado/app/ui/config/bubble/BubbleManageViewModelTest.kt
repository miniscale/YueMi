package io.legado.app.ui.config.bubble

import android.app.Application
import app.cash.turbine.test
import io.mockk.mockk
import io.mockk.Called
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** 仅测试原生评论卡片配置；Application 只是 AndroidViewModel 持有的无行为桩。 */
class BubbleManageViewModelTest {

    @Test
    fun `Android 工厂仍可查找 Application 单参数构造`() = runTest {
        val constructor = BubbleManageViewModel::class.java.getConstructor(Application::class.java)

        assertEquals(listOf(Application::class.java), constructor.parameterTypes.toList())
    }

    @Test
    fun `初始开关读取持久化配置且不写入不发事件`() = runTest {
        for (initialEnabled in listOf(false, true)) {
            val settings = FakeNativeReviewCardSettings(initialEnabled)
            val application = mockk<Application>()
            val viewModel = BubbleManageViewModel(application, settings)

            viewModel.nativeReviewCardEnabled.test {
                assertEquals(initialEnabled, awaitItem())
                expectNoEvents()
            }
            viewModel.events.test {
                expectNoEvents()
            }
            assertEquals(emptyList<Boolean>(), settings.writes)
            verify { application wasNot Called }
        }
    }

    @Test
    fun `开启卡片持久化状态且只发送一个阅读配置变更事件`() = runTest {
        val settings = FakeNativeReviewCardSettings(false)
        val viewModel = BubbleManageViewModel(mockk<Application>(), settings)

        viewModel.nativeReviewCardEnabled.test {
            assertEquals(false, awaitItem())
            viewModel.setNativeReviewCardEnabled(true)
            assertEquals(true, awaitItem())
            expectNoEvents()
        }
        assertEquals(true, settings.enabled)
        assertEquals(listOf(true), settings.writes)
        viewModel.events.test {
            assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
            expectNoEvents()
        }
    }

    @Test
    fun `关闭卡片持久化状态且只发送一个阅读配置变更事件`() = runTest {
        val settings = FakeNativeReviewCardSettings(true)
        val viewModel = BubbleManageViewModel(mockk<Application>(), settings)

        viewModel.nativeReviewCardEnabled.test {
            assertEquals(true, awaitItem())
            viewModel.setNativeReviewCardEnabled(false)
            assertEquals(false, awaitItem())
            expectNoEvents()
        }
        assertEquals(false, settings.enabled)
        assertEquals(listOf(false), settings.writes)
        viewModel.events.test {
            assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
            expectNoEvents()
        }
    }

    @Test
    fun `重复设置相同开关值不写入不发事件`() = runTest {
        for (initialEnabled in listOf(false, true)) {
            val settings = FakeNativeReviewCardSettings(initialEnabled)
            val viewModel = BubbleManageViewModel(mockk<Application>(), settings)

            viewModel.nativeReviewCardEnabled.test {
                assertEquals(initialEnabled, awaitItem())
                viewModel.setNativeReviewCardEnabled(initialEnabled)
                viewModel.setNativeReviewCardEnabled(initialEnabled)
                expectNoEvents()
            }
            viewModel.events.test {
                expectNoEvents()
            }
            assertEquals(initialEnabled, settings.enabled)
            assertEquals(emptyList<Boolean>(), settings.writes)
        }
    }

    @Test
    fun `重新创建读取变更后的持久化值且重复设置不新增事件`() = runTest {
        for (initialEnabled in listOf(false, true)) {
            val settings = FakeNativeReviewCardSettings(initialEnabled)
            val viewModel = BubbleManageViewModel(mockk<Application>(), settings)
            val changedEnabled = !initialEnabled

            viewModel.setNativeReviewCardEnabled(changedEnabled)
            viewModel.events.test {
                assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
                viewModel.setNativeReviewCardEnabled(changedEnabled)
                expectNoEvents()
            }

            val recreated = BubbleManageViewModel(mockk<Application>(), settings)
            recreated.nativeReviewCardEnabled.test {
                assertEquals(changedEnabled, awaitItem())
            }
            recreated.events.test {
                expectNoEvents()
            }
            assertEquals(changedEnabled, settings.enabled)
            assertEquals(listOf(changedEnabled), settings.writes)
        }
    }
}

/** 与默认 AppConfig 适配器同步：setter 保存值，下一次 getter 返回最近保存值。 */
private class FakeNativeReviewCardSettings(initialEnabled: Boolean) : NativeReviewCardSettings {
    val writes = mutableListOf<Boolean>()

    override var enabled: Boolean = initialEnabled
        set(value) {
            writes += value
            field = value
        }
}
