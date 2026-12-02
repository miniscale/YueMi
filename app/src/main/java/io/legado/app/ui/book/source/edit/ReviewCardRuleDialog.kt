package io.legado.app.ui.book.source.edit

import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentDialog
import androidx.activity.addCallback
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.domain.model.ReviewCardResult
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardTypeRule
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.utils.dpToPx
import io.legado.app.ui.config.review.NativeReviewCardSettingsActivity
import io.legado.app.utils.setLayout
import kotlinx.coroutines.CoroutineStart

/** Source-owned draft session. Opening/restoring never requests a chapter or saves a source. */
class ReviewCardRuleDialog : BaseDialogFragment(0) {
    private lateinit var model: ReviewCardEditViewModel
    private lateinit var scroll: ScrollView
    private lateinit var form: LinearLayout
    private lateinit var exitPanel: LinearLayout
    private val fields = linkedMapOf<String, EditText>()
    private var built = false
    private var pendingTestContext: io.legado.app.domain.gateway.ReviewCardTestChapter? = null
    private var observing = false
    private var style: NativeReviewCardSettings.Snapshot? = null
    private var styleTicket = 0L
    private var lastResult: ReviewCardResult? = null
    private var resultPanel: LinearLayout? = null
    private var status: TextView? = null
    private var runButton: Button? = null
    private var conflictPanel: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isCancelable = false
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog = ComponentDialog(requireContext(), theme).apply {
        onBackPressedDispatcher.addCallback(this@ReviewCardRuleDialog) { requestExit() }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        built = false
        fields.clear()
        val root = column()
        val titleBar = inflater.inflate(R.layout.dialog_review_card_rule_header, root, false) as io.legado.app.ui.widget.TitleBar
        titleBar.toolbar.setNavigationOnClickListener { requestExit() }
        root.addView(titleBar)
        scroll = ScrollView(requireContext()).apply { isSaveEnabled = false; isFillViewport = true }
        form = column().apply { val p = 16.dpToPx(); setPadding(p, p, p, p) }
        scroll.addView(form)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        exitPanel = column().apply { visibility = View.GONE }
        root.addView(exitPanel)
        label(form, R.string.review_card_source_restoring)
        return root
    }

    override fun onStart() {
        super.onStart()
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) { onHostSourceReady() }

    /** The host source loads asynchronously, including after process recreation. */
    internal fun onHostSourceReady() {
        if (view == null || observing) return
        val host = activity as? BookSourceEditActivity ?: return dismiss()
        if (!host.isCardSourceReady()) return
        if (!::model.isInitialized) model = ViewModelProvider(this, host.cardRuleEditorFactory())[ReviewCardEditViewModel::class.java]
        pendingTestContext?.let { model.replaceTestContext(it) }
        pendingTestContext = null
        observing = true
        model.state.observe(viewLifecycleOwner) { state ->
            if (state.exit != null && !parentFragmentManager.isStateSaved) {
                if (state.exit == "apply") host.mergeCardRuleDraft(model.rules)
                model.consumeExit()
                dismiss()
                return@observe
            }
            if (state.ready && !built) buildForm(host)
            status?.text = buildString {
                if (state.restored) appendLine(getString(R.string.review_card_source_restored))
                if (state.storageFailed) appendLine(getString(R.string.review_card_source_storage_failed))
                append(when {
                    state.saving -> getString(R.string.review_card_source_saving)
                    state.loading -> getString(R.string.review_card_source_loading)
                    state.failed -> getString(R.string.review_card_source_failed)
                    state.expired -> getString(R.string.review_card_source_expired)
                    state.result != null -> state.result.diagnostics.joinToString("\n") {
                        "${kindName(it.kind)}: ${it.status}, ${it.count} ${it.reason}"
                    }
                    else -> getString(R.string.review_card_source_idle)
                })
            }
            conflictPanel?.visibility = if (state.sourceConflict) View.VISIBLE else View.GONE
            setEnabled(form, !state.saving)
            setEnabled(exitPanel, !state.saving)
            runButton?.isEnabled = state.ready && !state.loading && !state.saving && !state.sourceConflict
            if (state.result !== lastResult) {
                lastResult = state.result
                showResults()
            }
        }
        refreshStyle()
    }

    /** Single-task navigation is explicit; ordinary restore/menu reopening never invokes this. */
    internal fun replaceTestContext(value: io.legado.app.domain.gateway.ReviewCardTestChapter) {
        pendingTestContext = value
        if (!::model.isInitialized) return
        if (built) recordPosition()
        built = false
        fields.clear()
        model.replaceTestContext(value)
        pendingTestContext = null
        val host = activity as? BookSourceEditActivity ?: return
        if (view != null && model.state.value?.ready == true && !built) buildForm(host)
    }

    private fun refreshStyle() {
        val ticket = ++styleTicket
        io.legado.app.help.coroutine.Coroutine.async(
            scope = viewLifecycleOwner.lifecycleScope,
            context = kotlinx.coroutines.Dispatchers.IO,
            start = CoroutineStart.LAZY,
        ) { NativeReviewCardSettings.current() }
            .onSuccess { if (ticket == styleTicket) { style = it; showResults() } }.start()
    }

    override fun onResume() {
        super.onResume()
        if (::model.isInitialized && view != null) refreshStyle()
    }

    private fun buildForm(host: BookSourceEditActivity) {
        built = true
        form.removeAllViews()
        label(form, R.string.review_card_source_title)
        label(form, R.string.review_card_source_notice)
        conflictPanel = column().also {
            label(it, R.string.review_card_source_changed)
            button(it, R.string.review_card_source_use_current) { model.useCurrentSource() }
            form.addView(it)
        }
        input(form, "chapterUrlRule", R.string.review_card_source_input, model.rules.chapterUrl, onChange = model::updateUrl)
        val kinds = ReviewCardRules.kinds.toList()
        val selector = spinner(form, R.string.review_card_source_type, kinds.map(::kindName), kinds.indexOf(model.selectedKind).coerceAtLeast(0))
        val group = column().also(form::addView)
        fun showGroup(kind: String) {
            if (group.childCount > 0) recordPosition()
            fields.keys.filter { it.startsWith("rule:") }.toList().forEach(fields::remove)
            group.removeAllViews()
            model.selectKind(kind)
            fun current() = model.rules.types[kind] ?: ReviewCardTypeRule()
            fun field(key: String, label: Int, value: String, change: (ReviewCardTypeRule, String) -> ReviewCardTypeRule) {
                input(group, "rule:$kind:$key", label, value) { model.update(kind, change(current(), it)) }
            }
            val provider = spinner(group, R.string.review_card_source_provider,
                listOf(getString(R.string.review_card_source_body), getString(R.string.review_card_source_rule)),
                if (current().provider == "rule") 1 else 0)
            var first = true
            provider.onItemSelectedListener = selected { index ->
                if (first) first = false else model.update(kind, current().copy(provider = if (index == 1) "rule" else "body"))
            }
            field("list", R.string.review_card_source_list, current().listRule) { r, v -> r.copy(listRule = v) }
            field("payload", R.string.review_card_source_payload, current().payloadRule) { r, v -> r.copy(payloadRule = v) }
            if (kind in ReviewCardRules.paragraphKinds) {
                field("index", R.string.review_card_source_index, current().paragraphIndexRule) { r, v -> r.copy(paragraphIndexRule = v) }
                field("site", R.string.review_card_source_site, current().siteParagraphIdRule) { r, v -> r.copy(siteParagraphIdRule = v) }
            } else label(group, R.string.review_card_source_chapter_end)
        }
        showGroup(model.selectedKind)
        selector.onItemSelectedListener = selected { index -> if (kinds[index] != model.selectedKind) showGroup(kinds[index]) }
        input(form, "bookUrl", R.string.review_card_source_book_url, model.chapter.bookUrl) { model.updateChapter(model.chapter.copy(bookUrl = it)) }
        input(form, "bookName", R.string.review_card_source_book_name, model.chapter.bookName) { model.updateChapter(model.chapter.copy(bookName = it)) }
        input(form, "chapterUrl", R.string.review_card_source_chapter_url, model.chapter.chapterUrl) { model.updateChapter(model.chapter.copy(chapterUrl = it)) }
        input(form, "chapterName", R.string.review_card_source_chapter_name, model.chapter.chapterName) { model.updateChapter(model.chapter.copy(chapterName = it)) }
        input(form, "chapterIndex", R.string.review_card_source_chapter_index, model.chapter.chapterIndex.toString(), true) { model.updateChapter(model.chapter.copy(chapterIndex = it.toIntOrNull() ?: -1)) }
        form.addView(CheckBox(requireContext()).apply {
            setText(R.string.review_card_source_captured)
            isChecked = model.chapter.useCapturedResponse
            setOnCheckedChangeListener { _, checked -> model.updateChapter(model.chapter.copy(useCapturedResponse = checked)) }
        })
        input(form, "body", R.string.review_card_source_response, model.chapter.body) { model.updateChapter(model.chapter.copy(body = it)) }
        runButton = button(form, R.string.review_card_source_run) { recordPosition(); model.test() }
        button(form, R.string.review_card_source_stop) { model.stop() }
        status = TextView(requireContext()).apply { setTextIsSelectable(true) }.also(form::addView)
        resultPanel = column().also(form::addView)
        button(form, R.string.review_card_source_global_settings) {
            recordPosition()
            model.openSettingsAfterCheckpoint {
                if (isAdded && view != null && !parentFragmentManager.isStateSaved) {
                    startActivity(Intent(requireContext(), NativeReviewCardSettingsActivity::class.java))
                }
            }
        }
        button(form, R.string.review_card_source_done) {
            recordPosition()
            model.finish(keepPrivate = true, applyToSource = true)
        }
        button(form, R.string.review_card_source_close) { requestExit() }
        val restored = model.draft
        fields[restored.focusedField]?.let { field ->
            field.requestFocus()
            val size = field.text.length
            field.setSelection(restored.selectionStart.coerceIn(0, size), restored.selectionEnd.coerceIn(0, size))
        }
        scroll.post { scroll.scrollTo(0, restored.scrollY) }
    }

    private fun showResults() {
        val panel = resultPanel ?: return
        panel.removeAllViews()
        val result = lastResult ?: return
        model.verifyForDisplay(result) {
            if (view != null && lastResult === result && resultPanel === panel) {
                val snapshot = style
                if (snapshot != null) renderResults(panel, result, snapshot)
            }
        }
    }

    private fun renderResults(panel: LinearLayout, result: ReviewCardResult,
        snapshot: NativeReviewCardSettings.Snapshot) {
        panel.removeAllViews()
        // Visibility is a reader setting, independent of extraction and of this temporary preview.
        ReviewCardRules.kinds.forEach { kind ->
            val diagnostics = result.diagnostics.filter { it.kind == kind }
            val count = result.cards.count { it.kind == kind }
            panel.addView(TextView(requireContext()).apply {
                text = getString(R.string.review_card_source_type_status, kindName(kind),
                    diagnostics.joinToString { "${it.status} ${it.reason}" }, count,
                    getString(if (kind in snapshot.showTypes) R.string.review_card_source_reading_visible
                        else R.string.review_card_source_reading_hidden))
            })
        }
        if (result.cards.isEmpty()) { label(panel, R.string.review_card_source_no_cards); return }
        label(panel, R.string.review_card_source_preview)
        val select = spinner(panel, R.string.review_card_source_preview,
            result.cards.mapIndexed { index, card -> "${index + 1}. ${kindName(card.kind)} · ${card.paragraphIndex ?: getString(R.string.review_card_source_at_end)}" }, 0)
        val location = TextView(requireContext()).also(panel::addView)
        val preview = ReviewCardResultPreview(requireContext()).also(panel::addView)
        var previewTicket = 0L
        fun show(index: Int) {
            val ticket = ++previewTicket
            location.text = ""
            preview.visibility = View.INVISIBLE
            model.verifyForDisplay(result) {
                if (ticket == previewTicket && view != null && lastResult === result && resultPanel === panel) {
                    val card = result.cards[index]
                    location.text = getString(R.string.review_card_source_location, card.paragraphIndex?.toString()
                        ?: getString(R.string.review_card_source_at_end), card.siteParagraphId) + "\n" +
                        getString(if (card.kind in snapshot.showTypes) R.string.review_card_source_reading_visible
                            else R.string.review_card_source_reading_hidden)
                    preview.setCard(card.source, snapshot)
                    preview.visibility = View.VISIBLE
                }
            }
        }
        show(0)
        select.onItemSelectedListener = selected(::show)
    }

    private fun requestExit() {
        if (!::model.isInitialized) { dismiss(); return }
        if (model.state.value?.saving == true) return
        recordPosition()
        model.stop()
        exitPanel.removeAllViews()
        label(exitPanel, R.string.review_card_source_exit_question)
        button(exitPanel, R.string.review_card_source_keep) { model.finish(keepPrivate = true) }
        button(exitPanel, R.string.review_card_source_discard) { model.finish(keepPrivate = false) }
        button(exitPanel, R.string.review_card_source_stay) { exitPanel.visibility = View.GONE }
        exitPanel.visibility = View.VISIBLE
    }

    private fun recordPosition() {
        if (!::model.isInitialized || !built) return
        val field = form.findFocus() as? EditText
        val key = fields.entries.firstOrNull { it.value === field }?.key ?: model.draft.focusedField
        model.recordPosition(scroll.scrollY, key, field?.selectionStart ?: model.draft.selectionStart,
            field?.selectionEnd ?: model.draft.selectionEnd)
    }

    override fun onPause() {
        if (::model.isInitialized) { recordPosition(); model.stop(); model.checkpoint(0) }
        super.onPause()
    }

    override fun onDestroyView() {
        if (::model.isInitialized) model.stop()
        fields.clear()
        resultPanel = null
        status = null
        runButton = null
        conflictPanel = null
        lastResult = null
        style = null
        styleTicket++
        built = false
        observing = false
        super.onDestroyView()
    }

    private fun column() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; isSaveEnabled = false }
    private fun label(parent: LinearLayout, id: Int) { parent.addView(TextView(requireContext()).apply { setText(id) }) }
    private fun button(parent: LinearLayout, id: Int, action: () -> Unit): Button = Button(requireContext()).apply {
        setText(id); setOnClickListener { action() }; parent.addView(this)
    }
    private fun input(parent: LinearLayout, key: String, labelId: Int, value: String, numeric: Boolean = false, onChange: (String) -> Unit) {
        val field = EditText(requireContext()).apply {
            id = View.generateViewId(); isSaveEnabled = false
            hint = getString(labelId)
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(value)
            doAfterTextChanged { onChange(it?.toString().orEmpty()) }
        }
        fields[key] = field
        parent.addView(TextView(requireContext()).apply { text = getString(labelId); labelFor = field.id })
        parent.addView(field)
    }
    private fun spinner(parent: LinearLayout, id: Int, labels: List<String>, selection: Int): Spinner = Spinner(requireContext()).apply {
        contentDescription = getString(id)
        adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, labels)
        setSelection(selection)
        parent.addView(this)
    }
    private fun selected(action: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { action(position) }
    }
    private fun setEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) for (index in 0 until view.childCount) setEnabled(view.getChildAt(index), enabled)
    }
    private fun kindName(kind: String): String = when (kind) {
        "godReview" -> getString(R.string.review_card_source_god)
        "authorReview" -> getString(R.string.review_card_source_author_review)
        "authorSay" -> getString(R.string.review_card_source_author_say)
        "chapterSay" -> getString(R.string.review_card_source_chapter_say)
        else -> getString(R.string.review_card_source_chapter_stage)
    }
}
