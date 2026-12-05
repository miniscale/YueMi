import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'
import ts from 'typescript'
import { createPinia, defineStore } from 'pinia'

// 目录测试加载真实配色模块，仅替换 Node 不支持的图片资源导入。
const themeExports = {}
const themeSource = readFileSync(new URL('../src/config/themeConfig.ts', import.meta.url), 'utf8')
vm.runInNewContext(ts.transpile(themeSource, { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }), {
  exports: themeExports,
  require: name => {
    if (name.endsWith('.png')) return 'texture.png'
    throw Error(`Unexpected theme import ${name}`)
  },
})

function createHarness() {
  const requests = [], messages = []
  const modules = {
    pinia: { defineStore },
    '@api': { default: { getChapterList: url => new Promise((resolve, reject) => requests.push({ url, resolve, reject })) } },
    'element-plus/es': { ElMessage: { info: value => messages.push(value), error: value => messages.push(value) } },
    '@/utils/readingConfig': { normalizeReadingConfig: value => value || {} },
    '@/config/themeConfig': themeExports,
  }
  const source = readFileSync(new URL('../src/store/bookStore.ts', import.meta.url), 'utf8')
  const compiled = ts.transpile(source, { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 })
  const exports = {}
  vm.runInNewContext(compiled, { exports, require: name => {
    if (!(name in modules)) throw Error(`Unexpected import ${name}`)
    return modules[name]
  } })
  const store = exports.useBookStore(createPinia())
  const setBook = url => store.setReadingBook({ bookUrl: url, name: url, chapterIndex: 0, chapterPos: 0 })
  const resolve = (index, title) => requests[index].resolve({ data: { isSuccess: true, data: [{ title }], errorMsg: '' } })
  return { store, requests, messages, setBook, resolve }
}
const flush = () => new Promise(resolve => setImmediate(resolve))

test('late catalog from A cannot overwrite B', async () => {
  const { store, setBook, resolve } = createHarness()
  setBook('A'); const a = store.loadWebCatalog(store.readingBook)
  setBook('B'); const b = store.loadWebCatalog(store.readingBook)
  resolve(1, 'B章'); await b
  resolve(0, 'A章'); await a
  assert.equal(store.readingBook.bookUrl, 'B')
  assert.equal(store.catalog[0]?.title, 'B章')
})

test('cached background refresh cannot overwrite a later book', async () => {
  const { store, setBook, resolve } = createHarness()
  setBook('A'); store.catalog = [{ title: 'A缓存章' }]
  const cached = await store.loadWebCatalog(store.readingBook)
  assert.equal(cached[0]?.title, 'A缓存章')
  setBook('B'); const b = store.loadWebCatalog(store.readingBook)
  resolve(1, 'B章'); await b
  resolve(0, 'A后台章'); await flush()
  assert.equal(store.catalog[0]?.title, 'B章')
})

test('same-book overlapping requests commit only the latest result', async () => {
  const { store, setBook, resolve } = createHarness()
  setBook('A'); const old = store.loadWebCatalog(store.readingBook)
  const latest = store.loadWebCatalog(store.readingBook)
  resolve(1, '新章'); await latest
  resolve(0, '旧章'); await old
  assert.equal(store.catalog[0]?.title, '新章')
})

test('stale cached refresh failure cannot show an error for the next book', async () => {
  const { store, requests, messages, setBook, resolve } = createHarness()
  setBook('A'); store.catalog = [{ title: 'A缓存章' }]
  await store.loadWebCatalog(store.readingBook)
  setBook('B'); const b = store.loadWebCatalog(store.readingBook)
  resolve(1, 'B章'); await b
  requests[0].resolve({ data: { isSuccess: false, errorMsg: 'A目录失败' } })
  await flush()
  assert.equal(store.catalog[0]?.title, 'B章')
  assert.equal(messages.length, 0)
})

test('stale foreground business failure settles without affecting the next book', async () => {
  const { store, requests, messages, setBook, resolve } = createHarness()
  setBook('A'); const a = store.loadWebCatalog(store.readingBook)
  const settled = a.then(value => ({ value }), error => ({ error }))
  setBook('B'); const b = store.loadWebCatalog(store.readingBook)
  resolve(1, 'B章'); await b
  requests[0].resolve({ data: { isSuccess: false, errorMsg: 'A目录失败' } })
  const result = await settled
  assert.equal(result.error, undefined)
  assert.equal(result.value.length, 0)
  assert.equal(messages.length, 0)
  assert.equal(store.catalog[0]?.title, 'B章')
})

test('current foreground failure still rejects and reports its error', async () => {
  const { store, requests, messages, setBook } = createHarness()
  setBook('A'); const pending = store.loadWebCatalog(store.readingBook)
  const rejected = assert.rejects(pending, /A目录失败/)
  requests[0].resolve({ data: { isSuccess: false, errorMsg: 'A目录失败' } })
  await rejected
  assert.deepEqual(messages, ['A目录失败'])
  assert.equal(store.catalog.length, 0)
})

test('cached refresh transport rejection preserves the immediate cache', async () => {
  const { store, requests, setBook } = createHarness()
  setBook('A'); store.catalog = [{ title: 'A缓存章' }]
  const cached = await store.loadWebCatalog(store.readingBook)
  assert.equal(requests.length, 1)
  requests[0].reject(new Error('network unavailable'))
  await flush()
  assert.equal(cached, store.catalog)
  assert.equal(store.catalog[0]?.title, 'A缓存章')
})

test('same-book stale business failure settles silently after a newer request', async () => {
  const { store, requests, messages, setBook, resolve } = createHarness()
  setBook('A'); const old = store.loadWebCatalog(store.readingBook)
  const latest = store.loadWebCatalog(store.readingBook)
  resolve(1, '新章'); await latest
  const catalog = store.catalog
  requests[0].resolve({ data: { isSuccess: false, errorMsg: '旧目录失败' } })
  const chapters = await old
  assert.equal(chapters.length, 0)
  assert.equal(messages.length, 0)
  assert.equal(store.catalog, catalog)
  assert.equal(store.catalog[0]?.title, '新章')
})

test('exit invalidation silences a pending business failure and preserves the catalog', async () => {
  const { store, requests, messages, setBook } = createHarness()
  setBook('A'); const pending = store.loadWebCatalog(store.readingBook)
  store.catalog = [{ title: '保留章' }]
  const catalog = store.catalog
  store.invalidateCatalogRequests()
  requests[0].resolve({ data: { isSuccess: false, errorMsg: '退出后目录失败' } })
  const chapters = await pending
  assert.equal(chapters.length, 0)
  assert.equal(messages.length, 0)
  assert.equal(store.catalog, catalog)
  assert.equal(store.catalog[0]?.title, '保留章')
})

test('exit invalidation prevents a pending request from committing', async () => {
  const { store, setBook, resolve } = createHarness()
  setBook('A'); const pending = store.loadWebCatalog(store.readingBook)
  store.invalidateCatalogRequests()
  resolve(0, '退出后迟到章'); await pending
  assert.equal(store.catalog.length, 0)
})
