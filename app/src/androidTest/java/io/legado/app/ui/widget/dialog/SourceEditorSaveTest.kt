package io.legado.app.ui.widget.dialog

import android.view.ContextThemeWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import io.legado.app.R
import io.legado.app.ui.book.source.edit.SourceJsonEditDialog
import io.legado.app.ui.rss.source.edit.RssSourceJsonEditDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 直接走两个保存入口及 URL 编辑器，防止回调遮蔽和字段串写。 */
@RunWith(AndroidJUnit4::class)
class SourceEditorSaveTest {
    @Test
    fun validJsonCallsEachEditorCallbackExactlyOnce() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val content = "{\"name\":\"source\"}"
            val bookSaved = mutableListOf<String>()
            val rssSaved = mutableListOf<String>()
            assertTrue(SourceJsonEditDialog("{}", bookSaved::add).onSave(content))
            assertTrue(RssSourceJsonEditDialog("{}", rssSaved::add).onSave(content))
            assertEquals(listOf(content), bookSaved)
            assertEquals(listOf(content), rssSaved)
        }
    }

    @Test
    fun urlAndBodyScriptsSerializeIndependentlyIncludingEmptyValues() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.AppTheme_Light)
            val dialog = UrlOptionDialog(context) { }
            // 不显示窗口，仍使用生产布局和生产字段收集方法。
            val collect = UrlOptionDialog::class.java.getDeclaredMethod("getUrlOption")
                .apply { isAccessible = true }
            for (js in listOf("", "urlScript()")) {
                for (bodyJs in listOf("", "bodyScript()")) {
                    dialog.binding.editJs.setText(js)
                    dialog.binding.editBodyJs.setText(bodyJs)
                    val json = JsonParser.parseString(io.legado.app.utils.GSON.toJson(collect.invoke(dialog)))
                        .asJsonObject
                    assertEquals(js.ifBlank { null }, json.get("js")?.asString)
                    assertEquals(bodyJs.ifBlank { null }, json.get("bodyJs")?.asString)
                }
            }
        }
    }
}
