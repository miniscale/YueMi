<template>
  <div :class="{ 'index-wrapper': true, night: isNight, day: !isNight }">
    <div class="navigation-wrapper">
      <div class="navigation-title-wrapper">
        <div class="navigation-title">阅读</div>
        <div class="navigation-sub-title">清风不识字，何故乱翻书</div>
      </div>
      <div class="search-wrapper">
        <el-input
          placeholder="搜索书籍，在线书籍自动加入书架"
          v-model="searchWord"
          class="search-input"
          :prefix-icon="SearchIcon"
          @keyup.enter="searchBook"
        >
        </el-input>
      </div>
      <div class="bottom-wrapper">
        <div class="recent-wrapper">
          <div class="recent-title">最近阅读</div>
          <div class="reading-recent">
            <el-tag
              :type="
                readingRecent.name == '尚无阅读记录' ? 'warning' : 'primary'
              "
              class="recent-book"
              size="large"
              @click="
                toDetail(
                  readingRecent.bookUrl,
                  readingRecent.name,
                  readingRecent.author,
                  readingRecent.chapterIndex,
                  readingRecent.chapterPos,
                  readingRecent.isSeachBook,
                  true,
                )
              "
              :class="{ 'no-point': readingRecent.bookUrl == '' }"
            >
              {{ readingRecent.name }}
            </el-tag>
          </div>
        </div>
        <div class="setting-wrapper">
          <div class="setting-title">基本设定</div>
          <div class="setting-item">
            <el-button @click="router.push('/reviewCards')"
              >正文卡片设置</el-button
            >
          </div>
          <div class="setting-item">
            <el-tag
              :type="connectType"
              size="large"
              class="setting-connect"
              :class="{ 'no-point': newConnect }"
              @click="setLegadoRetmoteUrl"
            >
              {{ connectStatus }}
            </el-tag>
          </div>
          <div class="setting-item">
            <el-tag size="large" class="setting-connect" @click="goToBackup">
              数据备份
            </el-tag>
          </div>
        </div>
      </div>
      <div class="bottom-icons">
        <a
          href="https://github.com/gedoor/legado_web_bookshelf"
          target="_blank"
        >
          <div class="bottom-icon">
            <img :src="githubUrl" alt="" />
          </div>
        </a>
      </div>
    </div>
    <div class="shelf-wrapper" ref="shelfWrapper">
      <div v-if="groupLoadError" class="group-load-error">
        书架分组暂不可用
        <el-button link type="primary" @click="loadGroups">重试</el-button>
      </div>
      <div
        v-if="groups.length && !isSearching"
        class="shelf-groups"
        role="group"
        aria-label="书架分组"
      >
        <el-button
          v-for="group in groups"
          :key="group.groupId"
          :type="selectedGroup === group.groupId ? 'primary' : 'default'"
          :aria-pressed="selectedGroup === group.groupId"
          @click="selectedGroup = group.groupId"
          >{{ group.groupName }}</el-button
        >
      </div>
      <book-items
        :books="books"
        @bookClick="handleBookClick"
        :isSearch="isSearching"
      ></book-items>
    </div>
  </div>
</template>

<script setup lang="ts">
import '@/assets/bookshelf.css'
import '@/assets/fonts/shelffont.css'
import { useBookStore } from '@/store'
import githubUrl from '@/assets/imgs/github.png'
import { useLoading } from '@/hooks/loading'
import { Search as SearchIcon } from '@element-plus/icons-vue'
import API from '@api'
import { parseReadingRecent } from '@/utils/readingRecent'
import type { Book, SeachBook } from '@/book'
import type { webReadConfig } from '@/web'

const store = useBookStore()
const isNight = computed(() => store.isNight)

/** 应用提供的阅读配置，并提示配置写入过程中抛出的异常。 */
const applyReadConfig = (config?: webReadConfig) => {
  try {
    if (config !== undefined) store.setConfig(config)
  } catch {
    ElMessage.info('阅读界面配置解析错误')
  }
}

const readingRecent = ref<typeof store.readingBook>({
  name: '尚无阅读记录',
  author: '',
  bookUrl: '',
  chapterIndex: 0,
  chapterPos: 0,
  isSeachBook: false,
})

const shelfWrapper = ref<HTMLElement>()
//const shelfWrapper = useTemplateRef<HTMLElement>("shelfWrapper")
const { showLoading, closeLoading, loadingWrapper, isLoading } = useLoading(
  shelfWrapper,
  '正在获取书籍信息',
)

// 书架书籍和在线书籍搜索
const books = shallowRef<Book[] | SeachBook[]>([])
const shelf = computed(() => store.shelf)
const searchWord = ref('')
const isSearching = ref(false)
const groups = ref<import('@/api/api').BookshelfGroup[]>([])
// 按阅读服务保存本标签页的分组；阅读路由卸载书架后仍能恢复原选择。
const groupSelectionKey = 'legado.shelf.group:' + (localStorage.getItem('remoteUrl') || location.origin).replace(/\/+$/, '')
const selectedGroup = ref(sessionStorage.getItem(groupSelectionKey) || '')
watch(selectedGroup, groupId => {
  // 暂时加载失败时不抹掉记忆，分组被删除则由成功响应选择有效的后备组。
  if (groups.value.some(group => group.groupId === groupId)) {
    sessionStorage.setItem(groupSelectionKey, groupId)
  }
})
const groupLoadError = ref(false)
const loadGroups = async () => {
  try {
    const response = await API.getBookShelfGroups()
    if (!response.data?.isSuccess || !Array.isArray(response.data.data))
      throw new Error('groups unavailable')
    groups.value = response.data.data
    // 失败后同页重试也要恢复记忆；只有成功响应确认分组已删除时才回退。
    const preferredGroup = selectedGroup.value || sessionStorage.getItem(groupSelectionKey) || ''
    selectedGroup.value = groups.value.some(group => group.groupId === preferredGroup)
      ? preferredGroup
      : groups.value[0]?.groupId ?? ''
    groupLoadError.value = false
  } catch {
    groups.value = []
    selectedGroup.value = ''
    groupLoadError.value = true
  }
}
void loadGroups()
watchEffect(() => {
  if (isSearching.value && searchWord.value != '') return
  isSearching.value = false
  books.value = []
  const groupUrls = selectedGroup.value
    ? new Set(
        groups.value.find(group => group.groupId === selectedGroup.value)
          ?.bookUrls ?? [],
      )
    : undefined
  const sourceBooks = groupUrls
    ? shelf.value.filter(book => groupUrls.has(book.bookUrl))
    : shelf.value
  if (searchWord.value == '') {
    books.value = sourceBooks
    return
  }
  books.value = sourceBooks.filter(book => {
    return (
      book.name.includes(searchWord.value) ||
      book.author.includes(searchWord.value)
    )
  })
})
//搜索在线书籍
let searchSocket: WebSocket | undefined
let searchGeneration = 0
const cancelSearch = () => {
  // 先递增搜索代次，再关闭连接，使旧搜索中已排队的消息与结束回调也无法更新当前页面。
  searchGeneration++
  const socket = searchSocket
  searchSocket = undefined
  socket?.close()
  closeLoading()
}
watch(
  searchWord,
  () => {
    cancelSearch()
    isSearching.value = false
  },
  { flush: 'sync' },
)
onUnmounted(cancelSearch)

const searchBook = () => {
  cancelSearch()
  if (searchWord.value == '') return
  const generation = searchGeneration
  books.value = []
  store.clearSearchBooks()
  showLoading()
  isSearching.value = true
  searchSocket = API.search(
    searchWord.value,
    searcBooks => {
      if (generation !== searchGeneration) return
      if (isLoading.value) {
        closeLoading()
      }
      try {
        store.setSearchBooks(searcBooks)
        books.value = store.searchBooks
        //store.searchBooks.forEach((item) => books.value.push(item));
      } catch (e) {
        ElMessage.error('后端数据错误')
        throw e
      }
    },
    () => {
      if (generation !== searchGeneration) return
      searchSocket = undefined
      closeLoading()
      if (books.value.length == 0) {
        ElMessage.info('搜索结果为空')
      }
    },
  )
}

//连接状态
const connectionStore = useConnectionStore()
const { connectStatus, connectType, newConnect } = storeToRefs(connectionStore)

const setLegadoRetmoteUrl = () => {
  window.dispatchEvent(new Event('legado:open-auth-settings'))
}

const router = useRouter()
const goToBackup = () => router.push('/backup')
const handleBookClick = async (book: SeachBook | Book) => {
  // 判断是否为 searchBook
  const isSeachBook = 'respondTime' in book
  if (isSeachBook) {
    await API.saveBook(book)
  }
  const {
    bookUrl,
    name,
    author,
    // @ts-expect-error: descruct with default value
    durChapterIndex = 0,
    // @ts-expect-error: descruct with default value
    durChapterPos = 0,
  } = book

  toDetail(bookUrl, name, author, durChapterIndex, durChapterPos, isSeachBook)
}
const toDetail = (
  bookUrl: string,
  bookName: string,
  bookAuthor: string,
  chapterIndex: number,
  chapterPos: number,
  isSeachBook: boolean | undefined = false,
  fromReadRecentClick = false,
) => {
  if (bookName === '尚无阅读记录') return
  // 最近阅读的书籍已不在书架时，按书名发起在线搜索。
  if (
    fromReadRecentClick &&
    shelf.value.every(book => book.bookUrl !== bookUrl)
  ) {
    searchWord.value = bookName
    searchBook()
    return
  }
  sessionStorage.setItem('bookUrl', bookUrl)
  sessionStorage.setItem('bookName', bookName)
  sessionStorage.setItem('bookAuthor', bookAuthor)
  sessionStorage.setItem('chapterIndex', String(chapterIndex))
  sessionStorage.setItem('chapterPos', String(chapterPos))
  sessionStorage.setItem('isSeachBook', String(isSeachBook))
  readingRecent.value = {
    name: bookName,
    author: bookAuthor,
    bookUrl,
    chapterIndex,
    chapterPos,
    isSeachBook,
  }
  localStorage.setItem('readingRecent', JSON.stringify(readingRecent.value))
  router.push({
    path: '/chapter',
  })
}

const loadShelf = async () => {
  await store.loadWebConfig()
  await store.saveBookProgress()
  // 先等待阅读配置加载和进度保存，再获取书架列表。
  await store.loadBookShelf()
}

onMounted(() => {
  //获取最近阅读书籍
  const readingRecentStr = localStorage.getItem('readingRecent')
  if (readingRecentStr != null) {
    const recent = parseReadingRecent(readingRecentStr)
    if (recent) readingRecent.value = recent
    else localStorage.removeItem('readingRecent')
  }
  console.log('bookshelf mounted')
  loadingWrapper(loadShelf())
})
</script>

<style lang="scss" scoped>
.index-wrapper {
  height: 100%;
  width: 100%;
  display: flex;
  flex-direction: row;

  .navigation-wrapper {
    width: 260px;
    min-width: 260px;
    padding: 48px 36px;
    background-color: #f7f7f7;

    .navigation-title {
      font-size: 24px;
      font-weight: 500;
      font-family: FZZCYSK;
    }

    .navigation-sub-title {
      font-size: 16px;
      font-weight: 300;
      font-family: FZZCYSK;
      margin-top: 16px;
      color: #b1b1b1;
    }

    .search-wrapper {
      .search-input {
        border-radius: 50%;
        margin-top: 24px;

        :deep(.el-input__wrapper) {
          border-radius: 50px;
          border-color: #e3e3e3;
        }
      }
    }

    .bottom-wrapper {
      display: flex;
      flex-direction: column;
    }

    .recent-wrapper {
      margin-top: 36px;

      .recent-title {
        font-size: 14px;
        color: #b1b1b1;
        font-family: FZZCYSK;
      }

      .reading-recent {
        margin: 18px 0;

        .recent-book {
          font-size: 10px;
          /*           // font-weight: 400;
          // margin: 12px 0;
          // font-weight: 500;
          // color: #6B7C87; */
          cursor: pointer;
          /*           // padding: 6px 18px; */
        }
      }
    }

    .setting-wrapper {
      margin-top: 36px;

      .setting-title {
        font-size: 14px;
        color: #b1b1b1;
        font-family: FZZCYSK;
      }

      .no-point {
        pointer-events: none;
      }

      .setting-connect {
        font-size: 8px;
        margin-top: 16px;
        /*         // color: #6B7C87; */
        cursor: pointer;
      }
    }

    .bottom-icons {
      position: fixed;
      bottom: 0;
      height: 120px;
      width: 260px;
      align-items: center;
      display: flex;
      flex-direction: row;
    }
  }

  .shelf-wrapper {
    padding: 48px 48px;
    width: 100%;
    display: flex;
    flex-direction: column;
    box-sizing: border-box;
    overflow: hidden;

    .shelf-groups {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-shrink: 0;
      overflow-x: auto;
      padding-bottom: 16px;
      white-space: nowrap;

      :deep(.el-button + .el-button) {
        margin-left: 0;
      }
    }

    .group-load-error {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-shrink: 0;
      padding-bottom: 12px;
      color: var(--el-color-warning-dark-2);
    }
  }
}

@media screen and (max-width: 750px) {
  .index-wrapper {
    overflow-x: hidden;
    flex-direction: column;

    .navigation-wrapper {
      padding: 20px 24px;
      box-sizing: border-box;
      width: 100%;

      .navigation-title-wrapper {
        white-space: nowrap;
        display: flex;
        justify-content: space-between;
        align-items: flex-end;
      }

      .bottom-wrapper {
        flex-direction: row;

        > * {
          flex-grow: 1;
          margin-top: 18px;

          .reading-recent,
          .setting-item {
            margin-bottom: 0px;
          }
        }
      }

      .bottom-icons {
        display: none;
      }
    }

    .shelf-wrapper {
      padding: 0;
      flex-grow: 1;

      :deep(.el-loading-spinner) {
        display: none;
      }
    }
  }
}

.night {
  .navigation-wrapper {
    background-color: #454545;

    .navigation-title {
      color: #aeaeae;
    }

    .search-wrapper {
      .search-input {
        .el-input__wrapper {
          background-color: #454545;
        }

        .el-input__inner {
          color: #b1b1b1;
        }
      }
    }
  }

  :deep(.shelf-wrapper) {
    background-color: #161819;
  }
}
</style>
