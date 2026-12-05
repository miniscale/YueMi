package io.legado.app.ui.config.bubble

import android.app.Application
import app.cash.turbine.test
import io.legado.app.help.config.BubblePackageManager
import io.mockk.mockk
import io.mockk.Called
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** 测试气泡草稿及原生评论卡片配置；Application 只是 AndroidViewModel 持有的无行为桩。 */
class BubbleManageViewModelTest {

    @Test
    fun `气泡页构造不读取已经迁出的卡片配置`() {
        val settings = mockk<NativeReviewCardSettings>()
        val viewModel = createViewModel(mockk<Application>(), settings)

        assertEquals(emptyList<BubblePackageManager.Entry>(), viewModel.items.value)
        verify { settings wasNot Called }
    }

    @Test
    fun `编辑音频角标草稿保留气泡及原生模板且取消不修改原包`() = runTest {
        val config = BubblePackageManager.Config(
            name = "custom",
            dirName = "custom",
            svgTemplate = "bubble-svg",
            nativeReviewTemplate = "native-json",
            audioBadgeSvgTemplate = "old-badge-svg",
        )
        val entry = BubblePackageManager.Entry(
            config,
            BubblePackageManager.Source.LOCAL,
            "custom",
        )
        val viewModel = createViewModel(mockk<Application>(), FakeNativeReviewCardSettings(true))

        viewModel.startEdit(entry)
        viewModel.updateDraft { it.copy(audioBadgeSvgTemplate = "new-badge-svg") }
        assertEquals("new-badge-svg", viewModel.draft.value?.audioBadgeSvgTemplate)
        assertEquals("bubble-svg", viewModel.draft.value?.svgTemplate)
        assertEquals("native-json", viewModel.draft.value?.nativeReviewTemplate)
        viewModel.updateDraft { it.copy(audioBadgeSvgTemplate = null) }
        assertEquals(null, viewModel.draft.value?.audioBadgeSvgTemplate)
        viewModel.clearDraft()
        assertEquals(null, viewModel.draft.value)
        assertEquals("old-badge-svg", config.audioBadgeSvgTemplate)
        viewModel.events.test { expectNoEvents() }
    }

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
            val viewModel = createViewModel(application, settings)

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
        val viewModel = createViewModel(mockk<Application>(), settings)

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
        val viewModel = createViewModel(mockk<Application>(), settings)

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
            val viewModel = createViewModel(mockk<Application>(), settings)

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
            val viewModel = createViewModel(mockk<Application>(), settings)
            val changedEnabled = !initialEnabled

            viewModel.setNativeReviewCardEnabled(changedEnabled)
            viewModel.events.test {
                assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
                viewModel.setNativeReviewCardEnabled(changedEnabled)
                expectNoEvents()
            }

            val recreated = createViewModel(mockk<Application>(), settings)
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

    @Test
    fun `初始字号读取独立配置且不写入不发事件`() = runTest {
        for (initialTextSize in listOf(10, 16, 24, 40)) {
            val settings = FakeNativeReviewCardSettings(true, initialTextSize)
            val application = mockk<Application>()
            val viewModel = createViewModel(application, settings)

            viewModel.nativeReviewCardTextSize.test {
                assertEquals(initialTextSize, awaitItem())
                expectNoEvents()
            }
            viewModel.events.test { expectNoEvents() }
            assertEquals(emptyList<Int>(), settings.textSizeWrites)
            verify { application wasNot Called }
        }
    }

    @Test
    fun `越界持久化字号读取时收敛且不回写`() = runTest {
        for ((stored, expected) in listOf(Int.MIN_VALUE to 10, Int.MAX_VALUE to 40)) {
            val settings = FakeNativeReviewCardSettings(true, stored)
            val viewModel = createViewModel(mockk<Application>(), settings)

            assertEquals(expected, viewModel.nativeReviewCardTextSize.value)
            assertEquals(emptyList<Int>(), settings.textSizeWrites)
            viewModel.events.test { expectNoEvents() }
        }
    }

    @Test
    fun `调整字号持久化且开关两种状态都只发一个重排事件`() = runTest {
        for (enabled in listOf(false, true)) {
            val settings = FakeNativeReviewCardSettings(enabled)
            val viewModel = createViewModel(mockk<Application>(), settings)

            viewModel.nativeReviewCardTextSize.test {
                assertEquals(16, awaitItem())
                viewModel.setNativeReviewCardTextSize(22)
                assertEquals(22, awaitItem())
                expectNoEvents()
            }
            assertEquals(22, settings.textSize)
            assertEquals(listOf(22), settings.textSizeWrites)
            assertEquals(enabled, settings.enabled)
            assertEquals(emptyList<Boolean>(), settings.writes)
            viewModel.events.test {
                assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
                expectNoEvents()
            }
        }
    }

    @Test
    fun `字号写入收敛至边界且重复有效值不保存不发事件`() = runTest {
        val settings = FakeNativeReviewCardSettings(true)
        val viewModel = createViewModel(mockk<Application>(), settings)

        viewModel.events.test {
            viewModel.setNativeReviewCardTextSize(16)
            expectNoEvents()
            viewModel.setNativeReviewCardTextSize(Int.MIN_VALUE)
            assertEquals(10, viewModel.nativeReviewCardTextSize.value)
            assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
            viewModel.setNativeReviewCardTextSize(9)
            viewModel.setNativeReviewCardTextSize(10)
            expectNoEvents()
            viewModel.setNativeReviewCardTextSize(Int.MAX_VALUE)
            assertEquals(40, viewModel.nativeReviewCardTextSize.value)
            assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
            viewModel.setNativeReviewCardTextSize(41)
            viewModel.setNativeReviewCardTextSize(40)
            expectNoEvents()
        }
        assertEquals(40, settings.textSize)
        assertEquals(listOf(10, 40), settings.textSizeWrites)
    }

    @Test
    fun `重新创建读取已保存字号且重复设置不新增事件`() = runTest {
        val settings = FakeNativeReviewCardSettings(true)
        val viewModel = createViewModel(mockk<Application>(), settings)
        viewModel.setNativeReviewCardTextSize(25)
        viewModel.events.test {
            assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
        }

        val recreated = createViewModel(mockk<Application>(), settings)
        assertEquals(25, recreated.nativeReviewCardTextSize.value)
        recreated.events.test {
            recreated.setNativeReviewCardTextSize(25)
            expectNoEvents()
        }
        assertEquals(listOf(25), settings.textSizeWrites)
    }

    @Test
    fun `字号弹窗打开取消不改配置不发事件`() = runTest {
        val settings = FakeNativeReviewCardSettings(true)
        val viewModel = createViewModel(mockk<Application>(), settings)

        viewModel.showNativeReviewCardTextSizeDialog.test {
            assertEquals(false, awaitItem())
            viewModel.setNativeReviewCardTextSizeDialogVisible(true)
            assertEquals(true, awaitItem())
            viewModel.setNativeReviewCardTextSizeDialogVisible(false)
            assertEquals(false, awaitItem())
            expectNoEvents()
        }
        assertEquals(16, viewModel.nativeReviewCardTextSize.value)
        assertEquals(emptyList<Int>(), settings.textSizeWrites)
        viewModel.events.test { expectNoEvents() }
    }

    @Test
    fun `构造读取软件渲染持久化状态且不访问其他配置不发事件`() = runTest {
        for (initialEnabled in listOf(false, true)) {
            val application = mockk<Application>()
            val cardSettings = mockk<NativeReviewCardSettings>()
            val renderingSettings = FakeBubbleRenderingSettings(initialEnabled)
            val viewModel = BubbleManageViewModel(application, cardSettings, renderingSettings)

            viewModel.forceSoftwareBubble.test {
                assertEquals(initialEnabled, awaitItem())
                expectNoEvents()
            }
            assertEquals(emptyList<Boolean>(), renderingSettings.writes)
            viewModel.events.test { expectNoEvents() }
            verify { application wasNot Called }
            verify { cardSettings wasNot Called }
        }
    }

    @Test
    fun `双向切换软件渲染保存状态且只发送一次阅读重排事件`() = runTest {
        for (initialEnabled in listOf(false, true)) {
            val cardSettings = mockk<NativeReviewCardSettings>()
            val renderingSettings = FakeBubbleRenderingSettings(initialEnabled)
            val viewModel = BubbleManageViewModel(mockk<Application>(), cardSettings, renderingSettings)
            val changedEnabled = !initialEnabled

            viewModel.forceSoftwareBubble.test {
                assertEquals(initialEnabled, awaitItem())
                viewModel.setForceSoftwareBubble(changedEnabled)
                assertEquals(changedEnabled, awaitItem())
                expectNoEvents()
            }
            assertEquals(changedEnabled, renderingSettings.forceSoftwareBubble)
            assertEquals(listOf(changedEnabled), renderingSettings.writes)
            viewModel.events.test {
                assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
                expectNoEvents()
            }
            verify { cardSettings wasNot Called }
        }
    }

    @Test
    fun `重复设置相同软件渲染状态不保存不发事件`() = runTest {
        for (initialEnabled in listOf(false, true)) {
            val renderingSettings = FakeBubbleRenderingSettings(initialEnabled)
            val viewModel = BubbleManageViewModel(
                mockk<Application>(), mockk<NativeReviewCardSettings>(), renderingSettings,
            )

            viewModel.setForceSoftwareBubble(initialEnabled)
            viewModel.setForceSoftwareBubble(initialEnabled)

            assertEquals(initialEnabled, viewModel.forceSoftwareBubble.value)
            assertEquals(emptyList<Boolean>(), renderingSettings.writes)
            viewModel.events.test { expectNoEvents() }
        }
    }

    @Test
    fun `重新创建读取软件渲染保存状态且重复设置不新增事件`() = runTest {
        for (initialEnabled in listOf(false, true)) {
            val renderingSettings = FakeBubbleRenderingSettings(initialEnabled)
            val viewModel = BubbleManageViewModel(
                mockk<Application>(), mockk<NativeReviewCardSettings>(), renderingSettings,
            )
            val changedEnabled = !initialEnabled
            viewModel.setForceSoftwareBubble(changedEnabled)
            viewModel.events.test {
                assertEquals(BubbleEvent.ReaderConfigChanged, awaitItem())
                expectNoEvents()
            }

            val recreated = BubbleManageViewModel(
                mockk<Application>(), mockk<NativeReviewCardSettings>(), renderingSettings,
            )
            assertEquals(changedEnabled, recreated.forceSoftwareBubble.value)
            recreated.setForceSoftwareBubble(changedEnabled)
            assertEquals(listOf(changedEnabled), renderingSettings.writes)
            recreated.events.test { expectNoEvents() }
        }
    }

    private fun createViewModel(application: Application, settings: NativeReviewCardSettings) =
        BubbleManageViewModel(application, settings, FakeBubbleRenderingSettings(false))
}

/** 与 AppConfig 软件渲染适配器同步：setter 持久化，重建后读取最近保存的状态。 */
private class FakeBubbleRenderingSettings(initialEnabled: Boolean) : BubbleRenderingSettings {
    val writes = mutableListOf<Boolean>()

    override var forceSoftwareBubble: Boolean = initialEnabled
        set(value) {
            writes += value
            field = value
        }
}

/** 与默认 AppConfig 适配器同步：setter 保存值，下一次 getter 返回最近保存值。 */
private class FakeNativeReviewCardSettings(
    initialEnabled: Boolean,
    initialTextSize: Int = 16,
) : NativeReviewCardSettings {
    val writes = mutableListOf<Boolean>()
    val textSizeWrites = mutableListOf<Int>()

    override var enabled: Boolean = initialEnabled
        set(value) {
            writes += value
            field = value
        }

    override var textSize: Int = initialTextSize
        set(value) {
            textSizeWrites += value
            field = value
        }
}
