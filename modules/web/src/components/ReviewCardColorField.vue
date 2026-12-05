<script setup lang="ts">
import { previewColor } from '@/utils/reviewCardPreview'
import { defaultTextColors } from '@/utils/reviewCardColors'

type Colors = { day?: string; night?: string }
type Mode = 'day' | 'night'
const props = defineProps<{ value?: Colors; defaults?: Colors; label: string; disabled?: boolean }>()
const emit = defineEmits<{ update: [value: Colors] }>()
const modes = [{ key: 'day', label: '日间' }, { key: 'night', label: '夜间' }] as const

function defaultValue(mode: Mode) {
  return previewColor(props.defaults, mode) ? props.defaults![mode]! : defaultTextColors('godReview.body')[mode]
}
function effectiveColor(mode: Mode) {
  return previewColor(props.value, mode) ? props.value![mode]! : defaultValue(mode)
}
function rgb(color: string) {
  return color.length === 9 ? color.slice(3) : color.slice(1)
}
function pickerValue(mode: Mode) {
  return `#${rgb(effectiveColor(mode))}`
}
function alphaValue(mode: Mode) {
  const color = effectiveColor(mode)
  const alpha = color.length === 9 ? parseInt(color.slice(1, 3), 16) : 255
  return Math.round((255 - alpha) / 255 * 100)
}
// 清空只删除当前模式；发出新对象，不能修改调用者的未保存快照。
function update(mode: Mode, value: string) {
  const next = { ...props.value }
  if (value.trim()) next[mode] = value.trim()
  else delete next[mode]
  emit('update', next)
}
// RGB 编辑直接沿用原始 alpha 字节，不能把显示用的整数百分比换算回去。
function pick(mode: Mode, value: string) {
  const current = effectiveColor(mode)
  update(mode, current.length === 9 ? `#${current.slice(1, 3)}${value.slice(1)}` : value)
}
function updateAlpha(mode: Mode, value: string) {
  if (!value.trim() || !Number.isFinite(Number(value))) return
  const transparency = Math.max(0, Math.min(100, Number(value)))
  const alpha = Math.round((100 - transparency) * 255 / 100).toString(16).padStart(2, '0')
  update(mode, `#${alpha}${rgb(effectiveColor(mode))}`)
}
</script>

<template>
  <div class="color-field" role="group" :aria-label="label">
    <div v-for="mode in modes" :key="mode.key" class="color-mode" role="group" :aria-label="mode.label">
      <span class="mode-title">{{ mode.label }}</span>
      <span class="color-inputs">
        <input type="color" :value="pickerValue(mode.key)" :aria-label="`${label}${mode.label}取色`" :disabled="disabled" @input="pick(mode.key, ($event.target as HTMLInputElement).value)">
        <input type="text" :value="value?.[mode.key] || ''" :placeholder="defaultValue(mode.key)" :aria-label="`${label}${mode.label}颜色`" :disabled="disabled" :aria-invalid="!!value?.[mode.key] && !previewColor(value, mode.key)" spellcheck="false" @input="update(mode.key, ($event.target as HTMLInputElement).value)">
      </span>
      <label class="alpha-control">
        <span>透明度</span>
        <input type="number" min="0" max="100" step="1" :value="alphaValue(mode.key)" :aria-label="`${label}${mode.label}透明度`" :disabled="disabled" @input="updateAlpha(mode.key, ($event.target as HTMLInputElement).value)">
        <span>%</span>
      </label>
    </div>
    <small>留空跟随默认 · #RRGGBB / #AARRGGBB（透明度在前）</small>
  </div>
</template>

<style scoped>
.color-field { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr)); gap: 16px 24px; width: 100%; min-width: 0; container-type: inline-size; }
.color-mode { display: grid; grid-template-columns: minmax(0, 1fr) auto; grid-template-areas: "title title" "color alpha"; align-items: center; gap: 8px 12px; min-width: 0; font-size: 13px; }
.mode-title { grid-area: title; line-height: 1.7; font-weight: 500; }
.color-inputs { grid-area: color; display: flex; align-items: center; gap: 8px; min-width: 0; }
.alpha-control { grid-area: alpha; display: flex; align-items: center; gap: 4px; min-width: 0; margin: 0; color: var(--el-text-color-regular); font-size: 12px; white-space: nowrap; }
.alpha-control input { width: 52px; min-width: 44px; padding: 4px; text-align: center; font: inherit; font-variant-numeric: tabular-nums; }
input { box-sizing: border-box; min-height: 44px; border: 1px solid var(--el-border-color); border-radius: 6px; background: var(--el-fill-color-blank); color: var(--el-text-color-primary); }
input[type=color] { width: 44px; height: 44px; flex: 0 0 44px; padding: 4px; cursor: pointer; }
input[type=text] { width: 100%; min-width: 0; padding: 6px 4px; font: inherit; font-family: monospace; font-size: 12px; }
input[aria-invalid=true] { border-color: var(--el-color-danger); }
input:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
input:disabled { opacity: 0.6; cursor: not-allowed; }
small { grid-column: 1 / -1; display: block; font-size: 12px; line-height: 1.7; color: var(--el-text-color-regular); }
@container (max-width: 300px) {
  .color-mode { grid-template-areas: "title alpha" "color color"; }
}
@media (max-width: 600px) {
  .color-mode { grid-template-areas: "title alpha" "color color"; }
}
</style>
