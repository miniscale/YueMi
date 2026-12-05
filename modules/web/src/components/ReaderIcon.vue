<template>
  <svg class="reader-icon" viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" role="img" :aria-label="labels[name]">
    <path :d="paths[name]" />
  </svg>
</template>

<script setup lang="ts">
// 路径图标不依赖字体文件，切换阅读字体或自定义字体时不会变成空白。
defineProps<{ name: keyof typeof paths }>()
const paths = {
  catalog: 'M8 5h13M8 12h13M8 19h13M3 5h.01M3 12h.01M3 19h.01',
  settings: 'M4 6h16M4 12h16M4 18h16M8 3v6M16 9v6M10 15v6',
  shelf: 'M4 4h4v16H4zM10 4h4v16h-4zM16 5l3-1 4 15-3 1z',
  top: 'M5 4h14M12 20V8M7 13l5-5 5 5',
  bottom: 'M5 20h14M12 4v12M7 11l5 5 5-5',
  previous: 'M15 5l-7 7 7 7',
  next: 'M9 5l7 7-7 7',
} as const
const labels = { catalog: '目录', settings: '设置', shelf: '书架', top: '顶部', bottom: '底部', previous: '上一章', next: '下一章' }
</script>

<style scoped>
.reader-icon { display: block; flex: none; }
</style>
