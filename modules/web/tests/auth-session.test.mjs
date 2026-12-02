import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'
import vm from 'node:vm'

const load = () => {
  const source = readFileSync(new URL('../src/utils/authSession.ts', import.meta.url), 'utf8')
  const exports = {}
  vm.runInNewContext(ts.transpile(source, { module: ts.ModuleKind.CommonJS }), { exports, URL })
  return exports
}

const memorySession = () => {
  const values = new Map()
  return {
    values,
    getItem: key => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
    removeItem: key => values.delete(key),
  }
}

test('keeps tokens in session storage namespaced by canonical service URL', () => {
  const { createAuthSession } = load()
  const storage = memorySession()
  const auth = createAuthSession(storage)
  auth.setToken('http://phone:9527/api/', 'alpha')
  auth.setToken('http://phone:9527/other/', 'beta')
  assert.equal(auth.getToken('http://phone:9527/api/'), 'alpha')
  assert.equal(auth.getToken('http://phone:9527/api'), 'alpha')
  assert.equal(auth.getToken('http://phone:9527/other/'), 'beta')
  auth.clearToken('http://phone:9527/api/')
  assert.equal(auth.getToken('http://phone:9527/api/'), '')
  assert.equal(auth.getToken('http://phone:9527/other/'), 'beta')
})

test('only authorizes the configured service origin and base path', () => {
  const { createAuthSession } = load()
  const auth = createAuthSession(memorySession())
  const base = 'https://phone.example/legado/'
  assert.equal(auth.isServiceUrl('https://phone.example/legado/books', base), true)
  assert.equal(auth.isServiceUrl('https://phone.example/legado', base), true)
  assert.equal(auth.isServiceUrl('https://phone.example.evil/legado/books', base), false)
  assert.equal(auth.isServiceUrl('https://phone.example/legado-evil/books', base), false)
  assert.equal(auth.isServiceUrl('https://remote.example/image', base), false)
})

test('adds encoded WebSocket credentials only to the paired same-service socket URL', () => {
  const { createAuthSession } = load()
  const auth = createAuthSession(memorySession())
  const base = 'http://phone:9527/legado/'
  auth.setToken(base, 'token +?&/漢字')
  assert.equal(
    auth.withWebSocketToken('ws://phone:9528/legado/searchBook', base),
    'ws://phone:9528/legado/searchBook?token=token+%2B%3F%26%2F%E6%BC%A2%E5%AD%97',
  )
  assert.equal(auth.withWebSocketToken('ws://evil.example/legado/searchBook', base), 'ws://evil.example/legado/searchBook')
})

test('creates Bearer headers only for the configured service and supports no-auth mode', () => {
  const { createAuthSession } = load()
  const storage = memorySession()
  const auth = createAuthSession(storage)
  const base = 'https://phone.example/legado/'
  assert.deepEqual(JSON.stringify(auth.authorizationHeaders(base + 'getBookshelf', base)), '{}')
  auth.setToken(base, 'session-only')
  assert.deepEqual(JSON.stringify(auth.authorizationHeaders(base + 'getBookshelf', base)), JSON.stringify({ Authorization: 'Bearer session-only' }))
  assert.deepEqual(JSON.stringify(auth.authorizationHeaders('https://remote.example/api', base)), '{}')
})

test('adds image token only for configured service URLs and never mutates remote URLs', () => {
  const { createAuthSession } = load()
  const auth = createAuthSession(memorySession())
  const base = 'http://phone:9527/legado/'
  auth.setToken(base, 'secret')
  assert.equal(auth.withHttpToken('http://phone:9527/legado/cover?path=a%2Fb', base), 'http://phone:9527/legado/cover?path=a%2Fb&token=secret')
  assert.equal(auth.withHttpToken('https://cdn.example/cover.png', base), 'https://cdn.example/cover.png')
})
