<template>
  <el-input
    id="source-json"
    v-model="sourceString"
    type="textarea"
    placeholder="这里输出序列化的JSON数据,可直接导入'阅读'APP"
    :rows="30"
    @input="store.editTabValid = false"
    @change="update"
    style="margin-bottom: 4px"
  ></el-input>
  <p v-if="jsonError" role="alert">{{ jsonError }}</p>
</template>
<script setup lang="ts">
import { useSourceStore } from '@/store'

const store = useSourceStore()
const sourceString = ref('')
const jsonError = ref('')
const update = (string: string) => {
  try {
    if (!store.changeEditTabSource(JSON.parse(string))) throw new Error(store.sourceEditError)
    jsonError.value = ''
  } catch (error) {
    store.editTabValid = false
    jsonError.value = error instanceof Error ? error.message : '粘贴的源格式错误'
  }
}

watchEffect(async () => {
  const source = store.editTabSource
  if (Object.keys(source).length > 0) {
    sourceString.value = JSON.stringify(source, null, 4)
  } else {
    sourceString.value = ''
  }
})
</script>
<style lang="scss" scoped>
:deep(.el-input) {
  width: 100%;
}
:deep(#source-json) {
  height: calc(100vh - 50px);
}
</style>
