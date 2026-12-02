<script setup lang="ts">
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import ajax from '@/api/axios'
import ReviewCardPreview from '@/components/ReviewCardPreview.vue'
import { decodeSnapshot, encodeSnapshot, type ReviewCardSnapshot } from '@/utils/reviewCardSettings'
import { templateKeysForKind, typographyForKind } from '@/utils/reviewCardFields'

const openAuthSettings = () => window.dispatchEvent(new Event('legado:open-auth-settings'))
const snapshot = ref<ReviewCardSnapshot | null>(null)
const original = ref('')
const originalTemplate = ref('')
const busy = ref(false)
const error = ref('')
const message = ref('')
const discard = ref(false)
const previewExpanded = ref(true)
const types = [ ['godReview', '神评'], ['authorReview', '作者评'], ['authorSay', '作者说'], ['chapterSay', '段评'] ]
const labels: Record<string, string> = {
  'godReview.label': '神评标签', 'godReview.body': '神评正文',
  'authorReview.label': '作者评标签', 'authorReview.body': '作者评正文',
  'authorSay.title': '作者说标题', 'authorSay.body': '作者说正文',
  'authorSay.groupIntro': '群介绍', 'authorSay.groupName': '群名称',
  'authorSay.groupTips': '群提示', 'authorSay.groupNumber': '群号',
  'authorSay.reply': '回复', 'authorSay.footer': '页脚', 'authorSay.ribbonBadge': '角标',
  'chapterSay.title': '段评标题', 'chapterSay.totalCount': '段评总数',
  'chapterSay.userName': '用户名', 'chapterSay.body': '段评正文',
  'chapterSay.time': '时间', 'chapterSay.likes': '点赞数',
}
const templateLabels = [
  { key: 'godReviewTitle', label: '神评标题', hint: '纯文字' },
  { key: 'authorReviewTitle', label: '作者评标题', hint: '纯文字' },
  { key: 'authorSayTitle', label: '作者说标题', hint: '支持 ${authorName}' },
  { key: 'chapterSayTitle', label: '段评标题', hint: '支持 ${totalCount}' },
  { key: 'replyCount', label: '回复入口', hint: '支持 ${replyCount}' },
  { key: 'groupNumber', label: '群号文案', hint: '支持 ${number}' },
  { key: 'reviewDetails', label: '时间与点赞', hint: '支持 ${time}、${agreeAmount}' },
  { key: 'reviewDetailsNoTime', label: '无时间时的点赞', hint: '支持 ${agreeAmount}' },
] as const
const selectedKind = ref('chapterSay')
const visibleTemplateLabels = computed(() => {
  const keys = templateKeysForKind(selectedKind.value)
  return templateLabels.filter(item => keys.includes(item.key))
})
const visibleTypography = computed(() => snapshot.value ? typographyForKind(snapshot.value.typography.items, selectedKind.value) : [])
const hasAvatar = computed(() => selectedKind.value === 'authorSay' || selectedKind.value === 'chapterSay')
const dirty = computed(() => !!snapshot.value && encodeSnapshot(snapshot.value) !== original.value)
function accept(raw: string) {
  const value = decodeSnapshot(raw)
  original.value = encodeSnapshot(value)
  originalTemplate.value = JSON.stringify(value.template)
  snapshot.value = value
  discard.value = false
}
function errorMessage(value: unknown, fallback: string) {
  return value instanceof Error ? value.message : fallback
}
async function load() {
  if (busy.value || (dirty.value && !discard.value)) return
  busy.value = true; error.value = ''; message.value = ''
  try {
    const { data } = await ajax.get('getReviewCardSettings')
    if (!data.isSuccess) throw new Error(data.errorMsg || '读取失败')
    accept(data.data)
  } catch (e: unknown) { error.value = errorMessage(e, '无法连接 Web 服务') }
  finally { busy.value = false }
}
async function save() {
  if (busy.value || !snapshot.value) return
  busy.value = true; error.value = ''; message.value = ''
  try {
    const draft = { ...snapshot.value }
    if (JSON.stringify(draft.template) !== originalTemplate.value) draft.styleSource = 'web'
    const { data } = await ajax.post('saveReviewCardSettings', encodeSnapshot(draft), {
      headers: { 'Content-Type': 'application/json' },
    })
    if (!data.isSuccess) throw new Error(data.errorMsg || '保存失败')
    accept(data.data); message.value = '已保存到手机，正文卡片配置已更新'
  } catch (e: unknown) { error.value = errorMessage(e, '保存失败，编辑内容已保留') }
  finally { busy.value = false }
}
function beforeUnload(event: BeforeUnloadEvent) {
  if (busy.value || (dirty.value && !discard.value)) { event.preventDefault(); event.returnValue = '' }
}
onBeforeRouteLeave(() => !busy.value && (!dirty.value || discard.value))
const beforeServiceChange = (event: Event) => {
  if (busy.value || (dirty.value && !discard.value)) event.preventDefault()
}
onMounted(() => {
  window.addEventListener('beforeunload', beforeUnload)
  window.addEventListener('legado:before-service-change', beforeServiceChange)
  load()
})
onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', beforeUnload)
  window.removeEventListener('legado:before-service-change', beforeServiceChange)
})
</script>

<template>
  <main class="review-settings" :class="{ 'has-preview': snapshot, 'preview-expanded': snapshot && previewExpanded }" :aria-busy="busy">
    <ReviewCardPreview v-if="snapshot" v-model:expanded="previewExpanded" v-model:kind="selectedKind" :snapshot="snapshot" />
    <header><h1>正文卡片设置</h1><router-link to="/">返回书架</router-link></header>
    <p>设置手机阅读页中的神评、作者评、作者说及段评卡片。保存后应用到手机，实际效果以手机阅读页为准。</p>
    <section aria-label="连接与保存">
      <el-button :disabled="busy" @click="openAuthSettings">连接与令牌</el-button>
      <p>Web 服务令牌现在由共用连接设置管理；此前仅在本页内存中的令牌需重新填写，不会导出到卡片配置。</p>
      <div class="actions">
        <el-button :disabled="busy || (dirty && !discard)" @click="load">重新读取</el-button>
        <el-button type="primary" :disabled="busy || !snapshot || !dirty" :loading="busy" @click="save">保存到手机</el-button>
      </div>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-if="message" role="status">{{ message }}</p>
      <p v-if="dirty">有未保存的编辑。保存失败或版本冲突时，编辑内容会保留在本页。</p>
      <el-checkbox v-if="dirty" v-model="discard" :disabled="busy">允许放弃未保存的编辑并重新读取或离开</el-checkbox>
    </section>
    <el-form v-if="snapshot" :disabled="busy" label-position="top" @submit.prevent>
      <section aria-label="选择编辑的卡片"><h2>正在编辑</h2>
        <label for="editing-card-type">卡片类型</label>
        <select id="editing-card-type" v-model="selectedKind" :disabled="busy"><option v-for="type in types" :key="type[0]" :value="type[0]">{{ type[1] }}</option></select>
        <p>只显示当前类型的设置，切换不会丢失其他类型的编辑。</p>
        <el-checkbox-group v-model="snapshot.showTypes" aria-label="当前卡片的显示状态">
          <el-checkbox :key="selectedKind" :value="selectedKind">显示此类卡片</el-checkbox>
        </el-checkbox-group>
        <el-switch v-model="snapshot.convertLegacySvg" active-text="转换旧版 SVG 卡片（所有类型共用）" />
      </section>
      <section><h2>卡片外观（共用）</h2><p>内边距、内容间距和圆角由所有类型共用，范围 0–4 em；文字大小在下方独立设置。</p>
        <div class="appearance-grid">
          <el-form-item label="内边距（em）"><el-input-number v-model="snapshot.template.paddingEm" :min="0" :max="4" :step="0.05" aria-label="内边距（em）" /></el-form-item>
          <el-form-item label="内容间距（em）"><el-input-number v-model="snapshot.template.gapEm" :min="0" :max="4" :step="0.05" aria-label="内容间距（em）" /></el-form-item>
          <el-form-item label="圆角（em）"><el-input-number v-model="snapshot.template.cornerRadiusEm" :min="0" :max="4" :step="0.05" aria-label="圆角（em）" /></el-form-item>
        </div>
        <el-switch v-if="hasAvatar" v-model="snapshot.template.showAvatar" active-text="显示头像（作者说、段评共用）" />
      </section>
      <section><h2>标题与文案</h2><p>每项最多 512 字符；保留需要的占位符，评论正文仍由书源提供。</p>
        <div class="appearance-grid">
          <el-form-item v-for="item in visibleTemplateLabels" :key="item.key" :label="item.label">
            <el-input v-model="snapshot.template[item.key]" :maxlength="512" :aria-label="item.label" />
            <small>{{ item.hint }}</small>
          </el-form-item>
        </div>
      </section>
      <section><h2>文字排版</h2><p>字号为 sp，段间距为 dp；支持小数。</p>
        <div class="typography-list">
          <fieldset v-for="{ style, key } in visibleTypography" :key="key">
            <legend>{{ labels[String(key)] || key }}</legend>
            <label>字号 <el-input-number v-model="style.sizeSp" :min="1" :max="160" :step="0.5" :aria-label="`${labels[String(key)]}字号`" /></label>
            <label>行距倍数 <el-input-number v-model="style.lineSpacingMultiplier" :min="0.8" :max="2" :step="0.05" :aria-label="`${labels[String(key)]}行距倍数`" /></label>
            <label>段间距 <el-input-number v-model="style.paragraphSpacingDp" :min="0" :max="96" :step="0.5" :aria-label="`${labels[String(key)]}段间距`" /></label>
          </fieldset>
        </div>
      </section>
      <el-button type="primary" :disabled="busy || !dirty" @click="save">保存到手机</el-button>
    </el-form>
  </main>
</template>

<style scoped>
.review-settings { box-sizing: border-box; max-width: 1000px; margin: auto; padding: 24px; line-height: 1.6; }
.review-settings.has-preview { padding-bottom: 96px; }
@media (min-width: 1100px) { .review-settings.preview-expanded { width: calc(100% - 424px); margin-right: 400px; margin-left: auto; } }
@media (max-width: 1099px) { .review-settings.preview-expanded { padding-bottom: calc(min(44vh, 380px) + 32px); } }
#editing-card-type { display: block; width: 100%; max-width: 320px; min-height: 44px; padding: 8px; margin: 8px 0; font: inherit; border: 1px solid var(--el-border-color); border-radius: 4px; }
header { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
h1 { font-size: 24px; } h2 { font-size: 20px; }
section { margin: 24px 0; padding-top: 8px; }
.actions { display: flex; gap: 12px; margin: 16px 0; }
.appearance-grid, .typography-list { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 280px), 1fr)); gap: 16px; }
small { display: block; width: 100%; line-height: 1.8; font-size: 13px; }
:deep(.el-checkbox__input.is-checked + .el-checkbox__label), :deep(.el-switch__label.is-active) { color: var(--el-text-color-primary); }
fieldset { min-width: 0; border: 1px solid var(--el-border-color); border-radius: 8px; padding: 16px; }
fieldset label { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin: 8px 0; }
@media (max-width: 480px) { .review-settings { padding: 16px; } header { align-items: flex-start; } }
</style>
