<template>
  <el-input
    id="debug-key"
    v-model="searchKey"
    :placeholder="isBookSource ? '搜索书名、作者，或输入 URL/分类名::URL' : '输入分类名::URL 或内容页URL'"
    :prefix-icon="Search"
    style="padding-bottom: 4px"
    @keydown.enter="startDebug"
  />
  <el-input
    id="debug-text"
    v-model="printDebug"
    type="textarea"
    readonly
    :rows="29"
    placeholder="这里用于输出调试信息"
  />
</template>

<script setup lang="ts">
import API from '@api'
import { Search } from '@element-plus/icons-vue'

const store = useSourceStore()

const printDebug = ref('')
const searchKey = ref('')
type DebugSession = { socket?: WebSocket; finished: boolean }
let disposed = false
let activeSession: DebugSession | undefined

watch(
  () => store.isDebuging,
  () => {
    if (store.isDebuging) startDebug()
  },
  { flush: 'sync' },
)

const appendDebugMsg = (msg: string) => {
  printDebug.value += msg + '\n'
  nextTick(() => {
    if (disposed) return
    const debugDom = document.querySelector('#debug-text')
    if (debugDom) debugDom.scrollTop = debugDom.scrollHeight
  })
}
const startDebug = async () => {
  if (disposed) return
  // 后端关闭任意调试连接都会取消全局调试，不在旧连接关闭前替换会话。
  if (activeSession) {
    if (activeSession.finished) store.debugFinish()
    return
  }
  const session: DebugSession = { finished: false }
  activeSession = session
  const current = () => !disposed && activeSession === session
  const finish = () => {
    if (!current() || session.finished) return
    session.finished = true
    store.debugFinish()
  }
  const closed = () => {
    if (!current()) return
    finish()
    activeSession = undefined
  }
  store.isDebuging = true
  printDebug.value = ''
  try {
    const source = JSON.parse(JSON.stringify(store.currentSource))
    const sourceUrl = store.currentSourceUrl
    const key = searchKey.value || store.searchKey
    const { data } = await API.saveSource(source)
    if (!current()) return
    if (data.isSuccess !== true) throw new Error(data.errorMsg || '源保存失败')
    session.socket = API.debug(
      sourceUrl,
      key,
      msg => {
        if (current() && !session.finished) appendDebugMsg(msg)
      },
      finish,
      closed,
    )
  } catch (error) {
    if (!current()) return
    appendDebugMsg(error instanceof Error ? error.message : String(error))
    closed()
  }
}

onBeforeUnmount(() => {
  disposed = true
  const session = activeSession
  activeSession = undefined
  if (!session) return
  if (!session.finished) store.debugFinish()
  session.finished = true
  const socket = session.socket
  if (!socket) return
  socket.onopen = socket.onmessage = socket.onerror = socket.onclose = null
  if (socket.readyState < WebSocket.CLOSING) socket.close()
})

const isBookSource = computed(() => {
  return /bookSource/i.test(window.location.href)
})
</script>

<style lang="scss" scoped>
:deep(#debug-text) {
  height: calc(100vh - 45px - 36px - 5px);
}
</style>
