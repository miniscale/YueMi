<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useConnectionStore } from '@/store'
import API, { legado_http_entry_point } from '@/api/api'
import { prepareServiceNavigation, snapshotStorage } from '@/utils/serviceNavigation'
import { authSession, baseURL_localStorage_key } from '@/api/axios'
import { normalizeServiceUrl } from '@/utils/authSession'

const OPEN_EVENT = 'legado:open-auth-settings'
const connection = useConnectionStore()
const visible = computed({
  get: () => connection.authSettingsVisible,
  set: (value: boolean) => { connection.authSettingsVisible = value },
})
const address = ref('')
const token = ref('')
const busy = ref(false)
const error = ref('')
const message = ref('')

function open() {
  visible.value = true
}
function onOpenEvent() { open() }
function loadActiveSettings() {
  try {
    const active = normalizeServiceUrl(legado_http_entry_point || location.origin)
    address.value = active
    token.value = authSession.getToken(active)
  } catch {
    address.value = location.origin + '/'
    token.value = ''
  }
  error.value = ''
  message.value = ''
}
watch(address, value => {
  try {
    token.value = authSession.getToken(normalizeServiceUrl(value.trim()))
  } catch {
    token.value = ''
  }
}, { flush: 'sync' })
watch(visible, value => { if (value) loadActiveSettings(); else token.value = '' })
onMounted(() => window.addEventListener(OPEN_EVENT, onOpenEvent))
onBeforeUnmount(() => window.removeEventListener(OPEN_EVENT, onOpenEvent))

function canLeaveService() {
  return window.dispatchEvent(new Event('legado:before-service-change', { cancelable: true }))
}

async function saveConnection() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  const rollbacks: (() => void)[] = []
  let service: string
  try {
    service = normalizeServiceUrl(address.value.trim())
  } catch {
    error.value = '请输入有效的 HTTP(S) 阅读服务地址，不要附带查询参数'
    busy.value = false
    return
  }
  try {
    if (!canLeaveService()) {
      error.value = '当前页面有未保存的编辑，请先保存或允许放弃编辑后再切换服务'
      return
    }
    const candidateToken = token.value
    // undefined is valid only for the explicit "没有配置" response; other failures throw.
    await API.getReadConfig(service, candidateToken)
    // Editing or saving may have started while the validation request was pending.
    if (!canLeaveService()) {
      error.value = '当前页面有未保存的编辑，请先保存或允许放弃编辑后再切换服务'
      return
    }
    const restoreAddress = snapshotStorage(localStorage, [baseURL_localStorage_key])
    rollbacks.push(authSession.persistToken(service, candidateToken))
    rollbacks.push(restoreAddress)
    localStorage.setItem(baseURL_localStorage_key, service)
    rollbacks.push(prepareServiceNavigation())
    // Keep the old API/store/credentials intact for visibility/unload callbacks.
    // A full navigation also discards pending requests, sockets and settings snapshots.
    const target = new URL(location.href)
    target.hash = '#/'
    // replace(hash) alone is same-document navigation and would retain Pinia.
    const previousUrl = location.href
    const previousState: unknown = history.state
    rollbacks.push(() => history.replaceState(previousState, '', previousUrl))
    history.replaceState(null, '', target.href)
    location.reload()
  } catch (cause) {
    let rollbackFailed = !!(cause as { rollbackFailed?: boolean })?.rollbackFailed
    for (const rollback of rollbacks.reverse()) {
      try { rollback() } catch { rollbackFailed = true }
    }
    error.value = rollbackFailed
      ? '连接切换未完成，部分本地设置恢复失败。请重新加载页面后检查连接与令牌。'
      : '连接验证失败或保存失败。请检查服务地址或令牌，然后重试；已保留原连接与本地设置。'
  } finally {
    busy.value = false
  }
}

function clearToken() {
  try {
    const service = normalizeServiceUrl(address.value.trim())
    authSession.clearToken(service)
    token.value = ''
    message.value = '已清除当前服务在本标签页中的令牌'
    error.value = ''
  } catch {
    error.value = '请先输入有效的服务地址'
  }
}
</script>

<template>
  <div class="auth-settings-entry">
    <el-button :type="connection.authRequired ? 'danger' : 'default'" plain @click="open">
      {{ connection.authRequired ? '需要认证设置' : '连接与令牌' }}
    </el-button>
  </div>
  <el-dialog v-model="visible" title="阅读服务连接与令牌" width="min(92vw, 480px)" append-to-body>
    <form class="auth-settings-form" @submit.prevent="saveConnection">
      <label for="service-address">阅读服务地址</label>
      <el-input id="service-address" v-model="address" :disabled="busy" autocomplete="url" placeholder="http://127.0.0.1:9527" />
      <label for="service-token">Web 服务令牌</label>
      <el-input id="service-token" v-model="token" :disabled="busy" type="password" autocomplete="new-password" placeholder="未开启认证时留空" />
      <p class="help">令牌按服务地址隔离，只保存在当前标签页的 sessionStorage，不写入阅读配置或远程地址。</p>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <p v-if="message" class="message" role="status">{{ message }}</p>
    </form>
    <template #footer>
      <el-button :disabled="busy" @click="clearToken">清除令牌</el-button>
      <el-button :disabled="busy" @click="visible = false">关闭</el-button>
      <el-button type="primary" :loading="busy" @click="saveConnection">验证并保存</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.auth-settings-entry { display: flex; justify-content: flex-end; padding: 8px 16px; }
.auth-settings-form { display: flex; flex-direction: column; gap: 10px; }
.auth-settings-form label { font-weight: 600; }
.auth-settings-form .help { margin: 0; color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.5; }
.auth-settings-form .error { margin: 0; color: var(--el-color-danger); }
.auth-settings-form .message { margin: 0; color: var(--el-color-success); }
@media (max-width: 750px) { .auth-settings-entry { top: 8px; right: 8px; } }
</style>
