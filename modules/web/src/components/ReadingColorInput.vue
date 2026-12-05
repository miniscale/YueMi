<script setup lang="ts">
import { computed } from 'vue'
const props = defineProps<{ modelValue: string; label: string }>()
const emit = defineEmits<{ 'update:modelValue': [value: string] }>()
const rgb = computed(() => props.modelValue.slice(0, 7))
const transparency = computed(() => {
  const alpha = props.modelValue.length === 9 ? parseInt(props.modelValue.slice(7), 16) : 255
  return Math.round((255 - alpha) / 255 * 100)
})
function pick(event: Event) {
  const value = (event.target as HTMLInputElement).value
  // 改 RGB 时保留原始透明度字节，避免百分比取整产生漂移。
  emit('update:modelValue', value + props.modelValue.slice(7))
}
function updateTransparency(event: Event) {
  const target = event.target as HTMLInputElement
  if (!target.value.trim() || !Number.isFinite(Number(target.value))) {
    target.value = String(transparency.value)
    return
  }
  const value = Math.min(100, Math.max(0, Math.round(Number(target.value))))
  const alpha = Math.round((100 - value) * 255 / 100).toString(16).padStart(2, '0')
  target.value = String(value)
  emit('update:modelValue', rgb.value + alpha)
}
</script>

<template>
  <div class="reading-color" role="group" :aria-label="label">
    <label>{{ label }}<input type="color" :value="rgb" :aria-label="`${label}颜色`" @input="pick" /></label>
    <label class="alpha">透明度<input type="number" min="0" max="100" step="1" :value="transparency" :aria-label="`${label}透明度`" @change="updateTransparency" /><span>%</span></label>
  </div>
</template>

<style scoped>
.reading-color { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: center; gap: 12px; min-width: 0; }
label { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin: 0; font-size: 13px; white-space: nowrap; }
.alpha { justify-content: flex-end; gap: 6px; font-size: 12px; }
input { box-sizing: border-box; min-height: 44px; border: 1px solid var(--reading-border); border-radius: 8px; background: var(--reading-control-bg); color: inherit; font: inherit; }
input[type='color'] { width: 44px; height: 44px; flex: 0 0 44px; padding: 4px; cursor: pointer; }
input[type='number'] { width: 52px; padding: 4px; text-align: center; font-variant-numeric: tabular-nums; }
@media (max-width: 360px) { .reading-color { gap: 8px; } label { font-size: 12px; gap: 4px; } .alpha { gap: 4px; } }
input:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
</style>
