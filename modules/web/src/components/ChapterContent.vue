<template>
  <div class="title" data-chapterpos="0" ref="titleRef" :style="{ fontFamily, fontSize: `${titleFontSize ?? 24}px`, fontWeight: titleFontWeight ?? 400 }"
    v-html="replaceImage(titleHtml ?? title)"
    @error.capture="handleImgLoadError" @click="openReview" @keydown="onReviewKey" />
  <div
    v-for="(para, index) in contents"
    :key="index"
    ref="paragraphRef"
    :data-chapterpos="chapterPos[index]"
  >
    <p :style="{ fontFamily, fontSize, fontWeight: fontWeight ?? 400 }" v-html="replaceImage(para)"
      @error.capture="handleImgLoadError" @click="openReview" @keydown="onReviewKey" />
  </div>
</template>

<script setup lang="ts">
import { replaceChapterImageTags, parseReviewSource } from '@/utils/paragraphReview.js'
import { renderChapterHtml } from '@/utils/chapterHtml'
import { releaseReadingFontSubsets } from '@/utils/readingFont.js'
import API from '@api'
import jump from '@/plugins/jump'
import type { webReadConfig } from '@/web'

const store = useBookStore()
const readWidth = computed(() => store.config.readWidth)
const bookUrl = computed(() => store.readingBook.bookUrl)

const props = defineProps<{
  chapterIndex: number
  contents: Array<string>
  title: string
  titleHtml?: string
  spacing: webReadConfig['spacing']
  fontFamily: string
  fontSize: string
  titleFontSize?: number
  titleFontWeight?: number
  fontWeight?: number
}>()

const cardFontScope = Symbol('chapter-card-font')
watch(() => [props.chapterIndex, props.contents, props.fontFamily, bookUrl.value],
  () => releaseReadingFontSubsets(cardFontScope))
const replaceImage = (content: string) => renderChapterHtml(content,
  (src: string, full: boolean) => API.getProxyImageUrl(bookUrl.value, src,
    full ? readWidth.value : store.config.fontSize * 2), props.fontFamily, cardFontScope)
const openReview = (event: Event) => {
  const target = event.target
  if (!(target instanceof HTMLImageElement) || !target.dataset.reviewSource) return
  const { paragraphId } = parseReviewSource(target.dataset.reviewSource)
  if (paragraphId === null) return
  event.stopPropagation()
  emit('openReview', props.chapterIndex, paragraphId)
}
const onReviewKey = (event: KeyboardEvent) => {
  if (event.target instanceof HTMLImageElement && event.target.dataset.reviewSource &&
      (event.key === 'Enter' || event.key === ' ')) {
    event.preventDefault()
    openReview(event)
  }
}
const handleImgLoadError = (event: Event) => {
  const image = event.target
  if (!(image instanceof HTMLImageElement)) return
  const src = image.getAttribute('src') || ''
  if (image.dataset.proxied || !/^https?:/i.test(src) || src.includes('/image?')) return
  image.dataset.proxied = 'true'
  image.src = API.getProxyImageUrl(bookUrl.value, src, readWidth.value)
}

const calculateWordCount = (paragraph: string) => {
  //内嵌图片文字为1
  const imagePlaceHolder = ' '
  return replaceChapterImageTags(paragraph, () => imagePlaceHolder).length
}
const chapterPos = computed(() => {
  let pos = -1
  return Array.from(props.contents, content => {
    pos += calculateWordCount(content) + 1 //计算上一段的换行符
    return pos
  })
})

const titleRef = ref<HTMLElement>()
const paragraphRef = ref<HTMLParagraphElement[]>()
const scrollToReadedLength = (length: number) => {
  if (length === 0) return
  const paragraphIndex = chapterPos.value.findIndex(
    wordCount => wordCount >= length,
  )
  if (paragraphIndex === -1) return
  nextTick(() => {
    jump(paragraphRef.value![paragraphIndex], {
      duration: 0,
    })
  })
}
defineExpose({
  scrollToReadedLength,
})
let intersectionObserver: IntersectionObserver | null = null
const emit = defineEmits(['readedLengthChange', 'openReview'])
onMounted(() => {
  intersectionObserver = new IntersectionObserver(
    entries => {
      for (const { target, isIntersecting } of entries) {
        if (isIntersecting) {
          emit(
            'readedLengthChange',
            props.chapterIndex,
            parseInt((target as HTMLElement).dataset.chapterpos as string),
          )
        }
      }
    },
    {
      rootMargin: `0px 0px -${window.innerHeight - 24}px 0px`,
    },
  )
  intersectionObserver.observe(titleRef.value!)
  paragraphRef.value!.forEach(element => {
    intersectionObserver!.observe(element)
  })
})

onUnmounted(() => {
  releaseReadingFontSubsets(cardFontScope)
  intersectionObserver?.disconnect()
  intersectionObserver = null
})
</script>

<style lang="scss" scoped>
.title {
  margin-bottom: 57px;
  font:
    24px / 1.333333 PingFangSC-Regular,
    HelveticaNeue-Light,
    'Helvetica Neue Light',
    'Microsoft YaHei',
    sans-serif;
}

.title :deep(img) { height: 1em; max-width: 100%; vertical-align: middle; }
.title :deep(img[data-review-source]) {
  cursor: pointer;
  &:focus-visible { outline: 2px solid currentColor; outline-offset: 3px; }
}

p {
  display: block;
  word-wrap: break-word;
  /*   word-break: break-all; */
  letter-spacing: calc(v-bind('props.spacing.letter') * 1em);
  line-height: calc(1 + v-bind('props.spacing.line'));
  margin: calc(v-bind('props.spacing.paragraph') * 1em) 0;

  :deep(img) {
    height: 1em;
    max-width: 100%;
    vertical-align: middle;
  }
  :deep(img[data-review-source]) {
    cursor: pointer;
    &:focus-visible { outline: 2px solid currentColor; outline-offset: 3px; }
  }
  :deep(img.review-full), :deep(img.chapter-full) {
    display: block;
    width: 100%;
    height: auto;
    margin-block: 12px;
  }
}
</style>
