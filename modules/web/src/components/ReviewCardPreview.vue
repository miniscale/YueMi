<script setup lang="ts">
import { computed, ref } from 'vue'
import type { ReviewCardSnapshot } from '@/utils/reviewCardSettings'
import { defaultCardColors, defaultTextColors, defaultDividerColors } from '@/utils/reviewCardColors'
import { previewContentSpacing, previewCard, previewText, previewTypography, previewDetails, previewDivider, previewColor } from '@/utils/reviewCardPreview'

const props = defineProps<{ snapshot: ReviewCardSnapshot; expanded: boolean; kind: string }>()
const emit = defineEmits<{ 'update:expanded': [value: boolean]; 'update:kind': [value: string] }>()
const kind = computed({ get: () => props.kind, set: (value: string) => emit('update:kind', value) })
const types = [ ['godReview', '神评'], ['authorReview', '作者评'], ['authorSay', '作家说'], ['chapterSay', '本章说'] ]
const mode = ref<'day' | 'night'>('day')
const card = computed(() => {
  const value = previewCard(props.snapshot, kind.value, mode.value)
  return { ...value, style: { backgroundColor: previewColor(defaultCardColors(kind.value), mode.value)!, ...value.style } }
})
const template = computed(() => props.snapshot.template)
const dividerStyle = computed(() => ({ backgroundColor: previewColor(defaultDividerColors(template.value.cardBackground?.chapterSay), mode.value)!, ...previewDivider(template.value.divider, mode.value) }))
const typography = (key: string) => ({ color: previewColor(defaultTextColors(key), mode.value), ...previewTypography(props.snapshot.typography.items[key], template.value.textColors?.[key], mode.value) })
const contentGap = (keys: string[]) => {
  const values = keys.map(key => previewContentSpacing(template.value.contentSpacing?.[key], props.snapshot.typography.items[key]?.paragraphSpacingDp))
  return { paddingTop: `${Math.max(0, ...values.map(value => parseFloat(value.paddingTop)))}px`, paddingBottom: `${Math.max(0, ...values.map(value => parseFloat(value.paddingBottom)))}px` }
}
// 以下作者、群组和评论文本只用于浏览器样例，不是从手机读取的真实评论数据。
const groupParts = [{ text: '山海书友群', key: 'authorSay.groupName' }, { text: '（交流剧情）', key: 'authorSay.groupTips' }]
const values = { authorName: '示例作者', totalCount: '128', replyCount: '12', number: '123456789' }
const label = computed(() => kind.value === 'godReview' ? template.value.godReviewTitle : template.value.authorReviewTitle)
const reviews = [
  { name: '山间读者', text: ['读到这里，才明白前面那个伏笔的用意。', '慢慢读，故事里的细节总会有回响。'], time: '昨天 20:30', likes: '24' },
  { name: '晚风', text: ['这一段写得很有画面感，期待接下来的故事。'], time: '', likes: '8' },
]
// 有时间和无时间时分别选用模板；自定义模板再拆成带各自排版键的文本片段。
function details(time: string, likes: string) {
  return previewDetails(time ? template.value.reviewDetails : template.value.reviewDetailsNoTime, time, likes)
}
// 默认模板的两段可直接分别渲染；其他模板必须走片段渲染，才能支持用户改写顺序与文案。
function defaultDetails(time: string) {
  return time ? template.value.reviewDetails === '${time} · 赞 ${agreeAmount}' : template.value.reviewDetailsNoTime === '赞 ${agreeAmount}'
}
</script>

<template>
  <aside class="card-preview" :class="{ 'is-collapsed': !expanded }" aria-labelledby="preview-title">
    <header class="preview-header">
      <h2 id="preview-title">实时预览</h2>
      <button type="button" class="preview-toggle" :aria-expanded="expanded" aria-controls="preview-content" @click="emit('update:expanded', !expanded)">{{ expanded ? '收起预览' : '展开预览' }}</button>
    </header>
    <div v-if="expanded" id="preview-content" class="preview-content" tabindex="0" aria-label="卡片预览内容，可滚动">
      <label class="preview-select">卡片类型
        <select v-model="kind" aria-label="预览卡片类型"><option v-for="type in types" :key="type[0]" :value="type[0]">{{ type[1] }}</option></select>
      </label>
      <label class="preview-select preview-mode">预览模式
        <select v-model="mode" aria-label="预览日夜模式"><option value="day">日间</option><option value="night">夜间</option></select>
      </label>
      <p class="preview-note">示例数据 · 跟随未保存的编辑即时更新</p>
      <div class="preview-scroll" :class="`mode-${mode}`" tabindex="0" aria-label="卡片预览内容，可滚动">
        <p v-if="!card.visible" class="preview-hidden" role="status">此类型已隐藏。勾选「显示此类卡片」后可预览。</p>
        <article v-else class="sample-card" :class="kind" :style="card.style">
          <div v-if="kind === 'godReview' || kind === 'authorReview'" class="review-row">
            <strong class="review-label" :style="typography(`${kind}.label`)">{{ label }}</strong>
            <p :style="typography(`${kind}.body`)">{{ kind === 'godReview' ? '原来答案一直藏在故事的开头。' : '谢谢大家的陪伴，每一条评论我都会认真看。' }}</p>
          </div>
          <template v-else-if="kind === 'authorSay'">
            <div class="ribbon-row"><span class="ribbon" :style="typography('authorSay.ribbonBadge')">作家说</span></div>
            <div class="avatar-row" :style="contentGap(['authorSay.title'])">
              <span v-if="card.showAvatar" class="sample-avatar" aria-hidden="true">作</span>
              <strong :style="typography('authorSay.title')">{{ previewText(template.authorSayTitle, values) }}</strong>
            </div>
            <div class="sample-body" :style="[contentGap(['authorSay.body']), { '--paragraph-gap': `${snapshot.typography.items['authorSay.body']?.paragraphSpacingDp ?? 0}px` }]"><p v-for="line in ['今天的更新送上，感谢大家一路相伴。', '下一章的故事，我们明天继续。']" :key="line" :style="typography('authorSay.body')">{{ line }}</p></div>
            <p :style="[typography('authorSay.groupIntro'), contentGap(['authorSay.groupIntro'])]">欢迎加入本作品书友群</p>
            <p :style="contentGap(groupParts.map(part => part.key))"><span :style="typography('authorSay.groupName')">山海书友群</span><span :style="typography('authorSay.groupTips')">（交流剧情）</span></p>
            <p class="sample-link" :style="[typography('authorSay.groupNumber'), contentGap(['authorSay.groupNumber'])]">{{ previewText(template.groupNumber, values) }}</p>
            <p :style="[typography('authorSay.reply'), contentGap(['authorSay.reply'])]">{{ previewText(template.replyCount, values) }}</p>
            <p :style="[typography('authorSay.footer'), contentGap(['authorSay.footer'])]">示例作者：愿每个故事都有人喜欢。</p>
          </template>
          <template v-else>
            <div class="detail-row" :style="contentGap(['chapterSay.title', 'chapterSay.totalCount'])">
              <strong :style="typography('chapterSay.title')">{{ previewText(template.chapterSayTitle, values) }}</strong>
              <span :style="typography('chapterSay.totalCount')">128条评论 ❯</span>
            </div>
            <template v-for="(review, index) in reviews" :key="review.name">
            <div v-if="index > 0" class="sample-divider" :style="dividerStyle" role="separator" aria-label="本章说评论分隔线"></div>
            <section class="sample-review">
              <div class="avatar-row" :style="contentGap(['chapterSay.userName'])">
                <span v-if="card.showAvatar" class="sample-avatar" aria-hidden="true">{{ review.name[0] }}</span>
                <strong :style="typography('chapterSay.userName')">{{ review.name }}</strong>
              </div>
              <div class="sample-body" :style="[contentGap(['chapterSay.body']), { '--paragraph-gap': `${snapshot.typography.items['chapterSay.body']?.paragraphSpacingDp ?? 0}px` }]"><p v-for="line in review.text" :key="line" :style="typography('chapterSay.body')">{{ line }}</p></div>
              <div v-if="defaultDetails(review.time)" class="detail-row" :style="contentGap(review.time ? ['chapterSay.time', 'chapterSay.likes'] : ['chapterSay.likes'])">
                <span :style="typography('chapterSay.time')">{{ review.time }}</span>
                <span :style="typography('chapterSay.likes')">赞 {{ review.likes }}</span>
              </div>
              <p v-else :style="contentGap(details(review.time, review.likes).filter(part => part.text.trim()).map(part => part.key))"><span v-for="(part, partIndex) in details(review.time, review.likes)" :key="partIndex" :style="typography(part.key)">{{ part.text }}</span></p>
            </section>
            </template>
          </template>
        </article>
      </div>
      <p class="preview-note">浏览器近似排版，最终效果以手机阅读页为准。预览不代表手机已保存，请查看保存状态。</p>
    </div>
  </aside>
</template>

<style scoped>
.card-preview { position: fixed; z-index: 100; right: 24px; top: 24px; width: 360px; max-width: calc(100vw - 32px); max-height: calc(100vh - 48px); display: flex; flex-direction: column; border: 1px solid var(--el-border-color); border-radius: 12px; background: var(--el-bg-color, white); color: var(--el-text-color-primary); box-shadow: var(--el-box-shadow-light); }
.preview-header { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding: 12px 16px; flex-shrink: 0; }
.preview-header h2 { font-size: 16px; line-height: 1.5; margin: 0; white-space: nowrap; }
.preview-toggle { border: 0; background: transparent; color: inherit; font: inherit; font-size: 14px; cursor: pointer; padding: 8px; min-height: 40px; white-space: nowrap; }
.preview-toggle:hover { text-decoration: underline; }
.preview-toggle:focus-visible, select:focus-visible, .preview-scroll:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
.preview-content { padding: 0 16px 16px; display: flex; flex-direction: column; min-height: 0; overflow-y: auto; }
.preview-select { display: flex; align-items: center; gap: 12px; font-size: 14px; flex-shrink: 0; }
.preview-select select { flex: 1; min-width: 0; font: inherit; padding: 8px; border: 1px solid var(--el-border-color); border-radius: 4px; background: var(--el-bg-color); color: inherit; min-height: 40px; }
.preview-note { font-size: 13px; line-height: 1.6; margin: 8px 0; flex-shrink: 0; }
.preview-note:last-child { margin-bottom: 0; }
.preview-scroll { min-height: 96px; flex-shrink: 0; padding: 2px; color: var(--sample-text); }
.preview-mode { margin-top: 8px; }
.mode-day { --sample-bg: #e6ecda; --sample-text: #333333; --sample-detail: #666666; --sample-border: #d4d9c9; --sample-accent: #536d35; --sample-chip: #d7dfc6; background: #f7f8f3; }
.mode-night { --sample-bg: #2c2c2e; --sample-text: #ffffff; --sample-detail: #aaaaaa; --sample-border: #414142; --sample-accent: #b7cc9a; --sample-chip: #454549; background: #1c1c1e; }
.sample-card { box-sizing: border-box; background: var(--sample-bg); color: var(--sample-text); min-width: 0; overflow-wrap: anywhere; white-space: pre-wrap; }
.sample-link, .sample-card .detail-row > span { color: var(--sample-detail); }
.sample-card .sample-link { color: var(--sample-accent); }
.sample-card p { margin: 0; }
.authorSay p, .chapterSay p, .authorSay strong, .chapterSay strong, .chapterSay .detail-row > span { margin-bottom: 0 !important; }
.authorSay > :last-child, .sample-review:last-child > :last-child { padding-bottom: 0 !important; }
.sample-body > p:not(:last-child) { padding-bottom: var(--paragraph-gap); }
.sample-card strong { font-weight: 600; }
.sample-card > p:last-child, .sample-review:last-child > p:last-child { margin-bottom: 0 !important; }
.sample-review { margin: 0; padding: 0; }
.sample-divider { flex-shrink: 0; background: var(--sample-border); }
.detail-row, .avatar-row, .review-row { display: flex; align-items: flex-start; gap: var(--card-gap); }
.detail-row { justify-content: space-between; }
.detail-row > *, .avatar-row > strong, .review-row > p { min-width: 0; }
.avatar-row { align-items: center; gap: var(--avatar-gap); }
.sample-avatar { display: grid; place-items: center; flex-shrink: 0; width: var(--avatar-size); height: var(--avatar-size); border-radius: var(--avatar-corner); overflow: hidden; font-size: min(1em, calc(var(--avatar-size) * 0.6)); line-height: 1; background: var(--sample-chip); }
.review-label { padding: 0 var(--badge-inset); border-radius: var(--badge-inset); background: #4caf50; flex-shrink: 0; max-width: 100%; }
.authorReview .review-label { background: #869efe; }
.ribbon-row { display: flex; justify-content: flex-end; }
.ribbon { background: linear-gradient(110deg, #8babf5, #6885da); padding: 0 8px; }
.preview-hidden { font-size: 14px; line-height: 1.6; margin: 16px 0; }
.is-collapsed { top: auto; bottom: 16px; width: auto; }
@media (max-width: 1099px) {
  .card-preview { top: auto; bottom: 16px; right: 16px; width: 360px; max-height: min(44vh, 380px); }
  .is-collapsed { width: auto; }
}
@media (max-width: 480px) {
  .card-preview:not(.is-collapsed) { width: calc(100vw - 32px); }
  .preview-toggle, .preview-select select { min-height: 44px; }
}
</style>
