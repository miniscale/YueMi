import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import ts from 'typescript'
import vm from 'node:vm'

const api = readFileSync(new URL('../src/api/api.ts', import.meta.url), 'utf8')
const shelf = readFileSync(new URL('../src/views/BookShelf.vue', import.meta.url), 'utf8')

test('search returns its socket and preserves quotes, backslashes and newlines', () => {
  class Socket {
    constructor() { this.sent = [] }
    send(value) { this.sent.push(value) }
  }
  const authSource = readFileSync(new URL('../src/utils/authSession.ts', import.meta.url), 'utf8')
  const exports = {}
  vm.runInNewContext(ts.transpile(authSource, { module: ts.ModuleKind.CommonJS }), { exports, URL })
  const values = new Map()
  const authSession = exports.createAuthSession({
    getItem: key => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
    removeItem: key => values.delete(key),
  })
  const source = api.slice(api.indexOf('const search ='), api.indexOf('const saveBook ='))
  const context = vm.createContext({ WebSocket: Socket, URL, authSession, legado_http_entry_point: 'http://localhost:8080/', legado_webSocket_entry_point: 'ws://localhost:8081/', wsOnError() {}, wsOnMessage() {} })
  vm.runInContext(stripTypeScriptTypes(source) + '\nglobalThis.search = search', context)
  const key = '引号"反斜杠\\换行\n'
  const socket = context.search(key, () => {}, () => {})
  assert.ok(socket, 'caller must be able to cancel the socket')
  socket.onopen()
  assert.equal(JSON.parse(socket.sent[0]).key, key)
})

test('replaced, cleared and unmounted searches cannot publish stale results', () => {
  const requests = []
  let unmount
  let wordChanged
  let loading = false
  const context = vm.createContext({
    API: { search(key, receive, finish) { const socket = { close() { this.closed = true; finish() } }; requests.push({ key, receive, finish, socket }); return socket } },
    books: { value: [] }, searchWord: { value: 'first' }, isSearching: { value: false }, isLoading: { value: false },
    store: { searchBooks: [], clearSearchBooks() { this.searchBooks = [] }, setSearchBooks(books) { this.searchBooks.push(...books) } },
    showLoading() { loading = true }, closeLoading() { loading = false },
    ElMessage: { info() {}, error() {} },
    watch(_source, callback) { wordChanged = callback }, onUnmounted(callback) { unmount = callback },
  })
  const source = shelf.slice(shelf.indexOf('//搜索在线书籍'), shelf.indexOf('//连接状态'))
  vm.runInContext(stripTypeScriptTypes(source) + '\nglobalThis.searchBook = searchBook', context)
  context.searchBook()
  context.searchWord.value = 'second'
  context.searchBook()
  assert.equal(requests[0].socket.closed, true)
  requests[0].receive(['stale'])
  requests[0].finish()
  assert.equal(context.books.value.length, 0)
  assert.equal(loading, true)
  requests[1].receive(['current'])
  assert.deepEqual(Array.from(context.books.value), ['current'])
  context.searchWord.value = ''
  assert.equal(typeof wordChanged, 'function')
  wordChanged('')
  assert.equal(requests[1].socket.closed, true)
  requests[1].receive(['late'])
  assert.deepEqual(Array.from(context.books.value), ['current'])
  context.searchWord.value = 'third'
  context.searchBook()
  assert.equal(typeof unmount, 'function')
  unmount()
  assert.equal(requests[2].socket.closed, true)
  requests[2].receive(['unmounted'])
  assert.equal(context.books.value.length, 0)
})
