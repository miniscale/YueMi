<template>
  <article class="review-card" :class="{ god: item.isGod, reply: isReply }">
    <span v-if="item.isGod" class="god-label">神评</span>
    <header>
      <div class="avatar-wrap">
        <img v-if="safeMediaUrl(item.avatar)" :src="safeMediaUrl(item.avatar)" class="avatar" alt="头像" loading="lazy">
        <span v-else class="avatar fallback">{{ item.userName?.slice(0, 1) || '读' }}</span>
        <img v-if="safeMediaUrl(item.avatarFrame)" :src="safeMediaUrl(item.avatarFrame)" class="avatar-frame" alt="头像框" loading="lazy">
      </div>
      <div class="identity"><strong :title="item.userName">{{ item.userName }}</strong><div class="badges" :tabindex="item.badgeDetails?.length || item.badges.length ? 0 : undefined" aria-label="读者徽章">
        <template v-if="item.badgeDetails?.length">
          <span v-for="(badge, index) in item.badgeDetails" :key="index" :title="badge.description" class="badge" :class="{ highlighted: badge.highlighted }">
            <img v-if="safeMediaUrl(badge.imageUrl)" :src="safeMediaUrl(badge.imageUrl)" :alt="badge.name" loading="lazy"><template v-else>{{ badge.name }}</template>
          </span>
        </template>
        <span v-else v-for="(badge, index) in item.badges" :key="index" class="badge">{{ badge }}</span>
      </div></div>
    </header>
    <div class="review-body">
      <p v-if="item.content || (item.replyToName && !(item.replyToId && item.userId && item.replyToId === item.userId))"><span v-if="item.replyToName && !(item.replyToId && item.userId && item.replyToId === item.userId)" class="reply-target">回复 {{ item.replyToName }}：</span>{{ item.content }}</p>
      <a v-if="safeMediaUrl(item.imageUrl)" :href="safeMediaUrl(item.imageUrl)" target="_blank" rel="noopener noreferrer" aria-label="查看评论图片"><img class="review-image" :src="safeMediaUrl(item.imageUrl)" alt="评论图片" loading="lazy"></a>
      <audio v-if="safeMediaUrl(item.audioUrl)" controls preload="none" :src="safeMediaUrl(item.audioUrl)" :aria-label="`语音 ${item.audioSeconds} 秒`" />
      <span v-if="item.authorLiked" class="author-liked">{{ item.authorName || '作者' }} 赞过</span>
      <footer><span>{{ [item.floor != null ? `${item.floor}楼` : '', item.createdAt, item.location].filter(Boolean).join(' · ') }}</span><span :aria-label="`${item.likes} 赞`">♡ {{ item.likes }}</span></footer>
    </div>
    <slot />
  </article>
</template>
<script setup lang="ts">
import type { ReviewItem } from '@/types/paragraphReview'
import { safeMediaUrl } from '@/utils/paragraphReview.js'
defineProps<{ item: ReviewItem; isReply?: boolean }>()
</script>
<style scoped>
.review-card { position:relative; border:1px solid var(--el-border-color); border-radius:12px; padding:14px; margin:12px 0; background:var(--el-bg-color); color:var(--el-text-color-primary); }
.review-card.god { border-color:var(--el-color-warning); }
header { display:flex; align-items:center; gap:10px; padding-right:36px; }
.avatar-wrap { width:38px; height:38px; position:relative; flex-shrink:0; }
.avatar { width:100%; height:100%; border-radius:50%; object-fit:cover; }
.avatar-frame { position:absolute; width:120%; height:120%; left:-10%; top:-10%; object-fit:contain; pointer-events:none; }
.fallback { display:grid; place-items:center; background:var(--el-fill-color); }
.identity { min-width:0; flex:1; display:flex; align-items:center; gap:8px; font-size:.875em; }
.identity strong { min-width:0; max-width:65%; overflow:hidden; white-space:nowrap; text-overflow:ellipsis; }
.badges { min-width:0; display:flex; align-items:center; gap:4px; overflow-x:auto; }
.badge { flex-shrink:0; white-space:nowrap; font-size:max(12px, .8em); border:1px solid var(--el-border-color); border-radius:4px; padding:1px 4px; }
.badge img { height:18px; max-width:150px; object-fit:contain; vertical-align:middle; }
.highlighted, .author-liked { color:var(--el-text-color-regular); }
.god-label { position:absolute; right:12px; top:12px; font-size:12px; color:var(--el-text-color-regular); }
.review-body { padding-left:48px; }
p { white-space:pre-wrap; overflow-wrap:anywhere; margin:10px 0; line-height:1.6; font-size:1em; }
.reply-target { color:var(--el-color-primary-dark-2); }
.review-image { display:block; max-width:100%; max-height:320px; border-radius:8px; object-fit:contain; }
audio { width:100%; margin:8px 0; }
.author-liked { display:inline-block; border:1px solid; border-radius:5px; font-size:12px; padding:2px 6px; margin:6px 0; }
footer { display:flex; justify-content:space-between; gap:8px; font-size:max(12px, .8em); color:var(--el-text-color-regular); margin-top:10px; }
footer span:first-child { min-width:0; overflow-wrap:anywhere; }
footer span:last-child { white-space:nowrap; }
.reply { border:0; border-radius:0; background:transparent; margin:0; padding:10px 0 0 36px; }
.reply .review-body { padding-left:0; }
</style>
