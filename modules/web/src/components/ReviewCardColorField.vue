<script setup lang="ts">
import { previewColor } from '@/utils/reviewCardPreview'

type Colors = { day?: string; night?: string }
const props = defineProps<{ value?: Colors; label: string; disabled?: boolean }>()
const emit = defineEmits<{ update: [value: Colors] }>()
const modes = [{ key: 'day', label: '日间' }, { key: 'night', label: '夜间' }] as const
// 颜色文本可暂时不完整；留空代表删除该模式的覆盖值并回退默认色。
function update(mode: 'day' | 'night', value: string) {
  const next = { ...props.value }
  if (value.trim()) next[mode] = value.trim()
  else delete next[mode]
  emit('update', next)
}
// 原生取色器只接受六位 RGB；八位 Android 颜色先转换并去掉 alpha，非法文本时显示中性占位色。
function pickerValue(mode: 'day' | 'night') {
  return previewColor(props.value, mode)?.slice(0, 7) || '#808080'
}
// HTML 取色器不支持透明度：若原值是有效 AARRGGBB，则保留其 alpha，只替换新选中的 RGB。
function pick(mode: 'day' | 'night', value: string) {
  const current = props.value?.[mode]
  update(mode, current?.length === 9 && previewColor(props.value, mode) ? `#${current.slice(1, 3)}${value.slice(1)}` : value)
}
</script>

<template>
  <div class="color-field" role="group" :aria-label="label">
    <label v-for="mode in modes" :key="mode.key" class="color-mode">
      <span>{{ mode.label }}</span>
      <span class="color-inputs">
        <input type="color" :value="pickerValue(mode.key)" :aria-label="`${label}${mode.label}取色`" :disabled="disabled" @input="pick(mode.key, ($event.target as HTMLInputElement).value)">
        <input type="text" :value="value?.[mode.key] || ''" placeholder="跟随默认" :aria-label="`${label}${mode.label}颜色`" :disabled="disabled" :aria-invalid="!!value?.[mode.key] && !previewColor(value, mode.key)" spellcheck="false" @input="update(mode.key, ($event.target as HTMLInputElement).value)">
      </span>
    </label>
    <small>留空跟随默认 · #RRGGBB / #AARRGGBB（透明度在前）</small>
  </div>
</template>

<style scoped>
.color-field { width: 100%; min-width: 0; }
.color-mode { display: grid; grid-template-columns: 36px minmax(0, 1fr); align-items: center; gap: 8px; margin: 8px 0; font-size: 13px; }
.color-inputs { display: flex; gap: 8px; min-width: 0; }
input { box-sizing: border-box; min-height: 40px; border: 1px solid var(--el-border-color); border-radius: 6px; background: var(--el-fill-color-blank); color: var(--el-text-color-primary); }
input[type=color] { width: 44px; flex-shrink: 0; padding: 4px; cursor: pointer; }
input[type=text] { width: 100%; min-width: 0; padding: 8px 10px; font: inherit; font-family: monospace; }
input[aria-invalid=true] { border-color: var(--el-color-danger); }
input:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
input:disabled { opacity: 0.6; cursor: not-allowed; }
small { display: block; font-size: 12px; line-height: 1.7; color: var(--el-text-color-regular); }
@media (max-width: 480px) { input { min-height: 44px; } }
</style>
