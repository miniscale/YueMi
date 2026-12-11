<script setup lang="ts">
import { ref, computed, watch, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import ajax from '@/api/axios'
import ReviewCardPreview from '@/components/ReviewCardPreview.vue'
import ReviewCardColorField from '@/components/ReviewCardColorField.vue'
import { decodeSnapshot, encodeSnapshot, validateSnapshot, encodeSettingsForExport, decodeImportedSettings, MAX_SETTINGS_BYTES, type ReviewCardSnapshot } from '@/utils/reviewCardSettings'
import { templateKeysForKind, typographyForKind } from '@/utils/reviewCardFields'
import { defaultCardColors, defaultTextColors, defaultDividerColors } from '@/utils/reviewCardColors'
import { resolveAvatarGeometry } from '@/utils/reviewCardPreview'

const openAuthSettings = () => window.dispatchEvent(new Event('legado:open-auth-settings'))
// snapshot 始终是页面草稿；original 用于判断是否偏离最近一次成功读写的基线。
const snapshot = ref<ReviewCardSnapshot | null>(null)
const original = ref('')
// 单独记录模板基线：只有模板样式变化时，保存才把来源标记为 Web。
const originalTemplate = ref('')
const busy = ref(false)
const error = ref('')
const message = ref('')
const router = useRouter()
const autoSave = ref(false)
const autoSavePaused = ref(false)
const pendingLeave = ref('')
const leaveNotice = ref<HTMLElement | null>(null)
const importInput = ref<HTMLInputElement | null>(null)
// 脏草稿遇到重新读取时先询问是否丢弃；在用户作出选择前暂停自动保存。
const reloadRequested = ref(false)
let allowedLeaveTarget = ''
let autoSaveTimer: ReturnType<typeof setTimeout> | undefined
function cancelAutoSave() { clearTimeout(autoSaveTimer); autoSaveTimer = undefined }
function revealNotice() {
  nextTick(() => { leaveNotice.value?.scrollIntoView({ behavior: 'smooth', block: 'center' }); leaveNotice.value?.focus() })
}
const previewExpanded = ref(true)
const types = [ ['godReview', '神评'], ['authorReview', '作者评'], ['authorSay', '作家说'], ['chapterSay', '本章说'] ]
const labels: Record<string, string> = {
  'godReview.label': '神评标签', 'godReview.body': '神评正文',
  'authorReview.label': '作者评标签', 'authorReview.body': '作者评正文',
  'authorSay.title': '作家说标题', 'authorSay.body': '作家说正文',
  'authorSay.groupIntro': '群介绍', 'authorSay.groupName': '群名称',
  'authorSay.groupTips': '群提示', 'authorSay.groupNumber': '群号',
  'authorSay.reply': '回复', 'authorSay.footer': '页脚', 'authorSay.ribbonBadge': '角标',
  'chapterSay.title': '本章说标题', 'chapterSay.totalCount': '本章说总数',
  'chapterSay.userName': '用户名', 'chapterSay.body': '本章说正文',
  'chapterSay.time': '时间', 'chapterSay.likes': '点赞数',
}
const templateLabels = [
  { key: 'godReviewTitle', label: '神评标题', hint: '纯文字' },
  { key: 'authorReviewTitle', label: '作者评标题', hint: '纯文字' },
  { key: 'authorSayTitle', label: '作家说标题', hint: '支持 ${authorName}' },
  { key: 'chapterSayTitle', label: '本章说标题', hint: '支持 ${totalCount}' },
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
const appearanceGroup = computed(() => hasAvatar.value ? 'discussion' : 'review')
const appearanceLabel = computed(() => hasAvatar.value ? '作家说 / 本章说' : '神评 / 作者评')
const currentAppearance = computed(() => {
  const template = snapshot.value!.template
  return { paddingEm: template.paddingEm, gapEm: template.gapEm, cornerRadiusEm: template.cornerRadiusEm, ...template.appearance?.[appearanceGroup.value] }
})
function updateAppearance(key: 'paddingEm' | 'gapEm' | 'cornerRadiusEm', value: number | undefined) {
  if (!snapshot.value) return
  const template = snapshot.value.template
  const group = { ...template.appearance?.[appearanceGroup.value] }
  if (value === undefined) delete group[key]
  else group[key] = value
  template.appearance = { ...template.appearance, [appearanceGroup.value]: group }
}
// 独立头像值缺省或为 null 时继承旧版共享开关，避免旧配置在升级后改变显示效果。
const avatarVisible = computed({
  get: () => {
    const template = snapshot.value?.template
    const value = selectedKind.value === 'authorSay' ? template?.showAuthorAvatar : template?.showChapterAvatar
    return value ?? template?.showAvatar ?? true
  },
  set: (value: boolean) => {
    if (!snapshot.value) return
    if (selectedKind.value === 'authorSay') snapshot.value.template.showAuthorAvatar = value
    else if (selectedKind.value === 'chapterSay') snapshot.value.template.showChapterAvatar = value
  },
})
const currentAvatar = computed(() => resolveAvatarGeometry(snapshot.value!, selectedKind.value))
function updateAvatar(key: 'sizeDp' | 'gapDp' | 'cornerRadiusDp', value: number | undefined) {
  if (!snapshot.value || !hasAvatar.value) return
  const template = snapshot.value.template
  const kind = selectedKind.value as 'authorSay' | 'chapterSay'
  const avatar = { ...template.avatars?.[kind] }
  if (value === undefined) delete avatar[key]
  else avatar[key] = value
  template.avatars = { ...template.avatars, [kind]: avatar }
}
function updateContentSpacing(key: string, side: 'topDp' | 'bottomDp', value: number | undefined) {
  if (!snapshot.value) return
  const template = snapshot.value.template
  const spacing = { ...template.contentSpacing?.[key] }
  if (value === undefined) delete spacing[side]
  else spacing[side] = value
  template.contentSpacing = { ...template.contentSpacing, [key]: spacing }
}
type DayNightColors = { day?: string; night?: string }
function updateTextColor(key: string, value: DayNightColors) {
  if (!snapshot.value) return
  const template = snapshot.value.template
  template.textColors = { ...template.textColors, [key]: value }
}
function updateBackground(value: DayNightColors) {
  if (!snapshot.value) return
  const template = snapshot.value.template
  const pair = hasAvatar.value ? ['authorSay', 'chapterSay'] : ['godReview', 'authorReview']
  template.cardBackground = { ...template.cardBackground, ...Object.fromEntries(pair.map(kind => [kind, { ...value }])) }
}
function updateDivider(key: 'lengthRatio' | 'thicknessDp' | 'verticalSpacingDp', value: number | undefined) {
  if (!snapshot.value) return
  snapshot.value.template.divider = { ...snapshot.value.template.divider, [key]: value }
}
function updateDividerColor(value: DayNightColors) {
  if (!snapshot.value) return
  snapshot.value.template.divider = { ...snapshot.value.template.divider, color: value }
}
// 以规范化后的完整序列化值比较，统一判断所有编辑字段是否偏离手机基线。
const dirty = computed(() => !!snapshot.value && encodeSnapshot(snapshot.value) !== original.value)
const saveStatus = computed(() => busy.value ? '正在连接手机…' : !snapshot.value ? '尚未读取设置' : !dirty.value ? '已与手机同步' : autoSave.value ? autoSavePaused.value ? '实时保存已暂停，草稿未保存' : '等待实时保存…' : '有未保存的编辑')
// 读取或成功保存后重建草稿和比较基线，同时清除尚未确认的重新读取提示。
function accept(raw: string) {
  const value = decodeSnapshot(raw)
  original.value = encodeSnapshot(value)
  originalTemplate.value = JSON.stringify(value.template)
  snapshot.value = value
  reloadRequested.value = false
}
function errorMessage(value: unknown, fallback: string) {
  return value instanceof Error ? value.message : fallback
}
// 自动保存只发送完整有效的草稿；颜色/数字控件处于临时无效输入时等待用户补完。
function scheduleAutoSave() {
  cancelAutoSave()
  if (!autoSave.value || autoSavePaused.value || !dirty.value || busy.value || pendingLeave.value || reloadRequested.value) return
  // 颜色或数字还处于未完成输入状态时，不能把该草稿发送到手机。
  try { validateSnapshot(snapshot.value) } catch { return }
  autoSaveTimer = setTimeout(() => { void save() }, 700)
}
watch(snapshot, scheduleAutoSave, { deep: true })
watch([autoSave, busy, pendingLeave, reloadRequested], scheduleAutoSave)
function changeAutoSave() {
  autoSavePaused.value = false
  scheduleAutoSave()
}
// 默认不覆盖脏草稿；只有用户明确选择丢弃后才会重新读取手机快照。
async function load(discardDraft = false) {
  if (busy.value) return
  cancelAutoSave()
  if (dirty.value && !discardDraft) { reloadRequested.value = true; revealNotice(); return }
  busy.value = true; error.value = ''; message.value = ''
  // 读取失败时保留原草稿，并暂停自动保存，避免之后意外把旧草稿上传。
  autoSavePaused.value = true
  try {
    const { data } = await ajax.get('getReviewCardSettings')
    if (!data.isSuccess) throw new Error(data.errorMsg || '读取失败')
    accept(data.data)
    autoSavePaused.value = false
    message.value = '已读取手机当前设置'
  } catch (e: unknown) { error.value = errorMessage(e, '无法连接 Web 服务') }
  finally { busy.value = false }
}
// 返回是否成功，供离页流程决定能否继续；请求期间到达的新输入不能被服务器回包覆盖。
async function save(): Promise<boolean> {
  if (busy.value || !snapshot.value) return false
  cancelAutoSave()
  busy.value = true; error.value = ''; message.value = ''
  try {
    // 用提交时的序列化快照区分请求期间产生的新编辑；先校验完整草稿再发给手机。
    const submitted = encodeSnapshot(snapshot.value)
    const draft = validateSnapshot(snapshot.value)
    if (JSON.stringify(draft.template) !== originalTemplate.value) draft.styleSource = 'web'
    const { data } = await ajax.post('saveReviewCardSettings', encodeSnapshot(draft), {
      headers: { 'Content-Type': 'application/json' },
    })
    if (!data.isSuccess) throw new Error(data.errorMsg || '保存失败')
    if (encodeSnapshot(snapshot.value) === submitted) {
      accept(data.data)
    } else {
      // 控件禁用后仍可能到达较晚的输入事件，不能因此覆盖用户随后产生的新草稿。
      const newerDraft = snapshot.value
      accept(data.data)
      snapshot.value = { ...newerDraft, revision: snapshot.value!.revision }
    }
    autoSavePaused.value = false
    message.value = dirty.value ? '已保存提交时的设置，后续编辑仍待保存。' : '已保存到手机，正文卡片配置已更新'
    return true
  } catch (e: unknown) {
    autoSavePaused.value = true
    error.value = `${errorMessage(e, '保存失败')}。编辑内容已保留；请检查连接或重新读取后再保存。`
    return false
  } finally { busy.value = false }
}
// 导入内容只替换当前草稿；通过完整校验后仍暂停自动保存，让用户先检查预览再手动提交。
async function importSettings(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || !snapshot.value || busy.value) return
  cancelAutoSave()
  busy.value = true; error.value = ''; message.value = ''
  try {
    if (file.size > MAX_SETTINGS_BYTES) throw new Error('导入文件超过 128 KiB 限制')
    const imported = decodeImportedSettings(await file.text(), snapshot.value.revision)
    // 先完整校验再替换草稿；导入结果始终只供用户检查，不会自动写入手机。
    snapshot.value = imported
    autoSavePaused.value = true
    message.value = '已导入为本页草稿，尚未保存到手机。请检查预览后点击保存到手机。'
  } catch (e: unknown) { error.value = errorMessage(e, '导入失败，当前编辑未修改') }
  finally { busy.value = false }
}
// 导出的是当前编辑草稿的便携副本，不含手机版本号及连接凭据。
function exportSettings() {
  if (!snapshot.value || busy.value) return
  let url: string | undefined
  try {
    const raw = encodeSettingsForExport(snapshot.value)
    url = URL.createObjectURL(new Blob([raw], { type: 'application/json' }))
    const link = document.createElement('a')
    link.href = url; link.download = '正文卡片设置.json'
    link.click()
    message.value = '已导出当前编辑；文件不包含连接令牌和手机版本号。'
  } catch (e: unknown) { error.value = errorMessage(e, '导出失败') }
  finally { if (url) setTimeout(() => URL.revokeObjectURL(url!), 1000) }
}
const leaving = ref(false)
function continueEditing() {
  if (busy.value || leaving.value) return
  pendingLeave.value = ''; reloadRequested.value = false
}
// X/Esc 与继续编辑共用同一入口；以外部 model-value 关闭，避免过渡结束事件误清除下一次离页目标。
function closeLeaveDialog() { continueEditing() }
async function leave(saveFirst: boolean) {
  if (busy.value || leaving.value || !pendingLeave.value) return
  leaving.value = true
  try {
    if (saveFirst && dirty.value && (!await save() || dirty.value)) return
    const target = pendingLeave.value
    allowedLeaveTarget = target
    try { await router.push(target) }
    finally { allowedLeaveTarget = ''; pendingLeave.value = '' }
  } finally { leaving.value = false }
}
function beforeUnload(event: BeforeUnloadEvent) {
  if (busy.value || dirty.value) { event.preventDefault(); event.returnValue = '' }
}
// 拦截路由切换，交由弹窗的保存/放弃/继续编辑流程显式处理草稿。
onBeforeRouteLeave(to => {
  // 只放行刚确认的目标一次，导航完成前的其他路由请求仍受互斥保护。
  if (allowedLeaveTarget && allowedLeaveTarget === to.fullPath) { allowedLeaveTarget = ''; return true }
  if (leaving.value || (pendingLeave.value && busy.value)) return false
  if (!busy.value && !dirty.value) return true
  cancelAutoSave()
  pendingLeave.value = to.fullPath
  return false
})
// 切换手机服务会改变后续请求目标；存在草稿或请求时阻止切换，避免误操作另一台设备。
const beforeServiceChange = (event: Event) => {
  if (busy.value || dirty.value) {
    event.preventDefault()
    error.value = busy.value ? '正在连接手机，请等待完成后再切换服务。' : '请先保存或重新读取以放弃本页草稿，再切换服务。'
    revealNotice()
  }
}
onMounted(() => {
  window.addEventListener('beforeunload', beforeUnload)
  window.addEventListener('legado:before-service-change', beforeServiceChange)
  void load()
})
onBeforeUnmount(() => {
  cancelAutoSave()
  window.removeEventListener('beforeunload', beforeUnload)
  window.removeEventListener('legado:before-service-change', beforeServiceChange)
})
</script>

<template>
  <main class="review-settings" :class="{ 'has-preview': snapshot, 'preview-expanded': snapshot && previewExpanded }" :aria-busy="busy">
    <ReviewCardPreview v-if="snapshot" v-model:expanded="previewExpanded" v-model:kind="selectedKind" :snapshot="snapshot" />
    <header><h1>正文卡片设置</h1><router-link to="/">返回书架</router-link></header>
    <p>设置手机阅读页中的神评、作者评、作家说及本章说卡片。保存后应用到手机，实际效果以手机阅读页为准。</p>
    <section ref="leaveNotice" aria-label="连接与保存" tabindex="-1">
      <div class="actions">
        <el-button :disabled="busy" @click="openAuthSettings">连接与令牌</el-button>
        <el-button :disabled="busy" @click="load()">重新读取</el-button>
      </div>
      <p>使用手机 Web 服务的连接与令牌；配置文件只包含卡片设置。</p>
      <div class="actions">
        <el-button type="primary" :disabled="busy || !snapshot || !dirty" :loading="busy" @click="save()">保存到手机</el-button>
        <el-switch v-model="autoSave" :disabled="busy || !snapshot" active-text="实时保存" @change="changeAutoSave" />
      </div>
      <p>开启实时保存后，修改会在短暂停顿后写入手机。保存失败时暂停自动写入，编辑内容保留。</p>
      <div class="actions">
        <el-button :disabled="busy || !snapshot" @click="importInput?.click()">导入设置</el-button>
        <el-button :disabled="busy || !snapshot" @click="exportSettings">导出设置</el-button>
        <input ref="importInput" type="file" accept=".json,application/json" hidden aria-label="导入卡片设置文件" @change="importSettings" />
      </div>
      <p role="status" aria-live="polite">{{ saveStatus }}</p>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-if="message" role="status">{{ message }}</p>
      <div v-if="reloadRequested && !pendingLeave" class="leave-notice" role="alert">
        <p>重新读取会替换本页未保存的编辑。</p>
        <div class="actions">
          <el-button :disabled="busy" @click="load(true)">放弃编辑并重新读取</el-button>
          <el-button :disabled="busy" @click="continueEditing">继续编辑</el-button>
        </div>
      </div>
    </section>
    <el-dialog :model-value="!!pendingLeave" title="离开正文卡片设置" width="min(480px, calc(100vw - 32px))" append-to-body :z-index="2000" :close-on-click-modal="false" :close-on-press-escape="!busy && !leaving" :show-close="!busy && !leaving" :before-close="closeLeaveDialog">
      <p>{{ busy || leaving ? '正在处理，请等待完成后选择。' : '还有未保存的编辑，是否保存后离开？' }}</p>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-if="message" role="status">{{ message }}</p>
      <template #footer>
        <div class="leave-dialog-actions">
          <el-button type="primary" :disabled="busy || leaving" :loading="leaving" @click="leave(true)">保存并离开</el-button>
          <el-button :disabled="busy || leaving" @click="leave(false)">放弃并离开</el-button>
          <el-button :disabled="busy || leaving" @click="continueEditing">继续编辑</el-button>
        </div>
      </template>
    </el-dialog>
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
      <section><h2>卡片外观 · {{ appearanceLabel }}</h2><p>本组两种卡片共用内边距和圆角；另一组独立设置。范围 0–4 em。</p>
        <div class="appearance-grid">
          <el-form-item label="内边距（em）"><el-input-number :model-value="currentAppearance.paddingEm" :min="0" :max="4" :step="0.05" aria-label="内边距（em）" @update:model-value="updateAppearance('paddingEm', $event)" /></el-form-item>
          <el-form-item label="圆角（em）"><el-input-number :model-value="currentAppearance.cornerRadiusEm" :min="0" :max="4" :step="0.05" aria-label="圆角（em）" @update:model-value="updateAppearance('cornerRadiusEm', $event)" /></el-form-item>
        </div>
      </section>
      <section><h2>背景 · {{ appearanceLabel }}</h2><p>修改背景颜色会应用到本组两种卡片。作家说与本章说头像仍分别控制。</p>
        <el-form-item label="卡片背景颜色">
          <ReviewCardColorField :value="snapshot.template.cardBackground?.[selectedKind]" :defaults="defaultCardColors(selectedKind)" label="卡片背景" :disabled="busy" @update="updateBackground" />
        </el-form-item>
      </section>
      <section v-if="selectedKind === 'chapterSay'"><h2>评论分隔线</h2><p>长度相对于卡片内容宽度；间距在线上、线下各留相同数值。粗细为 0 时隐藏。</p>
        <div class="appearance-grid">
          <el-form-item label="长度比例（0–1）"><el-input-number :model-value="snapshot.template.divider?.lengthRatio ?? 1" :min="0" :max="1" :step="0.05" aria-label="分隔线长度比例" @update:model-value="updateDivider('lengthRatio', $event)" /></el-form-item>
          <el-form-item label="粗细（dp）"><el-input-number :model-value="snapshot.template.divider?.thicknessDp" :min="0" :max="16" :step="0.5" placeholder="默认 1px" aria-label="分隔线粗细" @update:model-value="updateDivider('thicknessDp', $event)" /></el-form-item>
          <el-form-item label="上下各留间距（dp）"><el-input-number :model-value="snapshot.template.divider?.verticalSpacingDp ?? 0" :min="0" :max="96" :step="0.5" aria-label="分隔线上下间距" @update:model-value="updateDivider('verticalSpacingDp', $event)" /></el-form-item>
        </div>
        <el-form-item label="分隔线颜色"><ReviewCardColorField :value="snapshot.template.divider?.color" :defaults="defaultDividerColors(snapshot.template.cardBackground?.chapterSay)" label="分隔线" :disabled="busy" @update="updateDividerColor" /></el-form-item>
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
        <fieldset v-if="hasAvatar" class="avatar-settings">
          <legend>{{ selectedKind === 'authorSay' ? '作家说头像' : '本章说头像' }}</legend>
          <el-switch v-model="avatarVisible" :active-text="selectedKind === 'authorSay' ? '显示作家头像' : '显示本章说用户头像'" />
          <p>两类头像分别设置。未覆盖时显示当前默认值；清空数值可恢复默认。</p>
          <div class="appearance-grid">
            <el-form-item label="头像大小（dp）"><el-input-number :model-value="currentAvatar.sizeDp" :min="8" :max="96" :step="0.5" aria-label="头像大小（dp）" @update:model-value="updateAvatar('sizeDp', $event)" /></el-form-item>
            <el-form-item label="头像与名字间距（dp）"><el-input-number :model-value="currentAvatar.gapDp" :min="0" :max="96" :step="0.5" aria-label="头像与名字间距（dp）" @update:model-value="updateAvatar('gapDp', $event)" /></el-form-item>
            <el-form-item label="头像圆角（dp）"><el-input-number :model-value="currentAvatar.cornerRadiusDp" :min="0" :max="48" :step="0.5" aria-label="头像圆角（dp）" @update:model-value="updateAvatar('cornerRadiusDp', $event)" /></el-form-item>
          </div>
        </fieldset>
        <el-form-item v-else label="内容间距（em）"><el-input-number :model-value="currentAppearance.gapEm" :min="0" :max="4" :step="0.05" aria-label="内容间距（em）" @update:model-value="updateAppearance('gapEm', $event)" /><small>神评与作者评共用；范围 0–4 em。</small></el-form-item>
        <div class="typography-list">
          <fieldset v-for="{ style, key } in visibleTypography" :key="key">
            <legend>{{ labels[String(key)] || key }}</legend>
            <label>字号 <el-input-number v-model="style.sizeSp" :min="1" :max="160" :step="0.5" :aria-label="`${labels[String(key)]}字号`" /></label>
            <label>行距倍数 <el-input-number v-model="style.lineSpacingMultiplier" :min="0.8" :max="2" :step="0.05" :aria-label="`${labels[String(key)]}行距倍数`" /></label>
            <label>段间距 <el-input-number v-model="style.paragraphSpacingDp" :min="0" :max="96" :step="0.5" :aria-label="`${labels[String(key)]}段间距`" /></label>
            <template v-if="hasAvatar && key !== 'authorSay.ribbonBadge'">
              <label>上方内容间距 <el-input-number :model-value="snapshot.template.contentSpacing?.[String(key)]?.topDp" :min="0" :max="96" :step="0.5" placeholder="默认 0" :aria-label="`${labels[String(key)]}上方内容间距`" @update:model-value="updateContentSpacing(String(key), 'topDp', $event)" /></label>
              <label>下方内容间距 <el-input-number :model-value="snapshot.template.contentSpacing?.[String(key)]?.bottomDp" :min="0" :max="96" :step="0.5" placeholder="跟随段间距" :aria-label="`${labels[String(key)]}下方内容间距`" @update:model-value="updateContentSpacing(String(key), 'bottomDp', $event)" /></label>
              <small>单位 dp，范围 0–96；清空恢复默认。前项下方与后项上方间距相加；末项不追加下方间距。段间距仍控制文字内部换段。</small>
            </template>
            <div class="text-color"><span>文字颜色</span><ReviewCardColorField :value="snapshot.template.textColors?.[String(key)]" :defaults="defaultTextColors(String(key))" :label="labels[String(key)] || String(key)" :disabled="busy" @update="updateTextColor(String(key), $event)" /></div>
          </fieldset>
        </div>
      </section>
      <el-button type="primary" :disabled="busy || !dirty" @click="save">保存到手机</el-button>
    </el-form>
  </main>
</template>

<style scoped>
.review-settings { box-sizing: border-box; max-width: 1000px; margin: auto; padding: 24px; line-height: 1.6; font-family: system-ui, -apple-system, BlinkMacSystemFont, 'Segoe UI', 'Microsoft YaHei', sans-serif; }
.review-settings.has-preview { padding-bottom: 96px; }
@media (min-width: 1100px) { .review-settings.preview-expanded { width: calc(100% - 424px); margin-right: 400px; margin-left: auto; } }
@media (max-width: 1099px) { .review-settings.preview-expanded { padding-bottom: calc(min(44vh, 380px) + 32px); } }
#editing-card-type { display: block; width: 100%; max-width: 320px; min-height: 44px; padding: 8px; margin: 8px 0; font: inherit; border: 1px solid var(--el-border-color); border-radius: 4px; background: var(--el-fill-color-blank); color: var(--el-text-color-primary); }
header { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
h1 { font-size: 24px; } h2 { font-size: 20px; }
section { margin: 24px 0; padding: 20px; border: 1px solid var(--el-border-color-lighter); border-radius: 12px; background: var(--el-bg-color); }
section h2 { margin: 0 0 8px; }
section > p { margin: 8px 0 20px; color: var(--el-text-color-regular); font-size: 14px; }
.actions { display: flex; flex-wrap: wrap; gap: 12px; margin: 16px 0; }
.leave-dialog-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 12px; }
.leave-dialog-actions :deep(.el-button) { margin: 0; }
.avatar-settings { margin-bottom: 16px; }
.text-color { border-top: 1px solid var(--el-border-color-lighter); margin-top: 16px; padding-top: 12px; font-size: 13px; }
.el-form-item { min-width: 0; }
:deep(.el-switch) { height: auto; min-height: 40px; }
:deep(.el-switch__label) { height: auto; white-space: normal; }
:deep(.el-checkbox) { max-width: 100%; height: auto; min-height: 40px; }
:deep(.el-checkbox__label) { white-space: normal; }
.appearance-grid, .typography-list { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 280px), 1fr)); gap: 16px; }
small { display: block; width: 100%; line-height: 1.8; font-size: 13px; }
:deep(.el-checkbox__input.is-checked + .el-checkbox__label), :deep(.el-switch__label.is-active) { color: var(--el-text-color-primary); }
fieldset { min-width: 0; border: 1px solid var(--el-border-color); border-radius: 8px; padding: 16px; }
fieldset label { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin: 8px 0; }
@media (max-width: 480px) {
  .review-settings { padding: 16px; }
  header { align-items: flex-start; }
  header h1 { font-size: 22px; margin-top: 0; }
  header a { flex-shrink: 0; }
  section { padding: 16px; margin: 16px 0; }
  fieldset { padding: 12px; }
  .appearance-grid, .typography-list { grid-template-columns: minmax(0, 1fr); }
  fieldset label { font-size: 14px; }
  :deep(.el-input-number) { max-width: 100%; }
}
</style>
