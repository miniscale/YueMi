package io.legado.app.ui.code

import android.os.Bundle
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.completion.SimpleCompletionItem
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference

/** 保留 TextMate 的分析、缩进与生命周期，仅在 JS 模式补充书源成员提示。 */
class SourceEditorLanguage(
    private val delegate: TextMateLanguage,
    private val sourceCompletion: Boolean
) : Language by delegate {
    var isAutoCompleteEnabled: Boolean
        get() = delegate.isAutoCompleteEnabled
        set(value) { delegate.isAutoCompleteEnabled = value }

    override fun requireAutoComplete(
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle
    ) {
        if (!isAutoCompleteEnabled) return
        if (sourceCompletion) {
            val start = (position.column - 512).coerceAtLeast(0)
            val before = buildString {
                for (column in start until position.column) append(content.charAt(position.line, column))
            }
            val matches = SourceCompletionCatalog.complete(before)
            if (matches.isNotEmpty()) {
                matches.forEach {
                    publisher.addItem(SimpleCompletionItem(it.name, it.description, it.replaceLength, it.name))
                }
                return
            }
        }
        delegate.requireAutoComplete(content, position, publisher, extraArguments)
    }
}
