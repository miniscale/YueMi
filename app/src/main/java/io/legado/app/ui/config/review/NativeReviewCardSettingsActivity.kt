package io.legado.app.ui.config.review

import android.content.Intent
import android.content.res.Configuration
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.constant.EventBus
import io.legado.app.databinding.ActivityConfigBinding
import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.help.config.NativeReviewCardTemplateImportRequests
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.prefs.fragment.PreferenceFragment
import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.model.ImageProvider
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 独立卡片编辑器；所有输入先写私有草稿，只有“应用”才更新正文。 */
class NativeReviewCardSettingsActivity : BaseActivity<ActivityConfigBinding>() {
    companion object {
        fun templateImportIntent(context: android.content.Context, packageId: String, packageName: String, templateText: String): Intent? = try {
            val token = NativeReviewCardTemplateImportRequests.stage(templateText, packageId, packageName)
            Intent(context, NativeReviewCardSettingsActivity::class.java)
                .putExtra(NativeReviewCardTemplateImportRequests.EXTRA_TOKEN, token)
        } catch (_: IllegalArgumentException) { null }
    }

    override val binding by viewBinding(ActivityConfigBinding::inflate)
    private var closing = false

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.titleBar.setTitle(R.string.native_review_card_settings_title)
        if (savedInstanceState == null) supportFragmentManager.beginTransaction()
            .replace(R.id.configFrameLayout, EditorFragment(), "cardEditor").commit()
    }

    override fun supportFinishAfterTransition() = finish()

    override fun finish() {
        val fragment = supportFragmentManager.findFragmentByTag("cardEditor") as? EditorFragment
        if (closing || fragment == null) super.finish() else fragment.requestLeave {
            closing = true
            finish()
        }
    }

    class EditorFragment : PreferenceFragment() {
        private var session: NativeReviewCardDrafts.Session? = null
        private var draft: NativeReviewCardDrafts.Draft? = null
        private var busy = false
        private var leaveDialog = false
        private var recovered: NativeReviewCardDrafts.Draft? = null
        private val saves get() = NativeReviewCardEditorOperations.mutex
        private val preferences by lazy {
            NativeReviewCardPreferences(requireContext(), requireActivity().intent, preferenceScreen,
                { draft }, { session != null }, ::changed, ::showSessionConflict,
                { importDeferred = false; showPendingImport() }, ::applyDraft, ::openSourceRules,
                ::discardAndReload, { night, hasReviews ->
                    previewNight = night
                    chapterHasReviews = hasReviews
                })
        }
        private var previewNight = false
        private var chapterHasReviews = true
        private var importDialog = false
        private var importDeferred = false
        private var sessionDialog = false

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
            preferenceScreen.addPreference(Preference(requireContext()).apply { title = "正在读取卡片设置…" })
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            previewNight = savedInstanceState?.getBoolean("cardPreviewNight")
                ?: (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
            chapterHasReviews = savedInstanceState?.getBoolean("cardPreviewChapterHasReviews", true) ?: true
            recovered = savedInstanceState?.getString("cardDraftState")?.let(NativeReviewCardDrafts::decode)
            importDeferred = savedInstanceState?.getBoolean("cardImportDeferred", false) ?: false
            load()
        }

        override fun onSaveInstanceState(outState: Bundle) {
            draft?.let { value ->
                val raw = NativeReviewCardDrafts.encode(value)
                if (raw.length <= 131_072) outState.putString("cardDraftState", raw)
            }
            outState.putBoolean("cardImportDeferred", importDeferred)
            outState.putBoolean("cardPreviewNight", previewNight)
            outState.putBoolean("cardPreviewChapterHasReviews", chapterHasReviews)
            super.onSaveInstanceState(outState)
        }

        override fun onResume() {
            super.onResume()
            session?.let {
                if (!NativeReviewCardDrafts.isActive(it.generation)) load()
                else showPendingImport()
            }
        }

        private fun load() {
            if (busy) return
            busy = true
            preferenceScreen.isEnabled = false
            lifecycleScope.launch {
                try {
                    saves.withLock {
                        val loaded = withContext(Dispatchers.IO) {
                            NativeReviewCardDrafts.open(NativeReviewCardSettings.retryLoad())
                        }
                        if (!isAdded || view == null) return@withLock
                        val restored = recoverReviewCardDraft(recovered, loaded)
                        session = loaded
                        draft = restored
                        recovered = null
                        // Bundle input may predate an explicit discard in another editor.
                        // Keep it visible, but only explicit adoption can replace the durable draft.
                        if (restored != loaded.draft) session = null
                        if (!isAdded || view == null) return@withLock
                        render()
                        NativeReviewCardSettings.loadError()?.let { context?.toastOnUi(it) }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (isAdded && view != null) {
                        preferences.showLoadError(error.localizedMessage, ::load, ::discardAndReload)
                    }
                } finally {
                    busy = false
                    if (isAdded && view != null) {
                        preferenceScreen.isEnabled = true
                        showPendingImport()
                    }
                }
            }
        }

        private fun changed(value: NativeReviewCardDrafts.Draft, rebuild: Boolean = false) {
            draft = value
            preferences.update(value)
            val token = session?.generation
            if (token == null) {
                showSessionConflict()
            } else lifecycleScope.launch {
                saves.withLock {
                    try {
                        val saved = withContext(Dispatchers.IO) { NativeReviewCardDrafts.save(token, value) }
                        if (!saved && session?.generation == token) {
                            session = null
                            if (isAdded && view != null) showSessionConflict()
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) { context?.toastOnUi("草稿保存失败：${error.localizedMessage}") }
                }
            }
            if (rebuild) render()
        }

        private fun showSessionConflict() {
            if (sessionDialog || !isAdded || view == null || busy) return
            sessionDialog = true
            AlertDialog.Builder(requireContext())
                .setMessage("草稿已由其他入口更新。当前输入仍在本页；保留为新草稿会替换最新草稿，但不会应用正文。")
                .setPositiveButton("保留当前输入为新草稿") { _, _ -> keepAsNewDraft() }
                .setNegativeButton("重载最新草稿") { _, _ -> recovered = null; session = null; load() }
                .setNeutralButton("继续编辑", null)
                .setOnDismissListener { sessionDialog = false }.show()
        }

        private fun keepAsNewDraft() {
            val value = draft ?: return
            if (busy) return
            busy = true
            preferenceScreen.isEnabled = false
            lifecycleScope.launch {
                withContext(NonCancellable) {
                    try {
                        saves.withLock {
                            val restored = withContext(Dispatchers.IO) {
                                val base = NativeReviewCardSettings.retryLoad()
                                val opened = NativeReviewCardDrafts.open(base)
                                val rebased = value.copy(base = base, value = value.value.copy(revision = base.revision))
                                NativeReviewCardDrafts.replace(opened.generation, rebased)
                            }
                            if (restored != null) { session = restored; draft = restored.draft }
                            if (isAdded && view != null) {
                                if (restored == null) context?.toastOnUi("草稿再次更新，当前输入仍保留") else render()
                            }
                        }
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        context?.toastOnUi("草稿保存失败：${error.localizedMessage}")
                    } finally {
                        busy = false
                        if (isAdded && view != null) preferenceScreen.isEnabled = true
                    }
                }
            }
        }

        private fun render() {
            preferences.previewNight = previewNight
            preferences.chapterHasReviews = chapterHasReviews
            preferences.render()
        }

        private fun applyDraft() {
            val value = draft ?: return
            if (busy) return
            val generation = session?.generation
            if (generation == null || !NativeReviewCardDrafts.isActive(generation)) { showSessionConflict(); return }
            val template = NativeReviewCardTemplate.parse(value.templateText)
            if (template == null) { requireContext().toastOnUi("模板 JSON 无效，草稿已保留"); return }
            busy = true
            preferenceScreen.isEnabled = false
            lifecycleScope.launch {
                // 落盘、失效草稿与通知是同一次用户确认；旋转或退后台不能在落盘后漏发重排。
                withContext(NonCancellable) {
                    try {
                        saves.withLock {
                            if (!NativeReviewCardDrafts.isActive(generation)) {
                                session = null
                                context?.toastOnUi("草稿会话已更新，当前输入仍保留；请处理草稿冲突")
                                return@withLock
                            }
                            val result = withContext(Dispatchers.IO) {
                                NativeReviewCardSettings.apply(value.base.revision, value.value.copy(template = template))
                            }
                            when (result) {
                                is NativeReviewCardSettings.ApplyResult.Success -> {
                                    ImageProvider.clear()
                                    postEvent(EventBus.UP_CONFIG, arrayListOf(5))
                                    session = withContext(Dispatchers.IO) {
                                        NativeReviewCardDrafts.discard()
                                        NativeReviewCardDrafts.open(result.snapshot)
                                    }
                                    draft = session?.draft
                                    if (isAdded && view != null) {
                                        render()
                                        context?.toastOnUi("卡片设置已应用")
                                    }
                                }
                                is NativeReviewCardSettings.ApplyResult.Conflict -> context?.toastOnUi("配置已由其他入口更新到版本 ${result.current.revision}；草稿保留。请放弃草稿后重载再编辑。")
                                is NativeReviewCardSettings.ApplyResult.Failure -> context?.toastOnUi("应用失败，草稿保留：${result.message}")
                            }
                        }
                    } finally {
                        busy = false
                        if (isAdded && view != null) preferenceScreen.isEnabled = true
                    }
                }
            }
        }

        private fun openSourceRules() {
            if (busy) return
            val value = draft ?: return
            val token = session?.generation ?: return
            val entry = requireActivity().intent
            if (entry.getStringExtra("sourceUrl").isNullOrBlank()) return
            busy = true
            preferenceScreen.isEnabled = false
            lifecycleScope.launch {
                try {
                    val saved = saves.withLock {
                        withContext(Dispatchers.IO) { NativeReviewCardDrafts.save(token, value) }
                    }
                    if (!isAdded || view == null) return@launch
                    if (saved) {
                        startActivity(Intent(requireContext(), io.legado.app.ui.book.source.edit.BookSourceEditActivity::class.java)
                            .withReviewContext(entry).putExtra("cardRules", true))
                    } else {
                        session = null
                        context?.toastOnUi("草稿会话已失效，当前输入仍保留；请处理草稿冲突")
                        render()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (isAdded && view != null) context?.toastOnUi("草稿未能保存：${error.localizedMessage}")
                } finally {
                    busy = false
                    if (isAdded && view != null) preferenceScreen.isEnabled = true
                }
            }
        }

        private fun discardAndReload() {
            if (busy) return
            busy = true
            preferenceScreen.isEnabled = false
            lifecycleScope.launch {
                try {
                    saves.withLock {
                        withContext(NonCancellable + Dispatchers.IO) { NativeReviewCardDrafts.discard() }
                        session = null
                        draft = null
                        recovered = null
                    }
                } finally {
                    busy = false
                    if (isAdded && view != null) { preferenceScreen.isEnabled = true; load() }
                }
            }
        }

        private fun showPendingImport() {
            if (busy || importDialog || importDeferred || !isAdded || view == null) return
            val value = draft ?: return
            val entry = requireActivity().intent
            val token = entry.getStringExtra(NativeReviewCardTemplateImportRequests.EXTRA_TOKEN) ?: return
            val request = NativeReviewCardTemplateImportRequests.peek(token)
            if (request == null) {
                entry.removeExtra(NativeReviewCardTemplateImportRequests.EXTRA_TOKEN)
                context?.toastOnUi("旧包导入请求已失效，请重新打开旧包模板")
                return
            }
            if (!value.isDirty) { importTemplate(token); return }
            importDialog = true
            AlertDialog.Builder(requireContext())
                .setMessage("已有未应用草稿。导入「${request.packageName}」只替换模板草稿；字号、行距、显示和 SVG 转换保留已应用个人设置。")
                .setPositiveButton("继续编辑现有草稿") { _, _ -> importDeferred = true }
                .setNegativeButton("放弃草稿并导入") { _, _ -> importTemplate(token) }
                .setNeutralButton("取消导入") { _, _ ->
                    // Cancellation never consumes the staged payload or alters either draft/config.
                    importDeferred = true
                    entry.removeExtra(NativeReviewCardTemplateImportRequests.EXTRA_TOKEN)
                    render()
                }
                .setOnCancelListener { importDeferred = true }
                .setOnDismissListener { importDialog = false }.show()
        }

        private fun importTemplate(token: String) {
            if (busy) return
            val entry = requireActivity().intent
            val selected = draft?.selectedType ?: "godReview"
            busy = true
            preferenceScreen.isEnabled = false
            lifecycleScope.launch {
                withContext(NonCancellable) {
                    try {
                        saves.withLock {
                            val imported = withContext(Dispatchers.IO) {
                                val request = NativeReviewCardTemplateImportRequests.peek(token)
                                    ?: error("导入请求已失效，请重新打开旧包")
                                val base = NativeReviewCardSettings.retryLoad()
                                val opened = NativeReviewCardDrafts.open(base)
                                val value = importedReviewCardDraft(base, selected, request)
                                NativeReviewCardDrafts.replace(opened.generation, value)
                                    ?: error("草稿会话已更新，导入请求保留，请重试")
                            }
                            // Consume only after durable draft replacement; failures retain old draft and token.
                            NativeReviewCardTemplateImportRequests.consume(token)
                            entry.removeExtra(NativeReviewCardTemplateImportRequests.EXTRA_TOKEN)
                            session = imported
                            draft = imported.draft
                            recovered = null
                            importDeferred = false
                            if (isAdded && view != null) {
                                render()
                                context?.toastOnUi("模板已载入草稿，仍需点击应用；正文与旧气泡包未修改")
                            }
                        }
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        if (isAdded && view != null) context?.toastOnUi("导入失败，原草稿与请求保留：${error.localizedMessage}")
                    } finally {
                        busy = false
                        if (isAdded && view != null) preferenceScreen.isEnabled = true
                    }
                }
            }
        }

        fun requestLeave(close: () -> Unit) {
            if (busy || leaveDialog) return
            val value = draft
            if (value == null || !value.isDirty) { close(); return }
            leaveDialog = true
            alert(
                titleResource = R.string.review_card_leave_title,
                messageResource = R.string.review_card_leave_message,
            ) {
                positiveButton(R.string.review_card_leave_keep) {
                    lifecycleScope.launch {
                        val saved = saves.withLock { runCatching { withContext(Dispatchers.IO) {
                            NativeReviewCardDrafts.save(requireNotNull(session).generation, value)
                        } } }
                        saved.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                        if (isAdded && view != null) {
                            if (saved.getOrDefault(false)) close() else {
                                context?.toastOnUi("草稿未能保存，当前输入仍保留；请继续编辑或处理草稿冲突")
                                if (saved.isSuccess) { session = null; showSessionConflict() }
                            }
                        }
                    }
                }
                negativeButton(R.string.review_card_leave_discard) {
                    lifecycleScope.launch { saves.withLock { withContext(Dispatchers.IO) { NativeReviewCardDrafts.discard() } }; if (isAdded && view != null) close() }
                }
                neutralButton(R.string.review_card_leave_continue)
                onDismiss { leaveDialog = false }
            }
        }
    }
}

internal fun typeLabel(type: String): String = when (type) {
    "godReview" -> "神评论"
    "authorReview" -> "作家评论"
    "authorSay" -> "作家的话"
    else -> "本章说"
}

