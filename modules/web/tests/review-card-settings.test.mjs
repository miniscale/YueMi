import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
const source = await readFile(new URL('../src/utils/reviewCardSettings.js', import.meta.url), 'utf8')
const context = vm.createContext({})
vm.runInContext(source.replaceAll('export ', '') + '\nthis.api = { decodeSnapshot, encodeSnapshot };', context)
const { decodeSnapshot, encodeSnapshot } = context.api
test('preserves revisions beyond JavaScript safe integers', () => {
  const raw = '{"v":1,"revision":9223372036854775806,"showTypes":[],"typography":{"v":2,"items":{}}}'
  const snapshot = decodeSnapshot(raw)
  snapshot.showTypes = ['godReview']
  assert.match(encodeSnapshot(snapshot), /"revision":9223372036854775806/)
})
test('rejects malformed revision rather than silently rounding it', () => {
  assert.throws(() => decodeSnapshot('{"revision":1.5}'))
  assert.throws(() => decodeSnapshot('{"revision":-1}'))
})
