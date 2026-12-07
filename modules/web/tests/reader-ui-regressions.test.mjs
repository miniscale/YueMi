import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'
import ts from 'typescript'
import { ref, computed, watchEffect, watch, effectScope, nextTick } from 'vue'
import { renderChapterImages } from '../src/utils/paragraphReview.js'

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8')
const shelf = read('../src/views/BookShelf.vue')
function shelfHarness(storage = new Map(), response = { data: { isSuccess: true, data: [{ groupId: '-1', bookUrls: ['a', 'b'] }, { groupId: '8', bookUrls: ['b'] }] } }) {
  const scope = effectScope()
  const context = vm.createContext({
    ref, computed, watchEffect, watch,
    API: { getBookShelfGroups: async () => response },
    sessionStorage: { getItem: key => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) },
    localStorage: { getItem: () => null }, location: { origin: 'http://reader.test' }, URL,
    books: ref([]), shelf: ref([{ bookUrl: 'a', name: '甲', author: '' }, { bookUrl: 'b', name: '乙', author: '' }]),
    isSearching: ref(false), searchWord: ref(''),
  })
  const script = shelf.slice(shelf.indexOf('const groups ='), shelf.indexOf('//搜索在线书籍'))
  scope.run(() => vm.runInContext(ts.transpile(script, { target: ts.ScriptTarget.ES2020 }) + '\nglobalThis.state = { selectedGroup, loadGroups }', context))
  return { ...context, stop: () => scope.stop() }
}
const flush = async () => { await new Promise(resolve => setImmediate(resolve)); await nextTick() }

test('returning from reading restores the last shelf group instead of selecting all', async t => {
  const storage = new Map()
  const first = shelfHarness(storage); t.after(first.stop)
  await flush(); first.state.selectedGroup.value = '8'; await nextTick(); first.stop()
  const returned = shelfHarness(storage); t.after(returned.stop)
  await flush()
  assert.equal(returned.state.selectedGroup.value, '8')
  assert.deepEqual(returned.books.value.map(book => book.bookUrl), ['b'])
})

test('a temporary group request failure does not erase the remembered selection', async t => {
  const storage = new Map()
  const first = shelfHarness(storage); t.after(first.stop)
  await flush(); first.state.selectedGroup.value = '8'; await nextTick(); first.stop()
  const failed = shelfHarness(storage, { data: { isSuccess: false } }); t.after(failed.stop)
  await flush(); failed.stop()
  const returned = shelfHarness(storage); t.after(returned.stop); await flush()
  assert.equal(returned.state.selectedGroup.value, '8')
})

test('retrying groups in the same shelf restores the remembered selection', async t => {
  const storage = new Map([['legado.shelf.group:http://reader.test', '8']])
  const response = { data: { isSuccess: false } }
  const failed = shelfHarness(storage, response); t.after(failed.stop)
  await flush()
  response.data = { isSuccess: true, data: [{ groupId: '-1', bookUrls: ['a', 'b'] }, { groupId: '8', bookUrls: ['b'] }] }
  await failed.state.loadGroups(); await nextTick()
  assert.equal(failed.state.selectedGroup.value, '8')
  assert.equal(storage.get('legado.shelf.group:http://reader.test'), '8')
})

test('mobile toolbar positions stay on screen instead of inheriting desktop centering', () => {
  const chapter = read('../src/views/BookChapter.vue')
  const script = chapter.slice(chapter.indexOf('const leftBarTheme ='), chapter.indexOf('// 视口变化只更新布局'))
  const context = vm.createContext({ computed, popupColor: ref(''), readingViewportWidth: ref(390), viewportWidth: ref(390), actualReadWidth: ref(390), miniInterface: ref(true), showToolBar: ref(true) })
  vm.runInContext(ts.transpile(script, { target: ts.ScriptTarget.ES2020 }) + '\nglobalThis.position = {leftBarTheme, rightBarTheme}', context)
  assert.equal(context.position.leftBarTheme.value.left, '0px')
  assert.equal(context.position.rightBarTheme.value.right, '0px')
})

test('reader resize agrees with the CSS mobile boundary at 775, 776 and 777px', () => {
  const chapter = read('../src/views/BookChapter.vue')
  const script = chapter.slice(chapter.indexOf('const onResize ='), chapter.indexOf('// 顶部底部跳转'))
  for (const width of [775, 776, 777]) {
    let mini
    const context = vm.createContext({ window: { innerWidth: width }, viewportWidth: ref(0), store: { setMiniInterface: value => { mini = value } } })
    vm.runInContext(ts.transpile(script, { target: ts.ScriptTarget.ES2020 }) + '\nonResize()', context)
    assert.equal(mini, width <= 776, `mobile boundary at ${width}px`)
  }
})

test('native comment SVG text uses the selected reading family', () => {
  const payload = Buffer.from(JSON.stringify({ v: 1, kind: 'godReview', paragraphId: '1', text: '神评正文' })).toString('base64')
  const html = renderChapterImages(`<img src='native://review,{"nativeCard":"${payload}"}'>`, x => x, 'KaiTi, serif')
  const url = /src="([^"]+)"/.exec(html)[1].replaceAll('&amp;', '&')
  const svg = decodeURIComponent(url.slice(url.indexOf(',') + 1))
  assert.match(svg, /font-family="KaiTi, serif"/)
})

test('reader controls use visible SVG icons independently of any font face', () => {
  const chapter = read('../src/views/BookChapter.vue')
  assert.doesNotMatch(chapter, /class="iconfont"|&#589\d+;/)
  assert.equal((chapter.match(/<ReaderIcon\b/g) ?? []).length, 7)
})

test('opening paragraph reviews reserves a reading pane and supports a small-screen split', () => {
  const chapter = read('../src/views/BookChapter.vue')
  assert.match(chapter, /'review-open':\s*!!activeReview/)
  assert.match(chapter, /readingViewportWidth/)
  assert.match(chapter, /\.chapter-wrapper\.review-stacked \.read-bar \{ bottom: 48vh; bottom: 48dvh; \}/)
})

test('reader panels retain viewport constraints when dynamic viewport units are unsupported', () => {
  let checked = 0
  for (const path of ['../src/components/ReadSettings.vue', '../src/views/BookChapter.vue']) {
    const styles = [...read(path).matchAll(/<style[^>]*>([\s\S]*?)<\/style>/g)]
      .map(match => match[1]).join('\n').replace(/\/\*[\s\S]*?\*\//g, '')
    for (const block of styles.matchAll(/\{([^{}]*)\}/g)) {
      const declarations = block[1].split(';').map(value => value.trim()).filter(Boolean)
      declarations.forEach((value, index) => {
        if (!/\d+dvh/.test(value)) return
        assert.equal(declarations[index - 1], value.replaceAll('dvh', 'vh'), `${path}: ${value}`)
        checked++
      })
    }
  }
  assert.equal(checked, 7)
})

test('catalog exposes an explicit current-chapter action without snapping on every update', () => {
  const catalog = read('../src/components/PopCatalog.vue')
  assert.match(catalog, /@click="locateCurrentChapter"/)
  assert.match(catalog, /定位当前章节/)
  assert.doesNotMatch(catalog, /onUpdated\(/)
})
