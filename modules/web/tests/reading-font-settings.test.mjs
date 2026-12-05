import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'
import ts from 'typescript'
import { ref } from 'vue'
const source = readFileSync(new URL('../src/components/ReadSettings.vue', import.meta.url), 'utf8')
const flush = () => new Promise(resolve => setImmediate(resolve))
function harness() {
  const prompts = [], pending = [], unmount = [], notices = []
  const store = { config: { font: 0, customFontName: 'DownloadedName' } }
  const context = vm.createContext({
    ref, store, AbortController, onUnmounted: fn => unmount.push(fn),
    ElMessage: { info: message => notices.push(message), warning() {}, error: message => notices.push(message) },
    ElMessageBox: { prompt: (_text, _title, options) => { prompts.push(options); return new Promise(() => {}) } },
    loadReadingFont: (name, url, options) => new Promise(resolve => pending.push({ name, url, signal: options.signal, resolve })),
  })
  const script = source.slice(source.indexOf('const customFontName ='), source.indexOf('</script>'))
  vm.runInContext(ts.transpile(script, { target: ts.ScriptTarget.ES2020 }) + '\nglobalThis.state={customFontName,loadFontFromURL}', context)
  return { store, prompts, pending, unmount, notices, state: context.state }
}

test('download cancel closes immediately and ignores late successful selection', async () => {
  const h = harness(); h.state.loadFontFromURL()
  const instance = { inputValue: 'https://font.example.test/font.ttf', confirmButtonLoading: false }
  let closed = 0
  const done = () => closed++
  h.prompts[0].beforeClose('confirm', instance, done)
  h.prompts[0].beforeClose('cancel', instance, done)
  assert.equal(closed, 1)
  assert.equal(h.pending[0].signal.aborted, true)
  h.pending[0].resolve(); await flush()
  assert.equal(closed, 1)
  assert.equal(h.store.config.font, 0)
  assert.equal(h.notices.length, 0)
})

test('successful download applies its captured name and unmounted settings ignore late success', async () => {
  const h = harness(); h.state.loadFontFromURL()
  h.prompts[0].beforeClose('confirm', { inputValue: 'https://font.example.test/font.ttf' }, () => {})
  h.state.customFontName.value = 'ChangedWhileLoading'
  h.pending[0].resolve(); await flush()
  assert.equal(h.pending[0].name, 'DownloadedName')
  assert.equal(h.store.config.customFontName, 'DownloadedName')
  assert.equal(h.store.config.font, -1)
  const stale = harness(); stale.state.loadFontFromURL()
  stale.prompts[0].beforeClose('confirm', { inputValue: 'https://font.example.test/font.ttf' }, () => {})
  stale.unmount.forEach(fn => fn())
  assert.equal(stale.pending[0].signal.aborted, true)
  stale.pending[0].resolve(); await flush()
  assert.equal(stale.store.config.font, 0)
  assert.equal(stale.notices.length, 0)
})
