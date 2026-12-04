<template>
  <article ref="cardElement" class="review-card" :class="{ god: item.isGod, reply: isReply, expandable: contentOverflowing }" @click="toggleCard">
    <span v-if="item.isGod" class="god-label">神评</span>
    <header>
      <div class="avatar-wrap">
        <img v-if="safeMediaUrl(item.avatar)" :src="safeMediaUrl(item.avatar)" class="avatar" alt="头像" loading="lazy">
        <span v-else class="avatar fallback">{{ item.userName?.slice(0, 1) || '读' }}</span>
        <img v-if="safeMediaUrl(item.avatarFrame)" :src="safeMediaUrl(item.avatarFrame)" class="avatar-frame" alt="头像框" loading="lazy">
      </div>
      <div class="identity"><strong :title="item.userName">{{ item.userName }}</strong><div class="badges" :tabindex="item.badgeDetails?.length || item.badges.length ? 0 : undefined" aria-label="读者徽章">
        <template v-if="item.badgeDetails?.length">
          <el-tooltip v-for="(badge, index) in item.badgeDetails" :key="index" :disabled="!badge.description" effect="light" placement="top" :z-index="2201" :show-after="180" popper-class="paragraph-review-badge-tooltip" :popper-style="tooltipStyle" @before-show="syncTooltipTheme">
            <template #content><div class="badge-tip"><strong>{{ badge.name }}</strong><span>{{ badge.description }}</span></div></template>
            <span class="badge" :class="{ highlighted: badge.highlighted, 'image-badge': safeMediaUrl(badge.imageUrl) }" :tabindex="badge.description ? 0 : undefined">
              <img v-if="safeMediaUrl(badge.imageUrl)" :src="safeMediaUrl(badge.imageUrl)" :alt="badge.name" loading="lazy"><template v-else>{{ badge.name }}</template>
            </span>
          </el-tooltip>
        </template>
        <span v-else v-for="(badge, index) in item.badges" :key="index" class="badge">{{ badge }}</span>
      </div></div>
    </header>
    <div class="review-body">
      <p v-if="item.content || (item.replyToName && !(item.replyToId && item.userId && item.replyToId === item.userId))" ref="contentElement" class="review-content" :class="{ expanded: contentExpanded }"><span v-if="item.replyToName && !(item.replyToId && item.userId && item.replyToId === item.userId)" class="reply-target">回复 {{ item.replyToName }}：</span>{{ item.content }}</p>
      <button v-if="contentOverflowing" type="button" class="content-toggle" :aria-expanded="contentExpanded" @click.stop="contentExpanded = !contentExpanded">{{ contentExpanded ? '收起评论' : '展开全文' }}</button>
      <button v-if="safeMediaUrl(item.imageUrl)" type="button" class="image-preview" aria-label="查看评论图片" @click.stop="previewVisible = true"><img class="review-image" :src="safeMediaUrl(item.imageUrl)" alt="评论图片" loading="lazy"></button>
      <el-image-viewer v-if="previewVisible" :url-list="[safeMediaUrl(item.imageUrl)]" :z-index="2200" teleported hide-on-click-modal @close="previewVisible = false" @click.stop @keydown.stop />
      <audio v-if="safeMediaUrl(item.audioUrl)" controls preload="none" :src="safeMediaUrl(item.audioUrl)" :aria-label="`语音 ${item.audioSeconds} 秒`" @click.stop />
      <span v-if="item.authorLiked" class="author-liked">{{ item.authorName || '作者' }} 赞过</span>
      <footer><span>{{ [item.floor != null ? `${item.floor}楼` : '', item.createdAt, item.location].filter(Boolean).join(' · ') }}</span><span :aria-label="`${item.likes} 赞`">♡ {{ item.likes }}</span></footer>
    </div>
    <slot />
  </article>
</template>
<script setup lang="ts">
import { ref, watch, nextTick, onMounted, onBeforeUnmount } from 'vue'
import type { ReviewItem } from '@/types/paragraphReview'
import { safeMediaUrl } from '@/utils/paragraphReview.js'
const props = defineProps<{ item: ReviewItem; isReply?: boolean }>()
const cardElement = ref<HTMLElement>()
const contentElement = ref<HTMLElement>()
const contentExpanded = ref(false)
const contentOverflowing = ref(false)
const previewVisible = ref(false)
const tooltipStyle = ref<Record<string, string>>({})
let observer: ResizeObserver | undefined
let disposed = false
function measureContent() {
  if (disposed || contentExpanded.value) return
  const element = contentElement.value
  contentOverflowing.value = Boolean(element && element.scrollHeight > element.clientHeight + 1)
}
function toggleCard(event: MouseEvent) {
  const target = event.target as HTMLElement
  // 嵌套回复和媒体控件有自己的交互，不能顺带折叠父评论。
  if (target.closest('.review-card') !== event.currentTarget || target.closest('button, a, audio, video, input, select, textarea, .badge, .badges, [role="button"]')) return
  if (contentOverflowing.value) contentExpanded.value = !contentExpanded.value
}
function syncTooltipTheme() {
  if (!cardElement.value) return
  const style = getComputedStyle(cardElement.value)
  // Tooltip 传送到 body 后仍需使用阅读面板的局部主题。
  tooltipStyle.value = Object.fromEntries(['--el-bg-color-overlay', '--el-text-color-primary', '--el-border-color-light'].map(name => [name, style.getPropertyValue(name)]))
}
watch(contentElement, (element, previous) => {
  if (previous) observer?.unobserve(previous)
  if (element) observer?.observe(element)
  measureContent()
}, { flush: 'post' })
watch(() => [props.item.id, props.item.content, props.item.replyToName], async () => {
  contentExpanded.value = false
  previewVisible.value = false
  await nextTick()
  measureContent()
})
watch(contentExpanded, async () => { await nextTick(); measureContent() })
onMounted(() => {
  if (typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(measureContent)
    if (contentElement.value) observer.observe(contentElement.value)
  }
  measureContent()
  void document.fonts?.ready.then(measureContent)
})
onBeforeUnmount(() => { disposed = true; observer?.disconnect() })
</script>
<style scoped>
.review-card { position:relative; border:1px solid var(--el-border-color); border-radius:12px; padding:14px; margin:12px 0; background:var(--el-bg-color); color:var(--el-text-color-primary); }
.review-card.god { border-color:var(--el-color-warning); }
.expandable { cursor:pointer; }
header { display:flex; align-items:center; gap:10px; padding-right:36px; }
.avatar-wrap { width:38px; height:38px; position:relative; flex-shrink:0; }
.avatar { width:100%; height:100%; border-radius:50%; object-fit:cover; }
.avatar-frame { position:absolute; width:120%; height:120%; left:-10%; top:-10%; object-fit:contain; pointer-events:none; }
.fallback { display:grid; place-items:center; background:var(--el-fill-color); }
.identity { min-width:0; flex:1; display:flex; align-items:center; gap:8px; font-size:.875em; }
.identity strong { min-width:0; max-width:65%; overflow:hidden; white-space:nowrap; text-overflow:ellipsis; }
.badges { min-width:0; display:flex; align-items:center; gap:4px; overflow-x:auto; }
.badge { flex-shrink:0; white-space:nowrap; font-size:max(12px, .8em); border:1px solid var(--el-border-color); border-radius:4px; padding:1px 4px; cursor:help; }
.badge.image-badge { border:0; padding:0; border-radius:0; }
.badge img { height:18px; max-width:150px; object-fit:contain; vertical-align:middle; }
.badge-tip { display:flex; flex-direction:column; gap:6px; max-width:240px; padding:4px; line-height:1.6; overflow-wrap:anywhere; white-space:pre-wrap; }
.badge-tip span { font-size:13px; }
:global(.paragraph-review-badge-tooltip) { border-radius:10px; box-shadow:var(--el-box-shadow-light); }
.highlighted, .author-liked { color:var(--el-text-color-regular); }
.god-label { position:absolute; right:12px; top:12px; font-size:12px; color:var(--el-text-color-regular); }
.review-body { padding-left:48px; }
p { white-space:pre-wrap; overflow-wrap:anywhere; margin:10px 0; line-height:1.6; font-size:1em; }
.review-content { display:-webkit-box; -webkit-box-orient:vertical; -webkit-line-clamp:4; overflow:hidden; }
.review-content.expanded { display:block; -webkit-line-clamp:unset; }
.content-toggle { display:block; border:0; padding:4px 0; min-height:36px; background:transparent; color:var(--el-color-primary-dark-2); font:inherit; cursor:pointer; }
.reply-target { color:var(--el-color-primary-dark-2); }
.image-preview { display:block; max-width:100%; border:0; padding:0; background:transparent; cursor:zoom-in; }
.review-image { display:block; max-width:100%; max-height:320px; border-radius:8px; object-fit:contain; }
.content-toggle:focus-visible,.image-preview:focus-visible,.badge:focus-visible { outline:2px solid var(--el-color-primary); outline-offset:3px; }
audio { width:100%; margin:8px 0; }
.author-liked { display:inline-block; border:1px solid; border-radius:5px; font-size:12px; padding:2px 6px; margin:6px 0; }
footer { display:flex; justify-content:space-between; gap:8px; font-size:max(12px, .8em); color:var(--el-text-color-regular); margin-top:10px; }
footer span:first-child { min-width:0; overflow-wrap:anywhere; }
footer span:last-child { white-space:nowrap; }
.reply { border:0; border-radius:0; background:transparent; margin:0; padding:10px 0 0 36px; }
.reply .review-body { padding-left:0; }
</style>
