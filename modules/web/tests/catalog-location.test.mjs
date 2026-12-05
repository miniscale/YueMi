import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'

// 使用真实定位函数，模拟浏览器合并程序滚动、未发送原生scroll的路径。
test('explicit catalog location synchronizes the virtual range even without a native scroll event', async () => {
  const source = await readFile(new URL('../src/components/PopCatalog.vue', import.meta.url), 'utf8')
  const body = source.match(/const locateCurrentChapter = async \(\) => \{([\s\S]*?)\n\}/)?.[1]
  assert.ok(body)
  let offset = 0, renderedIndex = 0, events = 0
  const list = {
    scrollToIndex(index) { offset = index * 40 },
    $el: { dispatchEvent(event) { assert.equal(event.type, 'scroll'); renderedIndex = offset / 40; events++; return true } },
  }
  const context = vm.createContext({ nextTick: async () => {}, virtualListRef: { value: list }, virtualListIndex: { value: 83 }, Event })
  const locate = vm.runInContext(`(async () => {${body}\n})`, context)
  await locate()
  assert.equal(offset, 3320)
  assert.equal(renderedIndex, 83)
  assert.equal(events, 1)
  // 没有再次触发定位动作时，手动滚动仍保持自己的区间。
  offset = 0; renderedIndex = 0
  await Promise.resolve()
  assert.equal(renderedIndex, 0)
  assert.equal(events, 1)
})
