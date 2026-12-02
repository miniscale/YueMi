import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'
import ts from 'typescript'
import axios from 'axios'

function load(path, imports = {}, globals = {}, suffix = '') {
  let source = readFileSync(new URL('../src/' + path, import.meta.url), 'utf8')
  source = source.replaceAll('import.meta.env.VITE_API', "(globalThis.TEST_VITE_API || '')")
  if (path.endsWith('.vue')) source = source.match(/<script setup lang="ts">([\s\S]*?)<\/script>/)[1]
  const exports = {}
  vm.runInNewContext(ts.transpile(source + suffix, { module: ts.ModuleKind.CommonJS }), {
    exports, require: name => imports[name], URL, Event, ...globals,
  })
  return exports
}
const storage = () => {
  const map = new Map()
  return { getItem: key => map.get(key) ?? null, setItem: (key, value) => map.set(key, value), removeItem: key => map.delete(key) }
}
function fixture(response = { isSuccess: false, errorMsg: '没有配置' }, guards = [true, true]) {
  const localStorage = storage(), sessionStorage = storage()
  const authUtils = load('utils/authSession.ts')
  const authSession = authUtils.createAuthSession(sessionStorage)
  const a = 'http://a.local/', b = 'http://b.local/'
  authSession.setToken(a, 'token-a')
  authSession.setToken(b, 'old-b')
  const progress = [], probes = [], navigations = []
  const ajax = { defaults: {}, get: async (path, options) => {
    probes.push(options)
    if (response instanceof Error) throw response
    return { data: response }
  } }
  const api = load('api/api.ts', { './axios': { default: ajax, authSession }, './auth': {
    serviceFetch: async (url, base) => { progress.push({ url, token: authSession.getToken(base) }); return { ok: true, clone: () => ({ json: async () => ({ isSuccess: true }) }) } },
  } }, { location: { href: a } })
  api.setApiEntryPoint(a, 'ws://a.local:81/')
  const navigation = load('utils/serviceNavigation.ts', {}, { localStorage, sessionStorage })
  const location = { origin: a, href: a + '#/chapter', hash: '#/chapter', reload: () => {
    navigations.push(location.href)
    void api.default.saveBookProgressWithBeacon({ bookUrl: 'book-from-a' })
  } }
  const history = { state: { old: true }, replaceState: (state, _title, url) => { location.href = url; history.state = state } }
  let guardCount = 0
  const component = load('components/AuthSettings.vue', {
    vue: { computed: x => x, ref: value => ({ value }), watch: () => {}, onMounted: () => {}, onBeforeUnmount: () => {} },
    '@/store': { useConnectionStore: () => ({}), useBookStore: () => ({}) },
    '@/api/api': { ...api, default: api.default }, '@/api/axios': { authSession, baseURL_localStorage_key: 'remoteUrl' },
    '@/utils/authSession': authUtils, '@/utils/serviceNavigation': navigation,
  }, { location, history, localStorage, sessionStorage, window: { dispatchEvent: () => guards[guardCount++] } },
  '\nexport const harness = { address, token, error, saveConnection };')
  return { ...component.harness, authSession, api, navigation, progress, probes, navigations, localStorage, sessionStorage, location, history, a, b, get guardCount() { return guardCount } }
}

test('verified switch navigates to a fresh bookshelf while unload progress stays on A with A token', async () => {
  const f = fixture()
  f.address.value = f.b; f.token.value = 'new-b'
  f.localStorage.setItem('readingRecent', 'old-book')
  for (const key of ['bookUrl', 'bookName', 'bookAuthor', 'chapterIndex', 'chapterPos', 'isSeachBook']) f.sessionStorage.setItem(key, 'old')
  await f.saveConnection()
  assert.equal(f.error.value, '')
  assert.equal(f.navigations.length, 1)
  assert.equal(new URL(f.navigations[0]).hash, '#/')
  assert.equal(f.api.legado_http_entry_point, f.a)
  assert.deepEqual(f.progress, [{ url: f.a + 'saveBookProgress', token: 'token-a' }])
  assert.equal(f.localStorage.getItem('remoteUrl'), f.b)
  assert.equal(f.localStorage.getItem('readingRecent'), null)
  for (const key of ['bookUrl', 'bookName', 'bookAuthor', 'chapterIndex', 'chapterPos', 'isSeachBook']) assert.equal(f.sessionStorage.getItem(key), null)
  assert.equal(f.probes[0].headers.Authorization, 'Bearer new-b')
  assert.equal(f.sessionStorage.getItem('legado.web.auth:' + f.b), 'new-b')
  assert.equal(f.navigation.isServiceNavigationPending(), true)
  assert.equal(f.guardCount, 2)
})

test('same-endpoint token rotation preserves old document credentials until reload', async () => {
  const f = fixture({ isSuccess: true, data: '{}' })
  f.address.value = f.a; f.token.value = 'replacement-a'
  await f.saveConnection()
  assert.equal(f.navigations.length, 1)
  assert.equal(f.progress[0].token, 'token-a')
  assert.equal(f.sessionStorage.getItem('legado.web.auth:' + f.a), 'replacement-a')
})

for (const fault of ['token', 'remoteUrl', 'locator', 'history', 'reload']) {
  test('rolls back failed connection commit: ' + fault, async () => {
    const f = fixture()
    f.address.value = f.a; f.token.value = 'new-a'
    f.localStorage.setItem('remoteUrl', 'http://previous.local/')
    f.localStorage.setItem('readingRecent', 'old-book')
    const keys = ['bookUrl', 'bookName', 'bookAuthor', 'chapterIndex', 'chapterPos', 'isSeachBook']
    for (const key of keys) f.sessionStorage.setItem(key, 'old-' + key)
    const oldUrl = f.location.href, oldState = f.history.state
    const inject = (target, method, match = () => true, after = false) => {
      const original = target[method]
      let failed = false
      target[method] = (...args) => {
        if (!failed && match(...args)) { failed = true; if (after) original(...args); throw new Error('injected ' + fault) }
        return original(...args)
      }
    }
    if (fault === 'token') inject(f.sessionStorage, 'setItem', key => key.startsWith('legado.web.auth:'))
    if (fault === 'remoteUrl') inject(f.localStorage, 'setItem', key => key === 'remoteUrl')
    if (fault === 'locator') inject(f.sessionStorage, 'removeItem', key => key === 'chapterPos')
    if (fault === 'history') inject(f.history, 'replaceState', () => true, true)
    if (fault === 'reload') inject(f.location, 'reload')
    await f.saveConnection()
    assert.notEqual(f.error.value, '')
    assert.equal(f.navigation.isServiceNavigationPending(), false)
    assert.equal(f.authSession.getToken(f.a), 'token-a')
    assert.equal(f.sessionStorage.getItem('legado.web.auth:' + f.a), 'token-a')
    assert.equal(f.localStorage.getItem('remoteUrl'), 'http://previous.local/')
    assert.equal(f.localStorage.getItem('readingRecent'), 'old-book')
    for (const key of keys) assert.equal(f.sessionStorage.getItem(key), 'old-' + key)
    assert.equal(f.location.href, oldUrl)
    assert.equal(f.history.state, oldState)
    await f.api.default.saveBookProgressWithBeacon({ bookUrl: 'still-a' })
    assert.equal(f.progress.at(-1).token, 'token-a')
    f.sessionStorage.setItem('legado.web.auth:' + f.a, 'changed-after-rollback')
    assert.equal(f.authSession.getToken(f.a), 'changed-after-rollback')
  })
}

test('reports incomplete rollback without leaving the old document permanently frozen', async () => {
  const f = fixture()
  f.address.value = f.a; f.token.value = 'new-a'
  f.sessionStorage.setItem('bookAuthor', 'author-a')
  const set = f.sessionStorage.setItem
  f.sessionStorage.setItem = (key, value) => { if (key === 'bookAuthor') throw new Error('restore denied'); return set(key, value) }
  f.location.reload = () => { throw new Error('reload failed') }
  await f.saveConnection()
  assert.match(f.error.value, /部分本地设置恢复失败/)
  assert.equal(f.navigation.isServiceNavigationPending(), false)
  assert.equal(f.authSession.getToken(f.a), 'token-a')
})

test('failed persisted-token rollback still pins the old document credential', async () => {
  const f = fixture()
  f.address.value = f.a; f.token.value = 'new-a'
  const set = f.sessionStorage.setItem
  f.sessionStorage.setItem = (key, value) => { if (key.startsWith('legado.web.auth:') && value === 'token-a') throw new Error('restore denied'); return set(key, value) }
  f.location.reload = () => { throw new Error('reload failed') }
  await f.saveConnection()
  assert.match(f.error.value, /部分本地设置恢复失败/)
  assert.equal(f.navigation.isServiceNavigationPending(), false)
  assert.equal(f.authSession.getToken(f.a), 'token-a')
})

test('rejects leaving before validation or when edits start during validation', async () => {
  for (const guards of [[false], [true, false]]) {
    const f = fixture(undefined, guards)
    f.address.value = f.b; f.token.value = 'candidate'
    await f.saveConnection()
    assert.match(f.error.value, /未保存/)
    assert.equal(f.navigations.length, 0)
    assert.equal(f.authSession.getToken(f.b), 'old-b')
  }
})

test('candidate axios credentials stay request-local and old document keeps pinned token', async () => {
  const sessionStorage = storage(), localStorage = storage()
  const authUtils = load('utils/authSession.ts')
  const module = load('api/axios.ts', { axios: { default: axios }, '@/utils/authSession': authUtils }, { sessionStorage, localStorage, location: { origin: 'http://a.local/' } })
  const ajax = module.default, auth = module.authSession
  auth.setToken('http://a.local/', 'old-a')
  const requests = []
  ajax.defaults.adapter = async config => { requests.push(config); return { status: 200, data: {}, headers: {}, config } }
  await ajax.get('getReadConfig', { headers: { Authorization: 'Bearer candidate' } })
  await ajax.get('getReadConfig', { headers: { Authorization: '' } })
  auth.persistToken('http://a.local/', 'new-a')
  await ajax.post('saveBookProgress', {})
  await ajax.get('http://foreign.local/getReadConfig', { headers: { Authorization: 'Bearer candidate' } })
  assert.equal(requests[0].headers.get('Authorization'), 'Bearer candidate')
  assert.equal(requests[1].headers.has('Authorization'), false)
  assert.equal(requests[2].headers.get('Authorization'), 'Bearer old-a')
  assert.equal(requests[3].headers.has('Authorization'), false)
  assert.equal(authUtils.createAuthSession(sessionStorage).getToken('http://a.local/'), 'new-a')
})

test('saved service overrides the build-time API default on the next document', () => {
  const sessionStorage = storage(), localStorage = storage()
  localStorage.setItem('remoteUrl', 'http://chosen.local/')
  const module = load('api/axios.ts', { axios: { default: axios }, '@/utils/authSession': load('utils/authSession.ts') }, {
    sessionStorage, localStorage, location: { origin: 'http://page.local/' }, TEST_VITE_API: 'http://build-default.local/',
  })
  assert.equal(module.default.defaults.baseURL, 'http://chosen.local/')
})

test('old reading watcher cannot restore recent book or chapter locator after preparing navigation', () => {
  const localStorage = storage(), sessionStorage = storage()
  const navigation = load('utils/serviceNavigation.ts', {}, { localStorage, sessionStorage })
  const source = readFileSync(new URL('../src/views/BookChapter.vue', import.meta.url), 'utf8')
  const watcher = source.match(/watch\(\s*\(\) => store.readingBook,\s*(book => \{[\s\S]*?\n  \}),/)[1]
  const persist = vm.runInNewContext('(' + watcher + ')', { ...navigation, localStorage, sessionStorage })
  const book = { bookUrl: 'old-a', chapterIndex: 2, chapterPos: 30 }
  persist(book)
  assert.notEqual(localStorage.getItem('readingRecent'), null)
  navigation.prepareServiceNavigation()
  persist(book)
  assert.equal(localStorage.getItem('readingRecent'), null)
  assert.equal(sessionStorage.getItem('chapterIndex'), null)
  assert.equal(sessionStorage.getItem('chapterPos'), null)
})

for (const response of [new Error('401'), new Error('network'), { isSuccess: false, errorMsg: '拒绝' }, { isSuccess: true, data: '{' }, { isSuccess: true, data: 'null' }, { errorMsg: '没有配置' }, { isSuccess: false, errorMsg: '没有配置但认证失败' }]) {
  test('rejects invalid configuration/probe without changing service or token: ' + JSON.stringify(response), async () => {
    const f = fixture(response)
    f.address.value = f.b; f.token.value = 'rejected-token'
    await f.saveConnection()
    assert.match(f.error.value, /验证失败/)
    assert.equal(f.navigations.length, 0)
    assert.equal(f.localStorage.getItem('remoteUrl'), null)
    assert.equal(f.authSession.getToken(f.b), 'old-b')
  })
}
