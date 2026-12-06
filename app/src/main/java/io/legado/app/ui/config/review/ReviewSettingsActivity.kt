package io.legado.app.ui.config.review

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import io.legado.app.lib.prefs.Preference
import io.legado.app.lib.prefs.PreferenceCategory
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.databinding.ActivityConfigBinding
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.lib.prefs.fragment.PreferenceFragment
import io.legado.app.ui.config.bubble.BubbleManageActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 阅读菜单与“我的 → 主题设置”共享的全局显示设置中心。 */
class ReviewSettingsActivity : BaseActivity<ActivityConfigBinding>() {
    override val binding by viewBinding(ActivityConfigBinding::inflate)

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.titleBar.setTitle(R.string.review_settings_title)
        if (savedInstanceState == null) supportFragmentManager.beginTransaction()
            .replace(R.id.configFrameLayout, CenterFragment()).commit()
    }

    class CenterFragment : PreferenceFragment() {
        private var refresh: kotlinx.coroutines.Job? = null
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            // 返回子页后整表刷新，不能把配置摘要更新播放成整页淡入淡出。
            listView.itemAnimator = null
        }

        override fun onResume() {
            super.onResume()
            refreshCenter()
        }

        override fun onPause() {
            refresh?.cancel()
            super.onPause()
        }

        private fun refreshCenter() {
            refresh?.cancel()
            refresh = lifecycleScope.launch {
                val entry = requireActivity().intent
                val (snapshot, bubbleName) = withContext(Dispatchers.IO) {
                    NativeReviewCardSettings.current() to io.legado.app.help.config.BubblePackageManager.currentEntry().config.name
                }
                val current = resolveReviewSettingsContext(entry.reviewSettingsIdentity())
                if (!isAdded) return@launch
                preferenceScreen.removeAll()
                addInfo(getString(R.string.review_nav_scope), getString(R.string.review_nav_scope_description))
                addLink(getString(R.string.review_nav_bubble), getString(R.string.review_nav_bubble_summary, bubbleName),
                    Intent(requireContext(), BubbleManageActivity::class.java).withReviewContext(entry))
                addLink(getString(R.string.review_nav_cards), getString(R.string.review_nav_cards_summary, snapshot.showTypes.size),
                    Intent(requireContext(), NativeReviewCardSettingsActivity::class.java).withReviewContext(entry))
                if (current == null) {
                    addInfo(getString(R.string.review_nav_source), getString(R.string.review_nav_context_missing))
                } else {
                    preferenceScreen.addPreference(PreferenceCategory(requireContext()).apply {
                        title = getString(R.string.review_nav_source)
                    }.also { category ->
                        category.addPreference(Preference(requireContext()).apply {
                            title = current.sourceName
                            summary = getString(R.string.review_nav_source_summary, current.bookName, current.chapterName) +
                                "\n" + listOf(getString(R.string.review_nav_god), getString(R.string.review_nav_author_review), getString(R.string.review_nav_author_say), getString(R.string.review_nav_chapter_say)).zip(current.providers).joinToString("\n") { (name, provider) ->
                                    "$name · " + when (provider) {
                                        "body" -> getString(R.string.review_nav_provider_body)
                                        "rule" -> getString(R.string.review_nav_provider_rule)
                                        else -> getString(R.string.review_nav_provider_invalid)
                                    }
                                }
                            isSelectable = false
                        })
                        category.addPreference(Preference(requireContext()).apply {
                            title = getString(R.string.review_nav_diagnostic)
                            summary = current.diagnostic ?: getString(R.string.review_nav_no_diagnostic)
                            isSelectable = false
                        })
                        category.addPreference(Preference(requireContext()).apply {
                            title = getString(R.string.review_nav_source_data)
                            isPersistent = false
                            setOnPreferenceClickListener {
                                // 页面保持显示期间书源可能已被删除，点击时重新校验。
                                lifecycleScope.launch {
                                    if (resolveReviewSettingsContext(entry.reviewSettingsIdentity()) != null) {
                                        startActivity(Intent(requireContext(), io.legado.app.ui.book.source.edit.BookSourceEditActivity::class.java)
                                            .withReviewContext(entry).putExtra("cardRules", true))
                                    } else refreshCenter()
                                }
                                true
                            }
                        })
                    })
                }
            }
        }

        private fun addInfo(label: String, description: String) {
            preferenceScreen.addPreference(Preference(requireContext()).apply {
                title = label; summary = description; isSelectable = false
            })
        }

        private fun addLink(label: String, description: String, destination: Intent) {
            preferenceScreen.addPreference(Preference(requireContext()).apply {
                title = label; summary = description; isPersistent = false; intent = destination
            })
        }
    }
}

/** 仅转发调用方明确携带的阅读定位；不补全全局阅读状态或复制其他 extras。 */
internal fun Intent.withReviewContext(entry: Intent): Intent = apply {
    listOf("sourceUrl", "bookUrl", "bookName", "chapterUrl", "chapterName").forEach { key ->
        entry.getStringExtra(key)?.let { putExtra(key, it) }
    }
    listOf("chapterIndex", "chapterCount").forEach { key ->
        if (entry.hasExtra(key)) putExtra(key, entry.getIntExtra(key, 0))
    }
}
