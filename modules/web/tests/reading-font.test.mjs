import test from 'node:test'
import assert from 'node:assert/strict'
import { loadReadingFont, readingFontCss, hasEmbeddedFontBudget } from '../src/utils/readingFont.js'
import { withReadingFont } from '../src/utils/paragraphReview.js'

test('downloaded font bytes are shared with isolated SVG cards and replace the same family', async t => {
  const previous = { fetch: globalThis.fetch, FontFace: globalThis.FontFace, document: globalThis.document }
  t.after(() => Object.assign(globalThis, previous))
  const added = new Set()
  globalThis.document = { fonts: { add: face => added.add(face), delete: face => added.delete(face) } }
  globalThis.FontFace = class { constructor(family, bytes) { this.family = family; this.bytes = bytes } async load() { return this } }
  globalThis.fetch = async () => new Response(new Uint8Array([0, 1, 0, 0, 42]))
  await loadReadingFont('TestFont', 'https://font.example.test/font.ttf')
  assert.match(readingFontCss('TestFont'), /@font-face/)
  assert.match(readingFontCss('TestFont'), /data:font\/ttf;base64,AAEAACo=/)
  const image = 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg"><text>示例</text></svg>')
  assert.match(decodeURIComponent(withReadingFont(image, 'TestFont').split(',').slice(1).join(',')), /@font-face/)
  let resolveOlder
  globalThis.FontFace = class { constructor(family, bytes) { this.family = family; this.bytes = bytes } load() { return new Promise(resolve => { resolveOlder = () => resolve(this) }) } }
  globalThis.fetch = async () => new Response(new Uint8Array([0, 1, 0, 0, 43]))
  const older = loadReadingFont('TestFont', 'https://font.example.test/font.ttf')
  while (!resolveOlder) await new Promise(resolve => setTimeout(resolve, 0))
  globalThis.FontFace = class { constructor(family, bytes) { this.family = family; this.bytes = bytes } async load() { return this } }
  await loadReadingFont('TestFont', 'https://font.example.test/font.ttf')
  resolveOlder()
  await assert.rejects(older, /更新/) 
  assert.equal(added.size, 1)
  assert.match(readingFontCss('TestFont'), /AAEAACs=/)
  assert.equal(hasEmbeddedFontBudget(2_799_000, 'TestFont'), false)
  assert.equal(hasEmbeddedFontBudget(100, 'TestFont'), true)
})

test('failed or oversized font responses do not publish a card font', async t => {
  const previous = { fetch: globalThis.fetch, FontFace: globalThis.FontFace, document: globalThis.document }
  t.after(() => Object.assign(globalThis, previous))
  globalThis.document = { fonts: { add() {}, delete() {} } }
  globalThis.FontFace = class { async load() { return this } }
  globalThis.fetch = async () => new Response('', { status: 404 })
  await assert.rejects(loadReadingFont('MissingFont', 'https://font.example.test/missing.ttf'), /404/)
  assert.equal(readingFontCss('MissingFont'), '')
  globalThis.fetch = async () => new Response('', { headers: { 'content-length': String(32 * 1024 * 1024) } })
  await assert.rejects(loadReadingFont('HugeFont', 'https://font.example.test/huge.ttf'), /过大/)
  assert.equal(readingFontCss('HugeFont'), '')
  globalThis.fetch = async () => new Response(new Uint8Array([0, 1, 2]), { headers: { 'content-type': 'application/octet-stream' } })
  await assert.rejects(loadReadingFont('InvalidFont', 'https://font.example.test/file.bin'), /格式/)
  assert.equal(readingFontCss('InvalidFont'), '')
})

test('cancelled font decoding rejects promptly and never publishes a late face', async t => {
  const previous = { fetch: globalThis.fetch, FontFace: globalThis.FontFace, document: globalThis.document }
  t.after(() => Object.assign(globalThis, previous))
  const added = new Set()
  let finishDecode
  globalThis.document = { fonts: { add: face => added.add(face), delete: face => added.delete(face) } }
  globalThis.FontFace = class { load() { return new Promise(resolve => { finishDecode = () => resolve(this) }) } }
  globalThis.fetch = async () => new Response(new Uint8Array([0, 1, 0, 0, 42]))
  const controller = new AbortController()
  const pending = loadReadingFont('CancelledFont', 'https://font.example.test/font.ttf', { signal: controller.signal })
  const rejected = assert.rejects(pending, /取消/)
  while (!finishDecode) await new Promise(resolve => setTimeout(resolve, 0))
  controller.abort(new Error('字体下载已取消'))
  const result = await Promise.race([rejected.then(() => 'cancelled'), new Promise(resolve => setTimeout(() => resolve('still pending'), 100))])
  finishDecode()
  await pending.catch(() => {})
  assert.equal(result, 'cancelled')
  assert.equal(added.size, 0)
  assert.equal(readingFontCss('CancelledFont'), '')
})

test('cancellation exits stalled fetch and stream reads without publishing', async t => {
  const previous = { fetch: globalThis.fetch, FontFace: globalThis.FontFace, document: globalThis.document }
  t.after(() => Object.assign(globalThis, previous))
  const added = new Set()
  globalThis.document = { fonts: { add: face => added.add(face), delete: face => added.delete(face) } }
  globalThis.FontFace = class { async load() { return this } }
  for (const stage of ['fetch', 'stream']) {
    let started = false, release, cancelled = false
    globalThis.fetch = stage === 'fetch'
      ? () => new Promise(resolve => { started = true; release = () => resolve(new Response(new Uint8Array([0, 1, 0, 0, 42]))) })
      : async () => new Response(new ReadableStream({
        pull() { started = true; return new Promise(resolve => { release = resolve }) },
        cancel() { cancelled = true },
      }))
    const controller = new AbortController()
    const pending = loadReadingFont('Cancelled-' + stage, 'https://font.example.test/font.ttf', { signal: controller.signal })
    const rejected = assert.rejects(pending, /取消/)
    while (!started) await new Promise(resolve => setTimeout(resolve, 0))
    controller.abort()
    await rejected
    release()
    await new Promise(resolve => setTimeout(resolve, 0))
    assert.equal(added.size, 0)
    if (stage === 'stream') assert.equal(cancelled, true)
  }
})

test('the thirty-second deadline also exits a fetch that ignores abort', async t => {
  const previous = { fetch: globalThis.fetch, FontFace: globalThis.FontFace, document: globalThis.document, setTimeout: globalThis.setTimeout }
  t.after(() => Object.assign(globalThis, previous))
  globalThis.document = { fonts: { add() { assert.fail('timed-out font published') }, delete() {} } }
  globalThis.FontFace = class { async load() { return this } }
  globalThis.fetch = () => new Promise(() => {})
  globalThis.setTimeout = (callback, ms, ...args) => previous.setTimeout(callback, ms === 30_000 ? 10 : ms, ...args)
  await assert.rejects(loadReadingFont('TimedOutFont', 'https://font.example.test/font.ttf'), /超时/)
})

test('concurrent families recheck the shared byte budget at publication', async t => {
  const previous = { fetch: globalThis.fetch, FontFace: globalThis.FontFace, document: globalThis.document }
  t.after(() => Object.assign(globalThis, previous))
  const added = new Set()
  const complete = []
  globalThis.document = { fonts: { add: face => added.add(face), delete: face => added.delete(face) } }
  globalThis.FontFace = class {
    load() { return new Promise(resolve => complete.push(() => resolve(this))) }
  }
  globalThis.fetch = async () => new Response(new Uint8Array(23 * 1024 * 1024), { headers: { 'content-type': 'font/woff2' } })
  const pending = ['BudgetA', 'BudgetB', 'BudgetC'].map(name => loadReadingFont(name, 'https://font.example.test/font.woff2'))
  const outcome = Promise.allSettled(pending)
  while (complete.length < 3) await new Promise(resolve => setTimeout(resolve, 0))
  complete.forEach(resolve => resolve())
  const results = await outcome
  assert.equal(results.filter(result => result.status === 'fulfilled').length, 2)
  assert.equal(added.size, 2)
  assert.match(results.find(result => result.status === 'rejected').reason.message, /总量过大/)
})

test('large fonts remain usable for text but SVG cards stay within the encoded-image budget', async t => {
  const previous = { fetch: globalThis.fetch, FontFace: globalThis.FontFace, document: globalThis.document }
  t.after(() => Object.assign(globalThis, previous))
  globalThis.document = { fonts: { add() {}, delete() {} } }
  globalThis.FontFace = class { async load() { return this } }
  globalThis.fetch = async () => new Response(new Uint8Array(513 * 1024), { headers: { 'content-type': 'font/woff2' } })
  await loadReadingFont('LargeFont', 'https://font.example.test/font.woff2')
  assert.equal(readingFontCss('LargeFont'), '')
  const image = 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg"><text>示例卡片</text></svg>')
  const outputs = Array.from({ length: 10 }, () => withReadingFont(image, 'LargeFont'))
  for (const output of outputs) {
    const svg = decodeURIComponent(output.slice(output.indexOf(',') + 1))
    assert.doesNotMatch(svg, /@font-face|data:font\//)
    assert.match(svg, /font-family/)
    assert.ok(output.length < 4096)
  }
  assert.ok(outputs.reduce((sum, output) => sum + output.length, 0) <= 10 * 2_800_000)
})
