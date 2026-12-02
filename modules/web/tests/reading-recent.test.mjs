import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'
import vm from 'node:vm'

const load = () => {
  const source = readFileSync(new URL('../src/utils/readingRecent.ts', import.meta.url), 'utf8')
  const exports = {}
  vm.runInNewContext(ts.transpile(source, { module: ts.ModuleKind.CommonJS }), { exports })
  return exports
}

test('ignores missing, malformed and non-object recent-reading records', () => {
  const { parseReadingRecent } = load()
  for (const value of [null, '{', 'null', '[]', '"text"', '{}']) {
    assert.equal(parseReadingRecent(value), undefined)
  }
})

test('normalizes optional progress fields while preserving valid recent book', () => {
  const { parseReadingRecent } = load()
  const value = parseReadingRecent('{"name":"书名","author":"作者","bookUrl":"book://id"}')
  assert.equal(JSON.stringify(value), JSON.stringify({
    name: '书名', author: '作者', bookUrl: 'book://id', chapterIndex: 0, chapterPos: 0, isSeachBook: false,
  }))
})
