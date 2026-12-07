<template>
  <div class="wrapper">
    <div
      v-for="{ chapter: cata, markers } in items"
      class="cata-text"
      :key="cata.url"
      :class="{ selected: isSelected(cata.index) }"
      role="button"
      tabindex="0"
      @keydown.enter.prevent="gotoChapter(cata)"
      @keydown.space.prevent="gotoChapter(cata)"
      @click="gotoChapter(cata)"
    >
      <span class="chapter-title" :title="cata.title">{{ cata.title }}</span>
      <span v-if="markers.hasImage || markers.hasVideo || markers.badge" class="chapter-markers">
        <img v-if="markers.hasImage" :src="imageIcon" alt="含图片" title="含图片" />
        <img v-if="markers.hasVideo" :src="videoIcon" alt="视频或彩蛋" title="视频或彩蛋" />
        <span v-if="markers.badge" class="chapter-badge" :title="markers.badge">{{ markers.badge }}</span>
      </span>
    </div>
  </div>
</template>
<script setup lang="ts">
import type { BookChapter } from '@/book'
import { chapterMarkers } from '@/utils/chapterMarkers'
import imageIcon from '@/assets/imgs/chapter-image.svg'
import videoIcon from '@/assets/imgs/chapter-video.svg'

const props = defineProps<{
  index: number
  source: BookChapter | { index: number; catas: BookChapter[] }
  gotoChapter: (chapter: BookChapter) => void
  currentChapterIndex: number
}>()

const isSelected = (idx: number) => {
  return idx == props.currentChapterIndex
}

// PC端 一个虚拟列表中有两个章节
const catas = computed(() => {
  const source = props.source
  if ('catas' in source) return source.catas
  return [props.source as BookChapter]
})
const items = computed(() => catas.value.map(chapter => ({ chapter, markers: chapterMarkers(chapter) })))
</script>

<style lang="scss" scoped>
.cata-text:focus-visible { outline: 2px solid currentColor; outline-offset: -2px; }
.selected {
  color: #eb4259;
}
.wrapper {
  display: flex;

  .cata-text {
    display: flex;
    align-items: center;
    gap: 4px;
    flex: 1 1 0;
    min-width: 0;
    margin-right: 26px;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }
}
.chapter-title {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}
.chapter-markers {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
  max-width: 65%;
  img { width: 20px; height: 20px; flex-shrink: 0; }
}
.chapter-badge {
  max-width: 6em;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  line-height: 20px;
  color: #fff;
  background: #d93036;
  border-radius: 4px;
  padding: 1px 5px;
  box-sizing: border-box;
}
</style>
