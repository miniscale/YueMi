<template>
  <div
    class="chapter-wrapper"
    :style="bodyTheme"
    :class="{ night: isNight, day: !isNight, 'review-open': !!activeReview, 'review-stacked': stackedReview }"
    @click="showToolBar = !showToolBar"
  >
    <div class="tool-bar" :style="leftBarTheme">
      <div class="tools">
        <el-popover
          :placement="miniInterface ? 'bottom-start' : 'right'"
          :width="popupWidth"
          trigger="click"
          :show-arrow="false"
          v-model:visible="popCataVisible"
          popper-class="pop-cata"
        >
          <PopCatalog @getContent="getContent" class="popup" />
          <template #reference>
            <div class="tool-icon" :class="{ 'no-point': false }">
              <ReaderIcon name="catalog" />
              <div class="icon-text">目录</div>
            </div>
          </template>
        </el-popover>
        <el-popover
          placement="right"
          :width="settingsWidth"
          trigger="click"
          :show-arrow="false"
          v-model:visible="readSettingsVisible"
          popper-class="pop-setting"
        >
          <read-settings class="popup" @close="readSettingsVisible = false" />
          <template #reference>
            <div class="tool-icon" :class="{ 'no-point': noPoint }">
              <ReaderIcon name="settings" />
              <div class="icon-text">设置</div>
            </div>
          </template>
        </el-popover>
        <div class="tool-icon" @click="toShelf">
          <ReaderIcon name="shelf" />
          <div class="icon-text">书架</div>
        </div>
        <div class="tool-icon" :class="{ 'no-point': noPoint }" @click="toTop">
          <ReaderIcon name="top" />
          <div class="icon-text">顶部</div>
        </div>
        <div
          class="tool-icon"
          :class="{ 'no-point': noPoint }"
          @click="toBottom"
        >
          <ReaderIcon name="bottom" />
          <div class="icon-text">底部</div>
        </div>
      </div>
    </div>
    <ParagraphReviewPanel v-if="activeReview" :key="`${store.readingBook.bookUrl}:${activeReview.chapterIndex}:${activeReview.paragraphId}`" class="review-panel" @click.stop :book-url="store.readingBook.bookUrl" :chapter-index="activeReview.chapterIndex" :paragraph-id="activeReview.paragraphId" :font-family="fontFamily" :font-size="store.config.reviewFontSize" :letter-spacing="store.config.reviewLetterSpacing" @close="activeReview = null" />
    <div class="read-bar" :style="rightBarTheme">
      <div class="tools">
        <div
          class="tool-icon"
          :class="{ 'no-point': noPoint }"
          @click="toPreChapter"
        >
          <ReaderIcon name="previous" aria-label="上一章" />
          <span v-if="miniInterface">上一章</span>
        </div>
        <div
          class="tool-icon"
          :class="{ 'no-point': noPoint }"
          @click="toNextChapter"
        >
          <span v-if="miniInterface">下一章</span>
          <ReaderIcon name="next" aria-label="下一章" />
        </div>
      </div>
    </div>
    <div class="chapter-bar"></div>
    <div class="chapter" ref="content" :style="chapterTheme">
      <div class="content">
        <div class="top-bar" ref="top"></div>
        <div
          v-for="data in chapterData"
          :key="data.index"
          :chapterIndex="data.index"
          ref="chapter"
        >
          <chapter-content
            ref="chapterRef"
            :chapterIndex="data.index"
            :contents="data.content"
            :title="data.title"
            :title-html="data.titleHtml"
            :spacing="store.config.spacing"
            :fontSize="fontSize"
            :title-font-size="store.config.titleFontSize"
            :title-font-weight="store.config.titleFontWeight"
            :font-weight="store.config.fontWeight"
            :fontFamily="fontFamily"
            @readedLengthChange="onReadedLengthChange"
            @openReview="onOpenReview"
            v-if="showContent"
          />
        </div>
        <div class="loading" ref="loading"></div>
        <div class="bottom-bar" ref="bottom"></div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import jump from '@/plugins/jump'
import ReaderIcon from '@/components/ReaderIcon.vue'
import { readingOuterWidth } from '@/utils/readingConfig'
import ParagraphReviewPanel from '@/components/ParagraphReviewPanel.vue'
import settings, { resolveReadingTheme, readingThemeVariables } from '@/config/themeConfig'
import API from '@api'
import { useLoading } from '@/hooks/loading'
import { useThrottleFn } from '@vueuse/shared'
import { isNullOrBlank } from '@/utils/utils'
import { isServiceNavigationPending } from '@/utils/serviceNavigation'

const content = ref()
const activeReview = ref<{ chapterIndex: number; paragraphId: string } | null>(null)
const viewportWidth = ref(window.innerWidth)
const stackedReview = computed(() => !!activeReview.value && viewportWidth.value < 1220)
const onOpenReview = (index: number, paragraphId: string) => { activeReview.value = { chapterIndex: index, paragraphId } }
// 章节请求期间的加载提示
const { isLoading, loadingWrapper } = useLoading(content, '正在获取信息')
const store = useBookStore()

const captureVisibleTextAnchor = (element: HTMLElement) => {
  const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT)
  const range = document.createRange()
  let node: Node | null
  while ((node = walker.nextNode())) {
    if (!node.textContent?.length) continue
    range.selectNodeContents(node)
    const bounds = range.getBoundingClientRect()
    if (bounds.bottom <= 0 || bounds.top >= window.innerHeight) continue
    let low = 0
    let high = node.textContent.length
    while (low < high) {
      const middle = Math.floor((low + high) / 2)
      range.setStart(node, middle)
      range.setEnd(node, Math.min(middle + 1, node.textContent.length))
      const rect = range.getBoundingClientRect()
      if (rect.height > 0 && rect.bottom > 0) high = middle
      else low = middle + 1
    }
    if (low < node.textContent.length) {
      range.setStart(node, low)
      range.setEnd(node, low + 1)
      const rect = range.getBoundingClientRect()
      if (rect.height > 0 && rect.bottom > 0) return { node, offset: low, top: rect.top }
    }
  }
  return null
}

let retainedTextAnchor: ReturnType<typeof captureVisibleTextAnchor> = null
const textAnchorTop = (anchor: NonNullable<typeof retainedTextAnchor>) => {
  const range = document.createRange()
  range.setStart(anchor.node, anchor.offset)
  range.setEnd(anchor.node, anchor.offset + 1)
  return range.getBoundingClientRect().top
}
watch(
  () => [Boolean(activeReview.value), viewportWidth.value] as const,
  async ([open, width], previous, onCleanup) => {
    if (!open && !previous[0]) return
    const container = content.value as HTMLElement | undefined
    const viewport = container?.parentElement
    if (!container || !viewport || !store.showContent) return
    const anchor = Array.from(
      container.querySelectorAll<HTMLElement>('[data-chapterpos]'),
    ).find(paragraph => paragraph.getBoundingClientRect().bottom > 0)
    if (!anchor) return
    const anchorTop = anchor.getBoundingClientRect().top
    // 没有手动滚动时复用上次字符，避免开关分区时行首变化造成逐次漂移。
    const textAnchor = retainedTextAnchor?.node.isConnected &&
      Math.abs(textAnchorTop(retainedTextAnchor) - retainedTextAnchor.top) < 2
      ? retainedTextAnchor : captureVisibleTextAnchor(anchor)
    const offsetFromAnchor = () => textAnchor?.node.isConnected
      ? textAnchorTop(textAnchor) - textAnchor.top
      : anchor.getBoundingClientRect().top - anchorTop
    let cancelled = false
    onCleanup(() => { cancelled = true })
    // 分区 class 与宽度同批更新，在旧滚动容器失效前捕获字符坐标。
    await nextTick()
    if (cancelled || !anchor.isConnected) return
    if (open && width < 1220) {
      window.scrollTo(0, 0)
      viewport.scrollTop += offsetFromAnchor()
    } else {
      window.scrollBy(0, offsetFromAnchor())
    }
    retainedTextAnchor = textAnchor?.node.isConnected
      ? { ...textAnchor, top: textAnchorTop(textAnchor) } : null
  },
  { flush: 'pre' },
)

const {
  catalog,
  popCataVisible,
  readSettingsVisible,
  miniInterface,
  showContent,
  bookProgress,
  isNight,
} = storeToRefs(store)

const chapterPos = computed({
  get: () => store.readingBook.chapterPos,
  set: value => (store.readingBook.chapterPos = value),
})
const chapterIndex = computed({
  get: () => store.readingBook.chapterIndex,
  set: value => (store.readingBook.chapterIndex = value),
})
const isSeachBook = computed({
  get: () => store.readingBook.isSeachBook,
  set: value => (store.readingBook.isSeachBook = value),
})

// 当前阅读书籍readingBook持久化
watch(
  () => store.readingBook,
  book => {
    if (isServiceNavigationPending()) return
    // 保存localStorage
    // localStorage.setItem(book.bookUrl, JSON.stringify(book));
    // 最近阅读
    localStorage.setItem('readingRecent', JSON.stringify(book))
    //保存 sessionStorage
    sessionStorage.setItem('chapterIndex', book.chapterIndex.toString())
    sessionStorage.setItem('chapterPos', book.chapterPos.toString())
  },
  { deep: 1 },
)

// 无限滚动
const infiniteLoading = computed(() => store.config.infiniteLoading)
let scrollObserver: IntersectionObserver | null
const loading = ref()
watchEffect(() => {
  if (!infiniteLoading.value) {
    scrollObserver?.disconnect()
  } else {
    scrollObserver?.observe(loading.value)
  }
})
const loadMore = () => {
  if (!chapterData.value.length) return
  const index = chapterData.value.slice(-1)[0].index
  if (catalog.value.length - 1 > index) {
    getContent(index + 1, false)
    store.saveBookProgress() // 保存的是上一章的进度，不是预载的本章进度
  }
}
// IntersectionObserver回调 底部加载
const onReachBottom = (entries: IntersectionObserverEntry[]) => {
  if (isLoading.value) return
  for (const { isIntersecting } of entries) {
    if (!isIntersecting) return
    loadMore()
  }
}

// 字体
const fontFamily = computed(() => {
  if (store.config.font >= 0) {
    return settings.fonts[store.config.font]
  }
  return store.config.customFontName
})
const fontSize = computed(() => {
  return store.config.fontSize + 'px'
})

// 主题部分
const readingTheme = computed(() => resolveReadingTheme(store.config))
const bodyColor = computed(() => readingTheme.value.body)
const chapterColor = computed(() => readingTheme.value.content)
const popupColor = computed(() => readingTheme.value.popup)

// 桌面段评占用独立右栏；窄屏使用上下分区，正文宽度偏好不被覆盖。
const readingViewportWidth = computed(() => viewportWidth.value - (activeReview.value && viewportWidth.value >= 1220 ? 440 : 0))
const actualReadWidth = computed(() => readingOuterWidth(store.config.readWidth, readingViewportWidth.value))
const readWidth = computed(() => (miniInterface.value ? viewportWidth.value : actualReadWidth.value - 130) + 'px')
const popupWidth = computed(() => Math.min(640, viewportWidth.value - 32))
const settingsWidth = computed(() => Math.min(520, viewportWidth.value - 32))
const bodyTheme = computed(() => {
  return {
    background: bodyColor.value,
    ...readingThemeVariables(readingTheme.value),
  }
})
const chapterTheme = computed(() => {
  return {
    background: chapterColor.value,
    color: readingTheme.value.text,
    width: readWidth.value,
  }
})
const showToolBar = ref(false)
const leftBarTheme = computed(() => {
  return {
    background: popupColor.value,
    left: (miniInterface.value ? 0 : readingViewportWidth.value / 2) + 'px',
    marginLeft: miniInterface.value
      ? 0
      : -(actualReadWidth.value / 2 + 68) + 'px',
    display: miniInterface.value && !showToolBar.value ? 'none' : 'block',
  }
})
const rightBarTheme = computed(() => {
  return {
    background: popupColor.value,
    right: (miniInterface.value ? 0 : viewportWidth.value - readingViewportWidth.value / 2) + 'px',
    marginRight: miniInterface.value
      ? 0
      : -(actualReadWidth.value / 2 + 52) + 'px',
    display: miniInterface.value && !showToolBar.value ? 'none' : 'block',
  }
})

// 视口变化只更新布局，不覆盖用户保存的阅读宽度偏好。
const onResize = () => {
  viewportWidth.value = window.innerWidth
  store.setMiniInterface(window.innerWidth <= 776)
}
// 顶部底部跳转
const top = ref()
const bottom = ref()
const toTop = () => {
  jump(top.value)
}
const toBottom = () => {
  jump(bottom.value)
}

// 书架路由切换
const router = useRouter()
const toShelf = () => {
  router.push('/')
}

// 获取章节内容
const chapterData = ref<{ index: number; content: string[]; title: string; titleHtml?: string }[]>(
  [],
)
const noPoint = ref(true)
let disposed = false
let contentGeneration = 0
let shelfRedirect: ReturnType<typeof setTimeout> | undefined
const getContent = (index: number, reloadChapter = true, chapterPos = 0) => {
  if (disposed || !Number.isInteger(index) || !catalog.value[index]) return
  if (reloadChapter) {
    ++contentGeneration
    activeReview.value = null
    // 切章时先隐藏旧正文，加载提示由请求包装器控制。
    store.setShowContent(false)
    // 切章时立即滚回顶部。
    jump(top.value, { duration: 0 })
    // 主动切章时更新本地阅读位置，预加载不改变当前阅读进度。
    saveReadingBookProgressToBrowser(index, chapterPos)
    chapterData.value = []
  }
  const generation = contentGeneration
  const current = () => !disposed && generation === contentGeneration
  const bookUrl = store.readingBook.bookUrl
  const { title, index: chapterIndex } = catalog.value[index]

  loadingWrapper(
    API.getBookContent(bookUrl, chapterIndex, true).then(
      res => {
        if (!current()) return
        if (res.data.isSuccess) {
          const data = res.data.data
          const lines = data.split('\n')
          const titleHtml = lines.shift() || ''
          const content = lines.join('\n').split(/\n+/)
          chapterData.value.push({ index, content, title, titleHtml })
          if (reloadChapter) toChapterPos(chapterPos)
        } else {
          ElMessage({ message: res.data.errorMsg, type: 'error' })
          const content = [res.data.errorMsg]
          chapterData.value.push({ index, content, title })
        }
        store.setContentLoading(true)
        noPoint.value = false
        store.setShowContent(true)
        if (!res.data.isSuccess) {
          throw res.data
        }
      },
      err => {
        if (!current()) return
        const content = ['获取章节内容失败！']
        chapterData.value.push({ index, content, title })
        store.setShowContent(true)
        throw err
      },
    ),
  )
}

// 章节进度跳转和计算
const chapter = ref()
const chapterRef = ref()
const toChapterPos = (pos: number) => {
  nextTick(() => {
    if (!disposed && chapterRef.value?.length === 1)
      chapterRef.value[0].scrollToReadedLength(pos)
  })
}

// 阅读位置变化时触发进度同步，并以 60 秒为间隔节流。
const saveBookProgressThrottle = useThrottleFn(
  () => store.saveBookProgress(),
  60000,
)

const onReadedLengthChange = (index: number, pos: number) => {
  saveReadingBookProgressToBrowser(index, pos)
  saveBookProgressThrottle()
}

// 文档标题
watchEffect(() => {
  document.title = catalog.value[chapterIndex.value]?.title || document.title
})

// 更新阅读状态，再由 readingBook 监听器持久化到浏览器。
const saveReadingBookProgressToBrowser = (index: number, pos: number) => {
  // 保存pinia
  chapterIndex.value = index
  chapterPos.value = pos
}

// 进度同步
// 返回书架后由书架加载流程等待进度保存请求结束，再获取书架。

/**
 * 可见性变化事件：https://developer.mozilla.org/zh-CN/docs/Web/API/Document/visibilitychange_event
 * 文档进入隐藏状态时尝试保存进度，例如切换标签页或返回桌面。
 * 此回调不等待请求完成，也不提供旧版 Safari 的额外兼容处理。
 **/
const onVisibilityChange = () => {
  const _bookProgress = bookProgress.value
  if (document.visibilityState == 'hidden' && _bookProgress) {
    store.saveBookProgress()
  }
}
// 可见性变化之外，阅读位置变化也会触发上面的节流同步。

// 章节切换
const toNextChapter = () => {
  store.setContentLoading(true)
  const index = chapterIndex.value + 1
  if (typeof catalog.value[index] !== 'undefined') {
    ElMessage({
      message: '下一章',
      type: 'info',
    })
    getContent(index)
    store.saveBookProgress()
  } else {
    ElMessage({
      message: '本章是最后一章',
      type: 'error',
    })
  }
}
const toPreChapter = () => {
  store.setContentLoading(true)
  const index = chapterIndex.value - 1
  if (typeof catalog.value[index] !== 'undefined') {
    ElMessage({
      message: '上一章',
      type: 'info',
    })
    getContent(index)
    store.saveBookProgress()
  } else {
    ElMessage({
      message: '本章是第一章',
      type: 'error',
    })
  }
}

let canJump = true
const ignoreReadingShortcut = (event: KeyboardEvent) =>
  event.defaultPrevented || readSettingsVisible.value || popCataVisible.value || !!activeReview.value ||
  (event.target instanceof HTMLElement && !!event.target.closest('input, textarea, select, [contenteditable="true"], [role="dialog"], .el-popper'))
// 监听方向键
const handleKeyPress = (event: KeyboardEvent) => {
  if (event.key === 'Escape') {
    readSettingsVisible.value = false
    popCataVisible.value = false
    return
  }
  if (!canJump || ignoreReadingShortcut(event)) return
  switch (event.key) {
    case 'ArrowLeft':
      event.stopPropagation()
      event.preventDefault()
      toPreChapter()
      break
    case 'ArrowRight':
      event.stopPropagation()
      event.preventDefault()
      toNextChapter()
      break
    case 'ArrowUp':
      event.stopPropagation()
      event.preventDefault()
      if (document.documentElement.scrollTop === 0) {
        ElMessage.warning('已到达页面顶部')
      } else {
        canJump = false
        jump(0 - document.documentElement.clientHeight + 100, {
          duration: store.config.jumpDuration,
          callback: () => (canJump = true),
        })
      }
      break
    case 'ArrowDown':
      event.stopPropagation()
      event.preventDefault()
      if (
        document.documentElement.clientHeight +
          document.documentElement.scrollTop ===
        document.documentElement.scrollHeight
      ) {
        ElMessage.warning('已到达页面底部')
      } else {
        canJump = false
        jump(document.documentElement.clientHeight - 100, {
          duration: store.config.jumpDuration,
          callback: () => (canJump = true),
        })
      }
      break
  }
}

// 阻止默认滚动事件
const ignoreKeyPress = (event: KeyboardEvent) => {
  if (ignoreReadingShortcut(event)) return
  if (event.key === 'ArrowUp' || event.key === 'ArrowDown') {
    event.preventDefault()
    event.stopPropagation()
  }
}

onMounted(async () => {
  await store.loadWebConfig()
  if (disposed) return
  //获取书籍数据
  const bookUrl = sessionStorage.getItem('bookUrl')
  const name = sessionStorage.getItem('bookName')
  const author = sessionStorage.getItem('bookAuthor')
  const savedIndex = Number(sessionStorage.getItem('chapterIndex') || 0)
  const chapterIndex = Number.isInteger(savedIndex) && savedIndex >= 0 ? savedIndex : 0
  const savedPos = Number(sessionStorage.getItem('chapterPos') || 0)
  const chapterPos = Number.isFinite(savedPos) && savedPos >= 0 ? savedPos : 0
  const isSeachBook = sessionStorage.getItem('isSeachBook') === 'true'
  if (isNullOrBlank(bookUrl) || isNullOrBlank(name) || author === null) {
    ElMessage.warning('书籍信息为空，即将自动返回书架页面...')
    shelfRedirect = setTimeout(toShelf, 500)
    return
  }
  const book: typeof store.readingBook = {
    // @ts-expect-error: 前置检查已在运行时排除空值，但 isNullOrBlank 不提供类型收窄
    bookUrl,
    // @ts-expect-error: 前置检查已在运行时排除空值，但 isNullOrBlank 不提供类型收窄
    name,
    author,
    chapterIndex,
    chapterPos,
    isSeachBook,
  }
  onResize()
  window.addEventListener('resize', onResize)
  store.setReadingBook(book)
  loadingWrapper(
    store.loadWebCatalog(book).then(chapters => {
      if (disposed) return
      if (!chapters.length) {
        ElMessage.warning('本书暂无章节')
        return
      }
      const validIndex = Math.min(chapterIndex, chapters.length - 1)
      book.chapterIndex = validIndex
      if (validIndex !== chapterIndex) book.chapterPos = 0
      store.setReadingBook(book)
      getContent(validIndex, true, book.chapterPos)
      window.addEventListener('keyup', handleKeyPress)
      window.addEventListener('keydown', ignoreKeyPress)
      // 页面转入隐藏状态时尝试同步进度。
      document.addEventListener('visibilitychange', onVisibilityChange)
      //监听底部加载
      scrollObserver = new IntersectionObserver(onReachBottom, {
        rootMargin: '-100% 0% 20% 0%',
      })
      if (infiniteLoading.value === true) scrollObserver.observe(loading.value)
      //第二次点击同一本书 页面标题不会变化
      document.title = '...'
      document.title = (name as string) + ' | ' + chapters[validIndex].title
    }),
  )
})

onUnmounted(() => {
  disposed = true
  store.invalidateCatalogRequests()
  ++contentGeneration
  clearTimeout(shelfRedirect)
  window.removeEventListener('keyup', handleKeyPress)
  window.removeEventListener('keydown', ignoreKeyPress)
  window.removeEventListener('resize', onResize)
  // 卸载时移除页面可见性监听。
  document.removeEventListener('visibilitychange', onVisibilityChange)
  readSettingsVisible.value = false
  popCataVisible.value = false
  scrollObserver?.disconnect()
  scrollObserver = null
})

const addToBookShelfConfirm = async () => {
  const book = store.readingBook
  // 搜索结果在进入阅读前已临时保存，离开时询问是否保留在书架。
  if (book.isSeachBook === true) {
    await ElMessageBox.confirm(`是否将《${book.name}》放入书架？`, '放入书架', {
      confirmButtonText: '确认',
      cancelButtonText: '否',
      type: 'info',
      /*
        禁用 hashchange 引起的自动关闭，避免浏览器返回时将导航误作取消选择。
        路由离开守卫等待用户处理弹窗后再继续导航。
        */
      closeOnHashChange: false,
    })
      .then(() => {
        // 确认保留已临时保存的书籍，并清除搜索试读标记。
        isSeachBook.value = false
      })
      .catch(async () => {
        // 取消或关闭弹窗时，删除此前临时保存的书籍。
        await API.deleteBook(book)
      })
      .finally(() => sessionStorage.removeItem('isSeachBook'))
  }
}
onBeforeRouteLeave(async (to, from, next) => {
  console.log('onBeforeRouteLeave')
  // 弹窗时停止响应按键翻页
  window.removeEventListener('keyup', handleKeyPress)
  await addToBookShelfConfirm()
  next()
})
</script>

<style lang="scss" scoped>
// 先提供 vh 回退，避免不支持 dvh 的浏览器丢失段评滚动区和分屏边界。
.review-panel { position: fixed; right: 0; top: 0; width: min(440px, 100vw); height: 100vh; height: 100dvh; z-index: 2100; }
// 与响应式宽度同步切换 class，使文字锚点能先于滚动容器重排捕获。
.chapter-wrapper.review-open:not(.review-stacked) { padding-right: calc(440px + 4%); }
.chapter-wrapper.review-stacked {
  height: 52vh;
  height: 52dvh;
  overflow-y: auto;
  overscroll-behavior: contain;
}
.review-stacked .review-panel { top: 52vh; top: 52dvh; height: 48vh; height: 48dvh; width: 100%; }
.chapter-wrapper.review-stacked .read-bar { bottom: 48vh; bottom: 48dvh; }



:deep(.pop-cata) {
  margin-left: 10px;
}

.chapter-wrapper {
  padding: 0 4%;

  overflow-x: hidden;

  :deep(.no-point) {
    pointer-events: none;
  }

  .tool-bar {
    position: fixed;
    top: 0;
    left: 50%;
    z-index: 100;

    .tools {
      display: flex;
      flex-direction: column;

      .tool-icon {
        font-size: 18px;
        width: 58px;
        height: 48px;
        text-align: center;
        padding-top: 12px;
        cursor: pointer;
        outline: none;

        .reader-icon { margin: 0 auto 6px; }

        .icon-text {
          font-size: 12px;
        }
      }
    }
  }

  .read-bar {
    position: fixed;
    bottom: 0;
    right: 50%;
    z-index: 100;

    .tools {
      display: flex;
      flex-direction: column;

      .tool-icon {
        font-size: 18px;
        width: 42px;
        height: 31px;
        padding-top: 12px;
        text-align: center;
        align-items: center;
        cursor: pointer;
        outline: none;
        margin-top: -1px;

        .reader-icon { margin: 0 auto 6px; }
      }
    }
  }

  .chapter {
    font-family: 'Microsoft YaHei', PingFangSC-Regular, HelveticaNeue-Light,
      'Helvetica Neue Light', sans-serif;
    text-align: left;
    padding: 0 65px;
    min-height: 100vh;
    width: 670px;
    margin: 0 auto;

    .content {
      font-size: 18px;
      line-height: 1.8;
      font-family: 'Microsoft YaHei', PingFangSC-Regular, HelveticaNeue-Light,
        'Helvetica Neue Light', sans-serif;

      .bottom-bar,
      .top-bar {
        height: 64px;
      }
    }
  }
}

.day {
  :deep(.popup) {
    box-shadow:
      0 2px 4px rgba(0, 0, 0, 0.12),
      0 0 6px rgba(0, 0, 0, 0.04);
  }

  :deep(.tool-icon) {
    border: 1px solid rgba(0, 0, 0, 0.1);
    margin-top: -1px;
    color: #000;

    .icon-text {
      color: rgba(0, 0, 0, 0.4);
    }
  }

  :deep(.chapter) {
    border: 1px solid #d8d8d8;
    color: #262626;
  }
}

.night {
  :deep(.popup) {
    box-shadow:
      0 2px 4px rgba(0, 0, 0, 0.48),
      0 0 6px rgba(0, 0, 0, 0.16);
  }

  :deep(.tool-icon) {
    border: 1px solid #444;
    margin-top: -1px;
    color: #666;

    .icon-text {
      color: #666;
    }
  }

  :deep(.chapter) {
    border: 1px solid #444;
    color: #666;
  }

  :deep(.popper__arrow) {
    background: #666;
  }
}

@media screen and (max-width: 776px) {
  .chapter-wrapper {
    padding: 0;

    .tool-bar {
      left: 0;
      width: 100vw;
      margin-left: 0 !important;

      .tools {
        flex-direction: row;
        justify-content: space-between;

        .tool-icon {
          border: none;
        }
      }
    }

    .read-bar {
      right: 0;
      width: 100vw;
      margin-right: 0 !important;

      .tools {
        flex-direction: row;
        justify-content: space-between;
        padding: 0 15px;

        .tool-icon {
          border: none;
          width: auto;

          .iconfont {
            display: inline-block;
          }
        }
      }
    }

    .chapter {
      width: 100vw !important;
      padding: 0 20px;
      box-sizing: border-box;
    }
  }
}
</style>

<style lang="scss">
/* 外壳由主题面板填充；选择器须覆盖组件库的浮层默认内边距。 */
.pop-setting.el-popover.el-popper {
  box-sizing: border-box;
  background: transparent;
  border: 0;
  border-radius: 16px;
  max-width: calc(100vw - 32px);
  max-height: calc(100vh - 32px);
  max-height: calc(100dvh - 32px);
  padding: 0;
  overflow: hidden;
}
</style>
