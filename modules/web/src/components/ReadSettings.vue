<template>
  <div class="settings-wrapper" :style="popupTheme">
    <header class="settings-title">
      <div>
        <h2>阅读设置</h2>
        <p>调整主题、字体与阅读排版</p>
      </div>
      <button
        class="settings-close"
        type="button"
        aria-label="关闭设置"
        @click="emit('close')"
      >
        ×
      </button>
    </header>
    <div class="setting-list">
      <section class="settings-section" aria-labelledby="theme-heading">
        <h3 id="theme-heading">阅读主题</h3>
        <div class="theme-list">
          <button
            v-for="(color, index) in themeColors"
            :key="index"
            type="button"
            class="theme-item"
            :style="{ background: color }"
            :aria-label="themeNames[index]"
            :aria-pressed="store.config.theme === index"
            @click="store.config.theme = index"
          >
            <span v-if="store.config.theme === index">✓</span>
          </button>
        </div>
        <div class="custom-theme-row">
          <button
            class="choice"
            type="button"
            :aria-pressed="store.config.theme === 7"
            @click="store.config.theme = 7"
          >
            自定义主题
          </button>
          <div class="color-fields">
            <ReadingColorInput v-model="store.config.customTheme.background" label="自定义背景" @update:model-value="store.config.theme = 7" />
            <ReadingColorInput v-model="store.config.customTheme.text" label="自定义文字" @update:model-value="store.config.theme = 7" />
          </div>
        </div>
      </section>
      <section class="settings-section" aria-labelledby="font-heading">
        <h3 id="font-heading">正文字体</h3>
        <div class="font-choices">
          <button
            v-for="(font, index) in fonts"
            :key="index"
            class="choice"
            type="button"
            :aria-pressed="store.config.font === index"
            @click="store.config.font = index"
          >
            {{ font }}</button
          ><button
            class="choice"
            type="button"
            :aria-pressed="store.config.font === -1"
            @click="setCustomFont"
          >
            自定义字体
          </button>
        </div>
        <label class="custom-font-label" for="custom-font-name">字体名称</label>
        <div class="custom-font">
          <input
            id="custom-font-name"
            v-model="customFontName"
            type="text"
            placeholder="输入设备上已安装的字体名称"
            @keydown.enter.prevent="setCustomFont"
          /><button class="choice" type="button" @click="setCustomFont">
            应用</button
          ><button class="choice" type="button" @click="loadFontFromURL">
            网络下载
          </button>
        </div>
        <p class="setting-hint">
          填写完整字体名称后应用，也可以从网络下载字体。
        </p>
      </section>
      <section class="settings-section" aria-labelledby="layout-heading">
        <h3 id="layout-heading">字号与排版</h3>
        <div class="setting-row">
          <span>标题字号</span>
          <ReadingNumberInput v-model="store.config.titleFontSize" label="标题字号" unit="px"
            :min="readingLimits.titleFontSize[0]" :max="readingLimits.titleFontSize[1]" :step="2" :precision="0" />
        </div>
        <div class="setting-row">
          <span>标题粗细</span>
          <ReadingNumberInput v-model="store.config.titleFontWeight" label="标题粗细"
            :min="readingLimits.fontWeight[0]" :max="readingLimits.fontWeight[1]" :step="100" :precision="0" />
        </div>
        <div class="setting-row">
          <span>正文粗细</span>
          <ReadingNumberInput v-model="store.config.fontWeight" label="正文粗细"
            :min="readingLimits.fontWeight[0]" :max="readingLimits.fontWeight[1]" :step="100" :precision="0" />
        </div>
        <p class="setting-hint">粗细 400 为常规，700 为粗体，实际效果取决于当前字体。</p>
        <div class="setting-row">
          <span>字体大小</span
          ><ReadingNumberInput
            v-model="store.config.fontSize"
            label="字体大小"
            unit="px"
            :min="readingLimits.fontSize[0]"
            :max="readingLimits.fontSize[1]"
            :step="2"
            :precision="0"
          />
        </div>
        <div class="setting-row">
          <span>段评字号</span
          ><ReadingNumberInput
            v-model="store.config.reviewFontSize"
            label="段评字号"
            unit="px"
            :min="readingLimits.reviewFontSize[0]"
            :max="readingLimits.reviewFontSize[1]"
            :step="1"
            :precision="0"
          />
        </div>
        <div class="setting-row">
          <span>段评字距</span
          ><ReadingNumberInput
            v-model="store.config.reviewLetterSpacing"
            label="段评字距"
            unit="em"
            :min="readingLimits.letter[0]"
            :max="readingLimits.letter[1]"
            :step="0.01"
            :precision="2"
          />
        </div>
        <div class="setting-row">
          <span>字距</span
          ><ReadingNumberInput
            v-model="store.config.spacing.letter"
            label="字距"
            :min="readingLimits.letter[0]"
            :max="readingLimits.letter[1]"
            :step="0.01"
            :precision="2"
          />
        </div>
        <div class="setting-row">
          <span>行距</span
          ><ReadingNumberInput
            v-model="store.config.spacing.line"
            label="行距"
            :min="readingLimits.line[0]"
            :max="readingLimits.line[1]"
            :step="0.1"
            :precision="1"
          />
        </div>
        <div class="setting-row">
          <span>段距</span
          ><ReadingNumberInput
            v-model="store.config.spacing.paragraph"
            label="段距"
            :min="readingLimits.paragraph[0]"
            :max="readingLimits.paragraph[1]"
            :step="0.1"
            :precision="1"
          />
        </div>
        <div v-if="!store.miniInterface" class="setting-row">
          <span>页面宽度</span
          ><ReadingNumberInput
            v-model="store.config.readWidth"
            label="页面宽度"
            unit="px"
            :min="readingLimits.readWidth[0]"
            :max="readingLimits.readWidth[1]"
            :step="160"
            :precision="0"
          />
        </div>
        <div class="setting-row">
          <span>翻页速度</span
          ><ReadingNumberInput
            v-model="store.config.jumpDuration"
            label="翻页速度"
            unit="ms"
            :min="readingLimits.jumpDuration[0]"
            :max="readingLimits.jumpDuration[1]"
            :step="100"
            :precision="0"
          />
        </div>
        <div class="setting-row">
          <span>无限加载</span>
          <div class="font-choices">
            <button
              class="choice"
              type="button"
              :aria-pressed="!store.config.infiniteLoading"
              @click="store.config.infiniteLoading = false"
            >
              关闭</button
            ><button
              class="choice"
              type="button"
              :aria-pressed="store.config.infiniteLoading"
              @click="store.config.infiniteLoading = true"
            >
              开启
            </button>
          </div>
        </div>
      </section>
      <section class="settings-section connection-section">
        <div>
          <h3>连接与令牌</h3>
          <p class="setting-hint">管理阅读服务地址与当前标签页的认证令牌</p>
        </div>
        <button class="choice" type="button" @click="openConnection">
          设置
        </button>
      </section>
    </div>
    <footer>
      <button class="reset-settings" type="button" @click="restoreDefaults">
        恢复阅读默认设置
      </button>
    </footer>
  </div>
</template>

<script setup lang="ts">
import {
  resolveReadingTheme,
  readingThemeVariables,
} from '../config/themeConfig'
import API from '@api'
import { useDebounceFn } from '@vueuse/shared'
import { normalizeReadingConfig, readingLimits } from '@/utils/readingConfig'
import { useConnectionStore } from '@/store'
import ReadingNumberInput from './ReadingNumberInput.vue'
import ReadingColorInput from './ReadingColorInput.vue'
import { loadReadingFont } from '@/utils/readingFont'
const emit = defineEmits<{ close: [] }>()
const store = useBookStore()
const connection = useConnectionStore()
const openConnection = () => {
  connection.authSettingsVisible = true
  emit('close')
}
const saveConfigDebounce = useDebounceFn(
  () => API.saveReadConfig(store.config),
  500,
)
watch(
  () => store.config,
  () => saveConfigDebounce(),
  { deep: 2 },
)
const restoreDefaults = async () => {
  try {
    await ElMessageBox.confirm(
      '仅恢复阅读主题、字体、字号、宽度与排版设置，不会清除书架或凭证。',
      '恢复阅读默认设置',
      { confirmButtonText: '恢复', cancelButtonText: '取消', type: 'warning' },
    )
    store.setConfig(normalizeReadingConfig())
    customFontName.value = ''
  } catch {
    /* 用户取消 */
  }
}
const onEscape = (event: KeyboardEvent) => {
  if (event.key === 'Escape') emit('close')
}
onMounted(() => window.addEventListener('keydown', onEscape))
onUnmounted(() => window.removeEventListener('keydown', onEscape))
const themeColors = [
  '#faf5eb',
  '#f5eacc',
  '#e6f2e6',
  '#e4f1f5',
  '#f5e4e4',
  '#e0e0e0',
  '#252525',
]
const themeNames = ['纸白', '暖黄', '护眼绿', '浅蓝', '浅粉', '浅灰', '夜间']
const popupTheme = computed(() => {
  const resolved = resolveReadingTheme(store.config)
  return {
    background: resolved.surface,
    color: resolved.text,
    ...readingThemeVariables(resolved),
    '--reading-border': resolved.isNight ? '#ffffff33' : '#00000026',
    '--reading-control-bg': resolved.isNight ? '#ffffff08' : '#ffffff40',
    '--reading-hover-bg': resolved.isNight ? '#ffffff14' : '#00000008',
  }
})
const fonts = ['雅黑', '宋体', '楷书']
const customFontName = ref(store.config.customFontName)
let fontDownload: AbortController | undefined
onUnmounted(() => {
  fontDownload?.abort()
  fontDownload = undefined
})
const setCustomFont = () => {
  if (!customFontName.value.trim()) {
    ElMessage.warning('请先填写字体名称')
    return
  }
  store.config.font = -1
  store.config.customFontName = customFontName.value.trim()
}
// 保留网络字体加载，下载成功后再切换正文使用的字体。
const loadFontFromURL = () => {
  if (!customFontName.value.trim()) {
    ElMessage.warning('请先填写字体名称')
    return
  }
  const downloadName = customFontName.value.trim()
  fontDownload?.abort()
  const controller = new AbortController()
  fontDownload = controller
  const current = () => fontDownload === controller && !controller.signal.aborted
  ElMessageBox.prompt('请输入字体网络链接（超过512KiB仅支持TTF/OTF卡片字体；不支持、受限或超出预算时卡片使用系统字体）', '下载字体', {
    confirmButtonText: '确定',
    cancelButtonText: '取消',
    inputPattern: /^https?:.+$/,
    inputErrorMessage: 'url 形式不正确',
    beforeClose: (action, instance, done) => {
      if (action !== 'confirm') {
        controller.abort()
        if (fontDownload === controller) fontDownload = undefined
        done()
        return
      }
      if (instance.confirmButtonLoading || !current()) return
      instance.confirmButtonLoading = true
      instance.confirmButtonText = '下载中……'
      loadReadingFont(downloadName, instance.inputValue, { signal: controller.signal })
        .then(() => {
          if (!current()) return
          instance.confirmButtonLoading = false
          store.config.font = -1
          store.config.customFontName = downloadName
          ElMessage.info('字体加载成功！')
          fontDownload = undefined
          done()
        })
        .catch(error => {
          if (!current()) return
          instance.confirmButtonLoading = false
          instance.confirmButtonText = '确定'
          ElMessage.error(error instanceof Error ? error.message : '下载失败，请检查您输入的 url')
        })
    },
  }).catch(() => {
    controller.abort()
    if (fontDownload === controller) fontDownload = undefined
  })
}
</script>

<style scoped>
.settings-wrapper {
  box-sizing: border-box;
  width: min(520px, calc(100vw - 32px));
  /* 旧版华为浏览器不识别 dvh，先保留可滚动的视口高度约束。 */
  max-height: calc(100vh - 32px);
  max-height: calc(100dvh - 32px);
  display: flex;
  flex-direction: column;
  padding: 24px;
  border-radius: 16px;
  text-align: left;
  overflow: hidden;
  font:
    14px/1.5 system-ui,
    'Microsoft YaHei',
    sans-serif;
}
h2,
h3,
p {
  margin: 0;
}
.settings-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-shrink: 0;
  padding-bottom: 20px;
}
h2 {
  font-size: 20px;
  font-weight: 600;
}
.settings-title p,
.setting-hint {
  font-size: 12px;
  margin-top: 4px;
  line-height: 1.6;
}
.settings-close {
  border: 0;
  background: transparent;
  color: inherit;
  font-size: 24px;
  min-width: 40px;
  min-height: 40px;
  cursor: pointer;
  border-radius: 10px;
}
.setting-list {
  min-height: 0;
  overflow: auto;
  scrollbar-gutter: stable;
  /* 为外扩 4px 的选中圈和键盘焦点框留空间，负外边距保持内容对齐。 */
  margin: -4px;
  padding: 4px 8px 4px 4px;
}
.settings-section {
  padding: 20px 0;
  border-top: 1px solid var(--reading-border);
}
h3 {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 12px;
}
.theme-list,
.font-choices,
.color-fields {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  align-items: center;
}
.theme-item {
  flex: 0 0 36px;
  height: 36px;
  border: 1px solid var(--reading-border);
  border-radius: 50%;
  cursor: pointer;
  color: #285e9e;
}
.theme-item:last-child {
  color: #8bbcff;
}
.theme-item[aria-pressed='true'] {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
}
.choice,
.reset-settings {
  min-height: 40px;
  padding: 8px 12px;
  border: 1px solid var(--reading-border);
  border-radius: 10px;
  font: inherit;
  color: inherit;
  background: var(--reading-control-bg);
  cursor: pointer;
}
.choice[aria-pressed='true'] {
  border-color: var(--el-color-primary);
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
button:hover {
  background-color: var(--reading-hover-bg);
}
button:focus-visible,
input:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
}
.setting-row {
  display: grid;
  grid-template-columns: minmax(80px, 1fr) minmax(0, 220px);
  gap: 12px;
  align-items: center;
  margin-top: 12px;
}
.custom-theme-row {
  margin-top: 16px;
}
.custom-theme-row > .choice {
  margin-bottom: 16px;
}
.color-fields {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 12px;
  width: 100%;
}
.custom-font-label {
  display: block;
  margin: 16px 0 8px;
  font-size: 12px;
}
.custom-font {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.custom-font input {
  flex: 1 1 180px;
  width: 0;
  min-width: 0;
  min-height: 40px;
  box-sizing: border-box;
  padding: 8px 12px;
  border: 1px solid var(--reading-border);
  border-radius: 10px;
  background: var(--reading-control-bg);
  color: inherit;
  font: inherit;
}
.connection-section {
  display: flex;
  gap: 16px;
  align-items: center;
  justify-content: space-between;
}
.connection-section h3 {
  margin-bottom: 0;
}
.connection-section button {
  flex-shrink: 0;
}
footer {
  flex-shrink: 0;
  padding-top: 16px;
  border-top: 1px solid var(--reading-border);
}
.reset-settings {
  width: 100%;
}
@media (max-width: 400px) {
  .settings-wrapper {
    padding: 16px;
  }
  .setting-row {
    grid-template-columns: minmax(70px, 1fr) minmax(0, 190px);
    gap: 8px;
  }
  .theme-list {
    gap: 10px;
  }
}
</style>
