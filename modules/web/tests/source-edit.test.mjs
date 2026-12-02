import test from 'node:test'
import assert from 'node:assert/strict'
import { normalizeSourceForEdit, createEditHistory, recordEdit, undoEdit, redoEdit } from '../src/utils/sourceEdit.js'
const source = (name = 'Example') => ({ bookSourceName: name, bookSourceUrl: 'https://example.invalid', bookSourceType: 0, custom: { retained: true } })
test('old source gets optional rule objects without losing unknown fields or mutating input', () => {
  const raw = source(); raw.ruleSearch = null
  const edit = normalizeSourceForEdit(raw, true)
  for (const key of ['ruleSearch', 'ruleExplore', 'ruleBookInfo', 'ruleToc', 'ruleContent']) assert.deepEqual(edit[key], {})
  assert.deepEqual(edit.custom, { retained: true }); assert.equal(raw.ruleSearch, null); assert.equal(raw.ruleToc, undefined)
})
test('reject invalid roots, wrong source kind and malformed rule namespaces', () => {
  for (const raw of [null, [], 'text', 1, {}, { sourceName: 'RSS', sourceUrl: 'https://example.invalid' }, { ...source(), ruleSearch: [] }]) assert.throws(() => normalizeSourceForEdit(raw, true))
  assert.deepEqual(normalizeSourceForEdit({ sourceName: 'RSS', sourceUrl: 'https://example.invalid', extension: 7 }, false).extension, 7)
})
test('undo redo captures latest input and invalidates new branches', () => {
  const history = createEditHistory({ value: 'A' })
  recordEdit(history, { value: 'B' }, 1000)
  recordEdit(history, { value: 'BC' }, 1100)
  assert.deepEqual(undoEdit(history), { value: 'A' })
  assert.deepEqual(redoEdit(history), { value: 'BC' })
  recordEdit(history, { value: 'D' }, 2000)
  assert.deepEqual(undoEdit(history), { value: 'BC' })
  recordEdit(history, { value: 'E' }, 2100)
  assert.equal(redoEdit(history), undefined)
  assert.deepEqual(undoEdit(history), { value: 'BC' })
})
test('explicit replacements/clear form a distinct reversible step and switching resets history', () => {
  const history = createEditHistory(source('A'))
  recordEdit(history, source('B'), 1000)
  recordEdit(history, {}, 1100, true)
  assert.equal(undoEdit(history).bookSourceName, 'B')
  assert.deepEqual(redoEdit(history), {})
  const switched = createEditHistory(source('C'))
  assert.equal(undoEdit(switched), undefined)
})
test('history is bounded and no-op updates do not lose redo', () => {
  const history = createEditHistory({ n: 0 })
  for (let n = 1; n <= 100; n++) recordEdit(history, { n }, n * 1000)
  assert.equal(history.past.length, 50)
  const previous = undoEdit(history)
  recordEdit(history, previous, 200000)
  assert.deepEqual(redoEdit(history), { n: 100 })
})
