<script setup lang="ts">
import { computed } from 'vue'
import type { ReviewCardSnapshot } from '@/utils/reviewCardSettings'
import { previewCard, previewText, previewTypography, previewDetails, previewRowGap } from '@/utils/reviewCardPreview'

const props = defineProps<{ snapshot: ReviewCardSnapshot; expanded: boolean; kind: string }>()
const emit = defineEmits<{ 'update:expanded': [value: boolean]; 'update:kind': [value: string] }>()
const kind = computed({ get: () => props.kind, set: (value: string) => emit('update:kind', value) })
const types = [ ['godReview', '神评'], ['authorReview', '作者评'], ['authorSay', '作者说'], ['chapterSay', '段评'] ]
const card = computed(() => previewCard(props.snapshot, kind.value))
const template = computed(() => props.snapshot.template)
const typography = (key: string) => previewTypography(props.snapshot.typography.items[key])
const rowGap = (parts: { text: string; key: string }[]) => previewRowGap(props.snapshot.typography.items, parts)
const groupParts = [{ text: '山海书友群', key: 'authorSay.groupName' }, { text: '（交流剧情）', key: 'authorSay.groupTips' }]
const values = { authorName: '示例作者', totalCount: '128', replyCount: '12', number: '123456789' }
const label = computed(() => kind.value === 'godReview' ? template.value.godReviewTitle : template.value.authorReviewTitle)
const reviews = [
  { name: '山间读者', text: ['读到这里，才明白前面那个伏笔的用意。', '慢慢读，故事里的细节总会有回响。'], time: '昨天 20:30', likes: '24' },
  { name: '晚风', text: ['这一段写得很有画面感，期待接下来的故事。'], time: '', likes: '8' },
]
function details(time: string, likes: string) {
  return previewDetails(time ? template.value.reviewDetails : template.value.reviewDetailsNoTime, time, likes)
}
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
      <p class="preview-note">示例数据 · 跟随未保存的编辑即时更新</p>
      <div class="preview-scroll" tabindex="0" aria-label="卡片预览内容，可滚动">
        <p v-if="!card.visible" class="preview-hidden" role="status">此类型已隐藏。勾选「显示此类卡片」后可预览。</p>
        <article v-else class="sample-card" :class="kind" :style="card.style">
          <div v-if="kind === 'godReview' || kind === 'authorReview'" class="review-row">
            <strong class="review-label" :style="typography(`${kind}.label`)">{{ label }}</strong>
            <p :style="typography(`${kind}.body`)">{{ kind === 'godReview' ? '原来答案一直藏在故事的开头。' : '谢谢大家的陪伴，每一条评论我都会认真看。' }}</p>
          </div>
          <template v-else-if="kind === 'authorSay'">
            <div class="ribbon-row"><span class="ribbon" :style="typography('authorSay.ribbonBadge')">作家说</span></div>
            <div class="avatar-row">
              <span v-if="card.showAvatar" class="sample-avatar" aria-hidden="true">作</span>
              <strong :style="typography('authorSay.title')">{{ previewText(template.authorSayTitle, values) }}</strong>
            </div>
            <p v-for="line in ['今天的更新送上，感谢大家一路相伴。', '下一章的故事，我们明天继续。']" :key="line" :style="typography('authorSay.body')">{{ line }}</p>
            <p :style="typography('authorSay.groupIntro')">欢迎加入本作品书友群</p>
            <p :style="rowGap(groupParts)"><span :style="typography('authorSay.groupName')">山海书友群</span><span :style="typography('authorSay.groupTips')">（交流剧情）</span></p>
            <p class="sample-link" :style="typography('authorSay.groupNumber')">{{ previewText(template.groupNumber, values) }}</p>
            <p :style="typography('authorSay.reply')">{{ previewText(template.replyCount, values) }}</p>
            <p :style="typography('authorSay.footer')">示例作者：愿每个故事都有人喜欢。</p>
          </template>
          <template v-else>
            <div class="detail-row">
              <strong :style="typography('chapterSay.title')">{{ previewText(template.chapterSayTitle, values) }}</strong>
              <span :style="typography('chapterSay.totalCount')">128条评论 ❯</span>
            </div>
            <section v-for="(review, index) in reviews" :key="review.name" class="sample-review" :class="{ 'has-divider': index > 0 }">
              <div class="avatar-row">
                <span v-if="card.showAvatar" class="sample-avatar" aria-hidden="true">{{ review.name[0] }}</span>
                <strong :style="typography('chapterSay.userName')">{{ review.name }}</strong>
              </div>
              <p v-for="line in review.text" :key="line" :style="typography('chapterSay.body')">{{ line }}</p>
              <div v-if="defaultDetails(review.time)" class="detail-row">
                <span :style="typography('chapterSay.time')">{{ review.time }}</span>
                <span :style="typography('chapterSay.likes')">赞 {{ review.likes }}</span>
              </div>
              <p v-else :style="rowGap(details(review.time, review.likes))"><span v-for="(part, partIndex) in details(review.time, review.likes)" :key="partIndex" :style="typography(part.key)">{{ part.text }}</span></p>
            </section>
          </template>
        </article>
      </div>
      <p class="preview-note">浏览器近似排版，字体、配色及最终效果以手机阅读页为准。预览不会自动保存。</p>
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
.preview-scroll { min-height: 96px; flex-shrink: 0; padding: 2px; }
.sample-card { box-sizing: border-box; background: var(--el-fill-color-light); color: var(--el-text-color-primary); min-width: 0; overflow-wrap: anywhere; white-space: pre-wrap; }
.sample-card p { margin: 0; }
.sample-card strong { font-weight: 600; }
.sample-card > p:last-child, .sample-review:last-child > p:last-child { margin-bottom: 0 !important; }
.sample-review { margin: 0; padding: 0; }
.has-divider { border-top: 1px solid var(--el-border-color); }
.detail-row, .avatar-row, .review-row { display: flex; align-items: flex-start; gap: var(--card-gap); }
.detail-row { justify-content: space-between; }
.detail-row > *, .avatar-row > strong, .review-row > p { min-width: 0; }
.avatar-row { align-items: center; }
.sample-avatar { display: grid; place-items: center; flex-shrink: 0; width: var(--avatar-size); height: var(--avatar-size); border-radius: 50%; background: var(--el-fill-color-darker); }
.review-label { padding: 0 var(--badge-inset); border-radius: var(--badge-inset); background: var(--el-fill-color-darker); flex-shrink: 0; max-width: 100%; }
.ribbon-row { display: flex; justify-content: flex-end; }
.ribbon { background: var(--el-fill-color-darker); padding: 0 8px; }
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
