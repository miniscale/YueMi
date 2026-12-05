import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'
import ts from 'typescript'
import { ref, computed, watchEffect, watch, effectScope, nextTick } from 'vue'
import { parse } from 'vue/compiler-sfc'

const source = readFileSync(new URL('../src/views/BookShelf.vue', import.meta.url), 'utf8')
function harness(response) {
  const scope = effectScope()
  const context = vm.createContext({
    ref, computed, watchEffect, watch,
    sessionStorage: { getItem: () => null, setItem() {} },
    localStorage: { getItem: () => null }, location: { origin: 'http://reader.test' },
    API: { getBookShelfGroups: async () => response },
    books: ref([]), shelf: ref([{ bookUrl: 'a', name: '甲', author: '' }, { bookUrl: 'b', name: '乙', author: '' }]),
    isSearching: ref(false), searchWord: ref(''),
  })
  const script = source.slice(source.indexOf('const groups ='), source.indexOf('//搜索在线书籍'))
  scope.run(() => vm.runInContext(ts.transpile(script, { target: ts.ScriptTarget.ES2020 }) + '\nglobalThis.state = { groups, selectedGroup, groupLoadError, loadGroups }', context))
  return { ...context, stop: () => scope.stop() }
}
const flush = async () => { await new Promise(resolve => setImmediate(resolve)); await nextTick() }
const group = (groupId, bookUrls) => ({ groupId, groupName: groupId === '-1' ? '全部' : '自定义', order: 0, bookUrls })
const success = groups => ({ data: { isSuccess: true, data: groups } })

test('group navigation renders only service groups without injecting a second all button', () => {
  const { descriptor } = parse(source)
  const walk = node => node?.props?.some(prop => prop.type === 6 && prop.name === 'class' && prop.value?.content === 'shelf-groups')
    ? node : node?.children?.map(walk).find(Boolean)
  const nav = walk(descriptor.template.ast)
  const buttons = nav.children.filter(node => node.type === 1 && node.tag === 'el-button')
  assert.equal(buttons.length, 1, 'only the service group loop may render buttons')
  assert.ok(buttons[0].props.some(prop => prop.type === 7 && prop.name === 'for'))
})

test('hidden all group selects the first visible mobile group and filters its books', async t => {
  const h = harness(success([group('8', ['b'])]))
  t.after(h.stop)
  await flush()
  assert.equal(h.state.selectedGroup.value, '8')
  assert.deepEqual(h.books.value.map(book => book.bookUrl), ['b'])
})

test('mobile group order is preserved and removing a selection falls back to the first visible group', async t => {
  const h = harness(success([group('8', ['b']), group('-1', ['a', 'b'])]))
  t.after(h.stop)
  await flush()
  assert.deepEqual(h.state.groups.value.map(item => item.groupId), ['8', '-1'])
  h.state.selectedGroup.value = 'removed'
  await h.state.loadGroups(); await nextTick()
  assert.equal(h.state.selectedGroup.value, '8')
  h.state.selectedGroup.value = '-1'
  await nextTick()
  assert.deepEqual(h.books.value.map(book => book.bookUrl), ['a', 'b'])
})

test('group API failure retains the shelf and exposes retry instead of hiding every book', async t => {
  const h = harness({ data: { isSuccess: false, errorMsg: 'unavailable' } })
  t.after(h.stop)
  await flush()
  assert.equal(h.state.groupLoadError.value, true)
  assert.equal(h.state.selectedGroup.value, '')
  assert.deepEqual(h.books.value.map(book => book.bookUrl), ['a', 'b'])
})
