import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'
import vm from 'node:vm'

const exports = {}
vm.runInNewContext(ts.transpile(readFileSync(new URL('../src/utils/chapterMarkers.ts', import.meta.url), 'utf8'), { module: ts.ModuleKind.CommonJS }), { exports })
const { chapterMarkers } = exports
const snapshot = chapter => JSON.parse(JSON.stringify(chapterMarkers(chapter)))
const empty = { hasImage: false, hasVideo: false, badge: '' }

test('reads the persisted App marker protocol without treating false as truthy', () => {
  assert.deepEqual(snapshot({ variable: JSON.stringify({ 'legado.toc.hasImage': 'true', 'legado.toc.hasVideo': 'false', 'legado.toc.chapterBadge': ' 月票番外 ' }) }), { hasImage: true, hasVideo: false, badge: '月票番外' })
  assert.equal(snapshot({ variable: '{"legado.toc.hasVideo":"true"}' }).hasVideo, true)
})

test('easter egg labels become television icons while custom badges remain text', () => {
  for (const badge of ['彩蛋', '彩蛋章']) {
    assert.deepEqual(snapshot({ variable: JSON.stringify({ 'legado.toc.chapterBadge': badge }) }), { hasImage: false, hasVideo: true, badge: '' })
  }
  assert.equal(snapshot({ variable: JSON.stringify({ 'legado.toc.chapterBadge': '彩蛋番外' }) }).badge, '彩蛋番外')
})

test('old, malformed and volume chapters do not leak markers or break the catalog', () => {
  for (const variable of [undefined, '', 'broken', 'null', '[]', '1', '{"legado.toc.hasImage":true,"legado.toc.chapterBadge":42}']) {
    assert.deepEqual(snapshot({ variable }), empty)
  }
  assert.deepEqual(snapshot({ isVolume: true, variable: '{"legado.toc.hasImage":"true"}' }), empty)
})
