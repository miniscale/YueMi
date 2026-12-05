import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'
import ts from 'typescript'

test('every dispatched HTTP API including bookshelf groups passes the shared authorization guard', () => {
  const server = readFileSync(new URL('../../../app/src/main/java/io/legado/app/web/HttpServer.kt', import.meta.url), 'utf8')
  const protectedPaths = new Set([...server.match(/private val apiPaths = setOf\(([\s\S]*?)\n    \)/)[1].matchAll(/"(\/[^"]+)"/g)].map(match => match[1]))
  const dispatchedPaths = [...server.matchAll(/"(\/[^"]+)"\s*->\s*\w+Controller\./g)].map(match => match[1])
  assert.ok(dispatchedPaths.includes('/getBookshelfGroups'))
  for (const path of dispatchedPaths) assert.ok(protectedPaths.has(path), `${path} must require authorization`)
  for (const method of ['GET', 'POST']) {
    const body = server.slice(server.indexOf(`Method.${method} ->`))
    assert.match(body, /^Method\.\w+ -> \{\s*if \(isApiRequest\(uri\)\) \{\s*val authResponse = checkAuth\(session\)\s*if \(authResponse != null\) return authResponse/)
  }
})

function loadModule(path, imports, globals = {}) {
  const exports = {}
  const source = readFileSync(new URL('../src/' + path, import.meta.url), 'utf8')
  vm.runInNewContext(ts.transpile(source, { module: ts.ModuleKind.CommonJS }), {
    exports, URL, Headers, require: name => imports[name], ...globals,
  })
  return exports
}
function fixture(fetch) {
  const { createAuthSession } = loadModule('utils/authSession.ts', {})
  const values = new Map()
  const authSession = createAuthSession({ getItem: key => values.get(key), setItem: (key, value) => values.set(key, value), removeItem: key => values.delete(key) })
  const connection = { setConnectType(value) { this.type = value }, setConnectStatus(value) { this.status = value } }
  const auth = loadModule('api/auth.ts', {
    './axios': { authSession },
    '@/store/connectionStore': { useConnectionStore: () => connection },
  }, { fetch })
  return { authSession, connection, ...auth }
}

test('fetch download and keepalive progress use Bearer and reject redirects', async () => {
  const requests = []
  const base = 'http://fixture.local/legado/'
  const auth = fixture(async (url, init) => { requests.push({ url, init }); return { status: 200, ok: true } })
  auth.authSession.setToken(base, 'fixture-token')
  await auth.serviceFetch(base + 'backup', base)
  await auth.serviceFetch(base + 'saveBookProgress', base, { method: 'POST', keepalive: true, body: '{}' })
  for (const { url, init } of requests) {
    assert.equal(new URL(url).searchParams.has('token'), false)
    assert.equal(init.headers.get('Authorization'), 'Bearer fixture-token')
    assert.equal(init.redirect, 'error')
  }
  assert.equal(requests[1].init.keepalive, true)
  await assert.rejects(auth.serviceFetch('http://evil.local/backup', base))
  assert.equal(requests.length, 2)
})

test('network failures update connection status and cancellation remains silent', async () => {
  const auth = fixture(async () => { throw new Error('network') })
  await assert.rejects(auth.serviceFetch('http://fixture.local/backup', 'http://fixture.local/'))
  assert.equal(auth.connection.type, 'danger')
  assert.match(auth.connection.status, /失败/)
  const cancelled = fixture(async () => { throw new DOMException('cancelled', 'AbortError') })
  await assert.rejects(cancelled.serviceFetch('http://fixture.local/backup', 'http://fixture.local/'))
  assert.equal(cancelled.connection.type, undefined)
})

test('progress save reports server failures without creating an unhandled rejection', async () => {
  const failures = []
  let response = { ok: false, status: 500, clone: () => ({ json: async () => ({}) }) }
  const module = loadModule('api/api.ts', {
    './axios': { default: { defaults: {} }, authSession: { normalizeServiceUrl: value => value } },
    './auth': { serviceFetch: async () => response, reportServiceFailure: message => failures.push(message) },
  }, { location: { href: '' } })
  module.setApiEntryPoint('http://fixture.local/', 'ws://fixture.local:81/')
  await module.default.saveBookProgressWithBeacon({ bookUrl: 'fixture' })
  assert.equal(failures.length, 1)
  response = { ok: true, clone: () => ({ json: async () => ({ isSuccess: false, errorMsg: 'save denied' }) }) }
  await module.default.saveBookProgressWithBeacon({ bookUrl: 'fixture' })
  assert.equal(failures.length, 2)
})

test('401 directs to shared settings with a safe error and no retry', async () => {
  let requests = 0
  const auth = fixture(async () => { requests++; return { status: 401 } })
  await assert.rejects(auth.serviceFetch('http://fixture.local/backup', 'http://fixture.local/'), /认证失败/)
  assert.equal(requests, 1)
  assert.equal(auth.connection.authRequired, true)
  assert.equal(auth.connection.authSettingsVisible, true)
})

test('getReadConfig accepts a fresh service with no saved web config but rejects other invalid responses', async () => {
  const responses = [
    { data: { isSuccess: false, errorMsg: '没有配置' } },
    { data: { isSuccess: false, errorMsg: '服务拒绝读取配置' } },
  ]
  const source = readFileSync(new URL('../src/api/api.ts', import.meta.url), 'utf8')
  const exports = {}
  const ajax = {
    defaults: { baseURL: 'http://fixture.local/' },
    get: async () => responses.shift(),
  }
  const authSession = {
    normalizeServiceUrl: value => new URL(value).toString(),
    authorizationHeaders: () => ({}),
    isServiceUrl: () => true,
    withHttpToken: value => value,
    withWebSocketToken: value => value,
  }
  vm.runInNewContext(ts.transpile(source, { module: ts.ModuleKind.CommonJS }), {
    exports, URL, location: { href: 'http://fixture.local/' },
    require: name => name === './axios' ? { default: ajax, authSession } : name === './auth' ? {} : {},
  })
  assert.equal(await exports.default.getReadConfig('http://fixture.local/'), undefined)
  await assert.rejects(exports.default.getReadConfig('http://fixture.local/'), /服务拒绝读取配置/)
})
