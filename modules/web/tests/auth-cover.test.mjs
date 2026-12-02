import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import ts from 'typescript'
import { readFileSync } from 'node:fs'

test('book covers authorize same-service direct images without leaking tokens to remote covers', () => {
  const exports = {}
  const read = path => readFileSync(new URL('../src/' + path, import.meta.url), 'utf8')
  vm.runInNewContext(ts.transpile(read('utils/authSession.ts'), { module: ts.ModuleKind.CommonJS }), { exports, URL })
  const values = new Map()
  const authSession = exports.createAuthSession({ getItem: k => values.get(k), setItem: (k,v) => values.set(k,v), removeItem: k => values.delete(k) })
  const base = 'http://fixture.local/legado/'
  authSession.setToken(base, 'fixture-secret')
  const apiExports = {}
  vm.runInNewContext(ts.transpile(read('api/api.ts'), { module: ts.ModuleKind.CommonJS }), { exports: apiExports, URL, require: name => name === './axios' ? { default: { defaults: {} }, authSession } : {}, location: { href: '' } })
  apiExports.setApiEntryPoint(base, 'ws://fixture.local:81/legado/')
  const API = apiExports.default
  for (const local of ['data:image/png;base64,AA==', 'data:image/svg+xml,<svg xmlns="http://www.w3.org/2000/svg"/>', 'blob:http://fixture.local/fixture-id']) {
    assert.equal(API.getProxyCoverUrl(local), local)
    assert.equal(API.getProxyImageUrl('book', local, 400), local)
  }
  for (const relative of ['images/001.jpg', '/images/001.jpg', '../001.jpg']) {
    const cover = new URL(API.getProxyCoverUrl(relative))
    assert.equal(cover.pathname, '/legado/cover')
    assert.equal(cover.searchParams.get('path'), relative)
    assert.equal(cover.searchParams.get('token'), 'fixture-secret')
    const image = new URL(API.getProxyImageUrl('book', relative, 400))
    assert.equal(image.pathname, '/legado/image')
    assert.equal(image.searchParams.get('path'), relative)
    assert.equal(image.searchParams.get('url'), 'book')
    assert.equal(image.searchParams.get('width'), '400')
    assert.equal(image.searchParams.get('token'), 'fixture-secret')
  }
  const utils = read('utils/utils.ts')
  const syntax = ts.createSourceFile('utils.ts', utils, ts.ScriptTarget.Latest, true)
  const predicate = syntax.statements.find(statement => ts.isVariableStatement(statement) && statement.declarationList.declarations.some(declaration => declaration.name.getText(syntax) === 'isLegadoUrl')).getText(syntax)
  const utilsExports = {}
  vm.runInNewContext(ts.transpile(predicate, { module: ts.ModuleKind.CommonJS }), { exports: utilsExports })
  const context = vm.createContext({ authSession, legado_http_entry_point: base, API, isLegadoUrl: utilsExports.isLegadoUrl })
  const source = read('components/BookItems.vue')
  const fn = source.slice(source.indexOf('const getCover ='), source.indexOf('const proxyImage ='))
  vm.runInContext(ts.transpile(fn) + '\nglobalThis.cover = getCover', context)
  assert.equal(new URL(context.cover({ coverUrl: base + 'cover?path=a' })).searchParams.get('token'), 'fixture-secret')
  assert.equal(context.cover({ coverUrl: 'https://cdn.invalid/cover.png' }), 'https://cdn.invalid/cover.png')
  assert.equal(new URL(context.cover({ coverUrl: 'dp:8' })).searchParams.get('path'), 'dp:8')
  assert.equal(new URL(context.cover({ bookUrl: 'missing' })).searchParams.get('path'), 'missing')
  const relativeCover = new URL(context.cover({ coverUrl: 'images/cover.jpg' }))
  assert.equal(relativeCover.pathname, '/legado/cover')
  assert.equal(relativeCover.searchParams.get('path'), 'images/cover.jpg')
  assert.equal(relativeCover.searchParams.get('token'), 'fixture-secret')
})
