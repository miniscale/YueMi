<template>
  <aside
    class="panel"
    :style="{ fontFamily, fontSize: `${fontSize}px`, '--review-letter-spacing': `${letterSpacing}em` }"
    aria-label="段评详情"
    @keydown.esc="$emit('close')"
  >
    <header class="panel-head">
      <div>
        <strong>段评</strong
        ><small v-if="page?.mode === 'native' && page.total != null"
          >共 {{ page.total }} 条</small
        >
      </div>
      <button type="button" aria-label="关闭段评" @click="$emit('close')">
        ×
      </button>
    </header>
    <nav v-if="page?.mode !== 'legacy'" class="filters" aria-label="段评分类">
      <button
        v-for="option in filters"
        :key="option.value"
        :aria-pressed="filter === option.value"
        :class="{ active: filter === option.value }"
        @click="selectFilter(option.value)"
      >
        {{ option.label }}
      </button>
    </nav>
    <div
      ref="itemsElement"
      class="items"
      @scroll.passive="loadNearBottom"
      @load.capture="loadNearBottom"
      :class="{ 'legacy-items': page?.mode === 'legacy' && !error }"
      :aria-busy="loading"
    >
      <section
        v-if="page?.mode === 'native' && page.quote"
        class="quote"
        :class="{ expandable: quoteOverflowing }"
        aria-label="原文"
        @click="toggleQuote"
      >
        <p
          id="review-quote"
          ref="quoteElement"
          :class="{ expanded: quoteExpanded }"
        >
          {{ page.quote }}
        </p>
        <button
          v-if="quoteOverflowing"
          type="button"
          :aria-expanded="quoteExpanded"
          aria-controls="review-quote"
          @click.stop="toggleQuote"
        >
          {{ quoteExpanded ? '收起' : '展开全部' }}
        </button>
      </section>
      <div v-if="loading && !page" class="empty loading-state" role="status">
        <span class="loading-spinner" aria-hidden="true" />正在加载段评…
      </div>
      <div v-if="error" class="empty" role="alert">
        {{ error }}<button @click="loadPage(failedPage)">重试</button
        ><button v-if="sessionId" @click="reset">重新加载段评</button>
      </div>
      <iframe
        v-if="page?.mode === 'legacy' && !error"
        class="legacy-review"
        :src="legacyUrl(page)"
        :srcdoc="legacyHtml(page)"
        sandbox="allow-scripts"
        referrerpolicy="no-referrer"
        title="段评详情"
      />
      <template v-if="page?.mode === 'native'">
        <div v-if="!page.items.length" class="empty">暂无段评</div>
        <ParagraphReviewItem
          v-for="item in page.items"
          :key="item.id"
          :item="item"
          :book-url="bookUrl"
          :replies-expanded="Boolean(replies[item.id]?.expanded)"
          @toggle-replies="toggleReplies(item)"
        >
          <div v-if="visibleReplies(item).length" class="replies">
            <ParagraphReviewItem
              v-for="reply in visibleReplies(item)"
              :key="reply.id"
              :item="reply"
              :book-url="bookUrl"
              is-reply
            />
          </div>
          <button
            v-if="
              item.replyCount > 0 ||
              (item.replies?.length || 0) > 0 ||
              replies[item.id]?.expanded
            "
            class="more reply-toggle"
            :disabled="replies[item.id]?.loading"
            :aria-busy="Boolean(replies[item.id]?.loading)"
            :aria-expanded="Boolean(replies[item.id]?.expanded)"
            @click.stop="toggleReplies(item)"
          >
            <span
              v-if="replies[item.id]?.loading"
              class="loading-spinner"
              aria-hidden="true"
            />
            {{
              replies[item.id]?.loading
                ? '正在加载回复…'
                : replies[item.id]?.expanded
                  ? '收起回复'
                  : `展开 ${remainingReplies(item)} 条回复`
            }}
            <span v-if="!replies[item.id]?.loading" class="reply-chevron" aria-hidden="true" />
          </button>
          <p
            v-if="replies[item.id]?.expanded && replies[item.id]?.error"
            class="reply-error"
            role="alert"
          >
            {{ replies[item.id].error
            }}<button @click.stop="loadReplies(item)">重试</button
            ><button @click.stop="reset">重新加载段评</button>
          </p>
          <button
            v-else-if="
              replies[item.id]?.expanded &&
              replies[item.id]?.hasMore &&
              replies[item.id]?.page >= 0
            "
            :data-reply-root="item.id"
            class="more"
            :disabled="replies[item.id].loading"
            :aria-busy="replies[item.id].loading"
            @click.stop="loadReplies(item)"
          >
            <span
              v-if="replies[item.id].loading"
              class="loading-spinner"
              aria-hidden="true"
            />
            {{ replies[item.id].loading ? '加载中…' : '加载更多回复' }}
          </button>
          <p
            v-else-if="replies[item.id]?.expanded && !replies[item.id]?.loading"
            class="end reply-end"
            role="status"
          >
            已经到底了
          </p>
        </ParagraphReviewItem>
        <p
          v-if="page.items.length && !page.hasMore && !loading && !error"
          class="end"
          role="status"
        >
          已经到底了
        </p>
        <button
          v-if="page?.mode === 'native' && page.hasMore && !error"
          class="more"
          :disabled="loading"
          :aria-busy="loading"
          @click="loadPage(page.page + 1)"
        >
          <span v-if="loading" class="loading-spinner" aria-hidden="true" />{{
            loading ? '加载中…' : '加载更多'
          }}
        </button>
      </template>
    </div>
  </aside>
</template>
<script setup lang="ts">
import { ref, reactive, watch, nextTick, onMounted, onBeforeUnmount } from 'vue'
import API from '@api'
import { safeMediaUrl } from '@/utils/paragraphReview.js'
import type {
  LegacyReviewPage,
  ReviewItem,
  ReviewPage,
  ParagraphReviewResult,
} from '@/types/paragraphReview'
import ParagraphReviewItem from './ParagraphReviewItem.vue'
const props = withDefaults(
  defineProps<{
    bookUrl: string
    chapterIndex: number
    paragraphId: string
    fontFamily?: string
    fontSize?: number
    letterSpacing?: number
  }>(),
  { fontSize: 16, letterSpacing: 0 },
)
defineEmits<{ close: [] }>()
const filters = [
  { value: 'all', label: '全部' },
  { value: 'image', label: '图片' },
  { value: 'audio', label: '语音' },
]
const filter = ref('all')
const page = ref<ParagraphReviewResult | null>(null)
function legacyUrl(result: LegacyReviewPage) {
  return safeMediaUrl(result.legacy.url) || undefined
}
function legacyHtml(result: LegacyReviewPage) {
  if (result.legacy.html == null) return undefined
  const document = new DOMParser().parseFromString(
    result.legacy.html,
    'text/html',
  )
  document.querySelectorAll('base').forEach(node => node.remove())
  const baseUrl = safeMediaUrl(result.legacy.baseUrl)
  if (baseUrl) {
    const base = document.createElement('base')
    base.href = baseUrl
    document.head.prepend(base)
  }
  return '<!doctype html>\n' + document.documentElement.outerHTML
}
const itemsElement = ref<HTMLElement>()
const quoteElement = ref<HTMLElement>()
const quoteExpanded = ref(false)
const quoteOverflowing = ref(false)
function measureQuote() {
  if (disposed || quoteExpanded.value) return
  const element = quoteElement.value
  quoteOverflowing.value = Boolean(
    element && element.scrollHeight > element.clientHeight + 1,
  )
}
function toggleQuote() {
  if (quoteOverflowing.value) quoteExpanded.value = !quoteExpanded.value
}
let resizeObserver: ResizeObserver | undefined
const loading = ref(false)
const error = ref('')
const failedPage = ref(0)
interface ReplyState {
  items: ReviewItem[]
  expanded: boolean
  page: number
  hasMore: boolean
  loading: boolean
  error: string
  seen: Set<string>
}
const replies = reactive<Record<string, ReplyState>>({})
const seen = new Set<string>()
const sessionId = ref('')
let generation = 0
let disposed = false
const identity = () => ({
  bookUrl: props.bookUrl,
  chapterIndex: props.chapterIndex,
  paragraphId: props.paragraphId,
})
const uniqueItems = (first: ReviewItem[], second: ReviewItem[]) => {
  const ids = new Set(first.map(item => item.id))
  return [
    ...first,
    ...second.filter(item => {
      if (ids.has(item.id)) return false
      ids.add(item.id)
      return true
    }),
  ]
}
function reset() {
  generation++
  page.value = null
  quoteExpanded.value = false
  quoteOverflowing.value = false
  error.value = ''
  loading.value = false
  seen.clear()
  Object.keys(replies).forEach(key => delete replies[key])
  sessionId.value = ''
  void loadPage(0)
}
async function loadPage(index: number) {
  if (loading.value) return
  const current = generation
  loading.value = true
  error.value = ''
  failedPage.value = index
  try {
    const { data } = await API.getParagraphReviews({
      ...identity(),
      page: index,
      filter: filter.value,
      sessionId: sessionId.value || undefined,
    })
    if (disposed || generation !== current) return
    if (!data.isSuccess) throw Error(data.errorMsg || '段评加载失败')
    const result = data.data
    sessionId.value = result.sessionId
    if (result.mode === 'legacy') {
      if (index !== 0) throw Error('旧版段评不支持分页')
      if (!result.legacy.html && !legacyUrl(result))
        throw Error('书源未返回可用的段评页面')
      page.value = result
      return
    }
    const previousPage =
      index > 0 && page.value?.mode === 'native' ? page.value : undefined
    const nativePage: ReviewPage = {
      ...result,
      quote: result.quote || previousPage?.quote || '',
      total: result.total ?? previousPage?.total,
      imageCount: result.imageCount ?? previousPage?.imageCount,
      audioCount: result.audioCount ?? previousPage?.audioCount,
    }
    const previous = previousPage?.items || []
    const merged = uniqueItems(previous, nativePage.items)
    const repeated = Boolean(nativePage.pageKey && seen.has(nativePage.pageKey))
    // 筛选后为空的分页可凭新的服务端指纹继续推进；仅含重复条目的分页则不能。
    const progressed = nativePage.items.length
      ? merged.length > previous.length
      : Boolean(nativePage.pageKey)
    const total =
      filter.value === 'image'
        ? (nativePage.imageCount ?? nativePage.total)
        : filter.value === 'audio'
          ? (nativePage.audioCount ?? nativePage.total)
          : nativePage.total
    const exhausted = total != null && total >= 0 && merged.length >= total
    page.value = {
      ...nativePage,
      items: merged,
      hasMore: nativePage.hasMore && !repeated && progressed && !exhausted,
    }
    if (nativePage.pageKey) seen.add(nativePage.pageKey)
  } catch (e) {
    if (!disposed && generation === current)
      error.value = e instanceof Error ? e.message : '段评加载失败'
  } finally {
    if (!disposed && generation === current) {
      loading.value = false
      await nextTick()
      loadNearBottom()
    }
  }
}
function selectFilter(value: string) {
  if (filter.value === value) return
  filter.value = value
  reset()
}
function visibleReplies(item: ReviewItem) {
  const state = replies[item.id]
  return state?.expanded ? uniqueItems(item.replies || [], state.items) : []
}
function remainingReplies(item: ReviewItem) {
  return Math.max(
    item.replyCount,
    uniqueItems(item.replies || [], replies[item.id]?.items || []).length,
  )
}
async function toggleReplies(item: ReviewItem) {
  let state = replies[item.id]
  if (state?.loading) return
  if (!state)
    state = replies[item.id] = {
      items: [],
      expanded: false,
      page: -1,
      hasMore: true,
      loading: false,
      error: '',
      seen: new Set(),
    }
  state.expanded = !state.expanded
  if (state.expanded && state.page < 0 && !state.loading) {
    const inlineReplies = uniqueItems([], item.replies || [])
    if (inlineReplies.length >= item.replyCount) state.hasMore = false
    else await loadReplies(item)
  }
}
async function loadReplies(item: ReviewItem) {
  const state = replies[item.id]
  if (!state || state.loading || !state.hasMore) return
  const current = generation
  state.loading = true
  state.error = ''
  try {
    const { data } = await API.getParagraphReviews({
      ...identity(),
      page: state.page + 1,
      filter: filter.value,
      rootId: item.id,
      sessionId: sessionId.value,
    })
    if (disposed || generation !== current) return
    if (!data.isSuccess) throw Error(data.errorMsg || '回复加载失败')
    const result = data.data
    if (result.mode !== 'native') throw Error('段评会话已变化，请重新打开段评')
    const repeated = Boolean(result.pageKey && state.seen.has(result.pageKey))
    const previous = uniqueItems(item.replies || [], state.items)
    const merged = uniqueItems(previous, result.items)
    const progressed = result.items.length
      ? state.page < 0 || merged.length > previous.length
      : Boolean(result.pageKey)
    state.items = uniqueItems(state.items, result.items)
    state.page = result.page
    const total = result.total ?? item.replyCount
    state.hasMore =
      !repeated &&
      progressed &&
      result.hasMore &&
      !(total != null && total >= 0 && merged.length >= total)
    if (result.pageKey) state.seen.add(result.pageKey)
  } catch (e) {
    if (!disposed && generation === current)
      state.error = e instanceof Error ? e.message : '回复加载失败'
  } finally {
    if (!disposed && generation === current) {
      state.loading = false
      await nextTick()
      loadNearBottom()
    }
  }
}
function loadNearBottom() {
  const element = itemsElement.value
  if (
    disposed ||
    page.value?.mode !== 'native' ||
    !element ||
    !element.clientHeight
  )
    return
  const bounds = element.getBoundingClientRect()
  for (const footer of element.querySelectorAll<HTMLElement>(
    '[data-reply-root]',
  )) {
    const id = footer.dataset.replyRoot!
    const state = replies[id]
    if (!state?.expanded || state.loading || state.error || !state.hasMore)
      continue
    const rect = footer.getBoundingClientRect()
    if (rect.top <= bounds.bottom + 80 && rect.bottom >= bounds.top) {
      const item = page.value.items.find(item => item.id === id)
      if (item) void loadReplies(item)
    }
  }
  if (
    !loading.value &&
    !error.value &&
    page.value.hasMore &&
    element.scrollHeight - element.scrollTop - element.clientHeight <= 80
  )
    void loadPage(page.value.page + 1)
}
watch(
  () => [
    props.fontFamily,
    props.fontSize,
    quoteExpanded.value,
    page.value?.mode === 'native' ? page.value.quote : '',
  ],
  async () => {
    await nextTick()
    measureQuote()
    loadNearBottom()
  },
)
watch(
  quoteElement,
  (element, previous) => {
    if (previous) resizeObserver?.unobserve(previous)
    if (element) resizeObserver?.observe(element)
    measureQuote()
  },
  { flush: 'post' },
)
onMounted(() => {
  if (typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => {
      measureQuote()
      loadNearBottom()
    })
    if (itemsElement.value) resizeObserver.observe(itemsElement.value)
    if (quoteElement.value) resizeObserver.observe(quoteElement.value)
  }
  void document.fonts?.ready.then(measureQuote)
})
watch(() => [props.bookUrl, props.chapterIndex, props.paragraphId], reset, {
  immediate: true,
})
onBeforeUnmount(() => {
  disposed = true
  generation++
  resizeObserver?.disconnect()
})
</script>
<style scoped>
.panel {
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--el-bg-color);
  color: var(--el-text-color-primary);
  border-left: 1px solid var(--el-border-color);
  box-shadow: 0 0 18px #0002;
}
.panel-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 16px;
  border-bottom: 1px solid var(--el-border-color);
  flex-shrink: 0;
}
.panel-head div {
  display: flex;
  align-items: baseline;
  gap: 10px;
}
.panel-head small {
  color: var(--el-text-color-regular);
}
button {
  cursor: pointer;
  font: inherit;
  min-height: 40px;
}
.panel-head button {
  border: 0;
  background: transparent;
  font-size: 24px;
  color: inherit;
  min-width: 40px;
}
.filters {
  display: flex;
  gap: 8px;
  padding: 8px 16px;
  flex-shrink: 0;
}
.filters button,
.more {
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  padding: 6px 12px;
  background: transparent;
  color: inherit;
}
.filters .active {
  color: var(--el-color-primary-dark-2);
  border-color: var(--el-color-primary-dark-2);
}
.quote {
  padding: 10px 12px;
  margin: 8px 0;
  background: var(--el-fill-color-light);
  border-radius: 8px;
  line-height: 1.55;
  overflow-wrap: anywhere;
}
.quote p {
  white-space: pre-wrap;
  margin: 0;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
}
.quote p.expanded {
  display: block;
  -webkit-line-clamp: unset;
}
.quote button {
  border: 0;
  padding: 4px 0;
  background: transparent;
  color: var(--el-color-primary-dark-2);
}
.end {
  text-align: center;
  padding: 16px 0;
  font-size: 13px;
  color: var(--el-text-color-regular);
}
.items {
  flex: 1;
  min-height: 0;
  overflow: auto;
  scrollbar-gutter: stable;
  padding: 0 max(16px, env(safe-area-inset-right)) max(18px, env(safe-area-inset-bottom)) max(16px, env(safe-area-inset-left));
  overscroll-behavior: contain;
}
.legacy-items {
  padding: 0;
  overflow: hidden;
  display: flex;
}
.legacy-review {
  flex: 1;
  width: 100%;
  height: 100%;
  min-height: 0;
  border: 0;
}
.empty {
  text-align: center;
  padding: 28px 0;
  color: var(--el-text-color-regular);
  overflow-wrap: anywhere;
}
.loading-state {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
}
.empty button,
.reply-error button {
  border: 1px solid var(--el-border-color);
  border-radius: 8px;
  padding: 6px 14px;
  background: var(--el-fill-color-light);
  color: inherit;
}
.empty button {
  display: block;
  margin: 12px auto 0;
}
.reply-error button {
  margin: 8px 6px 0 0;
}
.replies {
  border-left: 2px solid var(--el-border-color);
  margin-left: 12px;
}
.reply-error {
  font-size: 13px;
  overflow-wrap: anywhere;
}
.more {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  margin: 8px auto;
  transition:
    background-color 0.18s,
    border-color 0.18s;
}
.reply-toggle {
  min-height: 32px;
  max-width: calc(100% - 42px);
  padding: 4px 6px;
  margin: 8px 0 0 42px;
  border: 0;
  font-size: 14px;
  line-height: 1.5;
  letter-spacing: normal;
  color: var(--el-color-primary-dark-2);
}
.reply-chevron {
  width: 6px;
  height: 6px;
  flex-shrink: 0;
  border-right: 1.5px solid currentColor;
  border-bottom: 1.5px solid currentColor;
  transform: rotate(45deg);
}
.reply-toggle[aria-expanded='true'] .reply-chevron {
  transform: rotate(225deg);
}
.more:hover:not(:disabled),
.filters button:hover {
  background: var(--el-fill-color-light);
}
.more[aria-busy='true'] {
  color: var(--el-text-color-regular);
  background: var(--el-fill-color-light);
  border-color: var(--el-border-color-light);
}
.loading-spinner {
  display: inline-block;
  width: 14px;
  height: 14px;
  flex-shrink: 0;
  border: 2px solid var(--el-border-color);
  border-top-color: currentColor;
  border-radius: 50%;
  animation: review-spin 0.8s linear infinite;
}
@keyframes review-spin {
  to {
    transform: rotate(360deg);
  }
}
@media (prefers-reduced-motion: reduce) {
  .loading-spinner {
    animation: none;
  }
}
.quote.expandable {
  cursor: pointer;
}
button:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 3px;
}
.reply-end {
  padding: 4px 0;
  margin: 8px 0;
}
.more:disabled {
  cursor: wait;
}
</style>
