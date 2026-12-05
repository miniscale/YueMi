<script setup lang="ts">
const props = defineProps<{
  modelValue: number
  min: number
  max: number
  step: number
  precision: number
  label: string
  unit?: string
}>()
const emit = defineEmits<{ 'update:modelValue': [value: number] }>()
function update(value: number) {
  const bounded = Math.min(props.max, Math.max(props.min, value))
  emit('update:modelValue', Number(bounded.toFixed(props.precision)))
}
function commit(event: Event) {
  const input = event.target as HTMLInputElement
  const value = input.value.trim() === '' ? NaN : Number(input.value)
  if (Number.isFinite(value)) update(value)
  // 清空或非法输入只恢复显示，避免将空字符串误存为 0。
  input.value = (
    Number.isFinite(value)
      ? Number(
          Math.min(props.max, Math.max(props.min, value)).toFixed(
            props.precision,
          ),
        )
      : props.modelValue
  ).toFixed(props.precision)
}
</script>

<template>
  <div class="number-editor">
    <button
      type="button"
      :aria-label="`减小${label}`"
      :disabled="modelValue <= min"
      @click="update(modelValue - step)"
    >
      −
    </button>
    <label class="number-value">
      <input
        type="number"
        :aria-label="label"
        :value="modelValue.toFixed(precision)"
        :min="min"
        :max="max"
        :step="step"
        @change="commit"
        @keydown.enter.prevent="commit"
      />
      <span v-if="unit" class="number-unit">{{ unit }}</span>
    </label>
    <button
      type="button"
      :aria-label="`增大${label}`"
      :disabled="modelValue >= max"
      @click="update(modelValue + step)"
    >
      ＋
    </button>
  </div>
</template>

<style scoped>
.number-editor {
  display: flex;
  align-items: center;
  min-width: 0;
  border: 1px solid var(--reading-border);
  border-radius: 10px;
  overflow: hidden;
  background: var(--reading-control-bg);
}
button {
  flex: 0 0 40px;
  height: 40px;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 20px;
  cursor: pointer;
}
button:disabled {
  opacity: 0.35;
  cursor: default;
}
button:not(:disabled):hover {
  background: var(--reading-hover-bg);
}
.number-value {
  display: flex;
  flex: 1;
  align-items: center;
  min-width: 0;
  border-inline: 1px solid var(--reading-border);
}
input {
  width: 100%;
  min-width: 0;
  height: 40px;
  box-sizing: border-box;
  padding: 0 4px;
  border: 0;
  background: transparent;
  color: inherit;
  text-align: center;
  font: inherit;
  font-variant-numeric: tabular-nums;
  appearance: textfield;
}
input::-webkit-inner-spin-button,
input::-webkit-outer-spin-button {
  appearance: none;
  margin: 0;
}
.number-unit {
  padding-right: 8px;
  font-size: 12px;
}
input:focus-visible,
button:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}
</style>
