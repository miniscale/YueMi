import test from 'node:test'
import assert from 'node:assert/strict'
import * as readingFonts from '../src/utils/readingFont.js'
const { loadReadingFont, readingFontCss } = readingFonts
import { renderChapterImages } from '../src/utils/paragraphReview.js'

// 字节与 Worker 在此受控；真实字形另由浏览器夹具逐像素验证。
test('卡片字体子集：请求合并、资源上限、失败及代次隔离', async t => {
  const saved = Object.fromEntries(['fetch', 'FontFace', 'document', 'Worker', 'setTimeout'].map(key => [key, globalThis[key]]))
  const workers = []
  class FakeWorker {
    constructor() { this.terminated = false; workers.push(this) }
    postMessage(message) { this.message = message }
    terminate() { this.terminated = true }
    finish(bytes = new Uint8Array([0, 1, 0, 0])) { this.onmessage?.({ data: { bytes: bytes.buffer } }) }
  }
  globalThis.Worker = FakeWorker
  globalThis.document = { fonts: { add() {}, delete() {} } }
  globalThis.FontFace = class { load() { return Promise.resolve(this) } }
  globalThis.fetch = async () => {
    const bytes = new Uint8Array(513 * 1024); bytes.set([0, 1, 0, 0])
    return new Response(bytes, { headers: { 'content-type': 'font/ttf' } })
  }
  const tick = () => new Promise(resolve => saved.setTimeout(resolve, 0))
  const waitFor = async predicate => { for (let i = 0; i < 30 && !predicate(); i++) await tick(); assert.ok(predicate(), '异步状态未收敛') }
  try {
    await t.test('同一字集只请求一次；三类卡片携带有限子集且仍是图片', async () => {
      await loadReadingFont('SubsetCards', 'https://fonts.invalid/card.ttf')
      const cards = [
        { v: 1, kind: 'godReview', paragraphId: '1', text: '目录' },
        { v: 1, kind: 'authorSay', authorName: '', text: '目录', groups: [], replyCount: 0, footer: '' },
        { v: 1, kind: 'chapterSay', totalCount: 1, reviews: [{ userName: '', text: '目录', createTime: '', agreeAmount: 0 }] },
      ]
      const html = cards.map(card => `<img src='native://review,${JSON.stringify({ nativeCard: Buffer.from(JSON.stringify(card)).toString('base64') })}'>`).join('')
      renderChapterImages(html, x => x, 'SubsetCards')
      await waitFor(() => workers.length === 1)
      assert.ok(workers[0].message.bytes.byteLength > 512 * 1024)
      for (let i = 0; i < 3; i++) {
        await waitFor(() => workers.length > i)
        workers[i].finish()
        await tick()
      }
      const output = renderChapterImages(html, x => x, 'SubsetCards')
      const images = [...output.matchAll(/src="([^"]+)"/g)].map(match => decodeURIComponent(match[1]))
      assert.equal(images.length, 3)
      for (const image of images) { assert.match(image, /@font-face/); assert.ok(image.length < 8192) }
      assert.doesNotMatch(output, /<(?:svg|style)\b/i)
      const count = workers.length
      renderChapterImages(html, x => x, 'SubsetCards'); await tick()
      assert.equal(workers.length, count, '已完成的字集不得重复请求')
      assert.ok(workers.slice(0, 3).every(worker => worker.terminated))
    })
    await t.test('相同 Unicode 集按集合复用，不受文本顺序影响', async () => {
      const before = workers.length
      assert.equal(readingFontCss('SubsetCards', '乙甲甲'), '')
      assert.equal(readingFontCss('SubsetCards', '甲乙'), '')
      await waitFor(() => workers.length === before + 1)
      workers.at(-1).finish(); await tick()
      assert.match(readingFontCss('SubsetCards', '乙甲'), /@font-face/)
      assert.equal(workers.length, before + 1)
    })
    await t.test('单卡子集超限或字符集超限不嵌入、不重试', async () => {
      const before = workers.length
      readingFontCss('SubsetCards', '超限')
      await waitFor(() => workers.length === before + 1)
      workers.at(-1).finish(new Uint8Array(512 * 1024 + 1)); await tick()
      assert.equal(readingFontCss('SubsetCards', '超限'), '')
      assert.equal(readingFontCss('SubsetCards', String.fromCodePoint(...Array.from({ length: 4097 }, (_, i) => 0x4e00 + i))), '')
      await tick(); assert.equal(workers.length, before + 1)
    })
    await t.test('同名字体替换取消旧子集，迟到结果不能覆盖新代次', async () => {
      await loadReadingFont('SubsetRace', 'https://fonts.invalid/old.ttf')
      readingFontCss('SubsetRace', '旧字')
      await tick(); const old = workers.at(-1)
      await loadReadingFont('SubsetRace', 'https://fonts.invalid/new.ttf')
      assert.ok(old.terminated)
      old.finish(); await tick()
      assert.equal(readingFontCss('SubsetRace', '旧字'), '')
      await tick(); const current = workers.at(-1)
      assert.notEqual(current, old)
      current.finish(); await tick()
      assert.match(readingFontCss('SubsetRace', '旧字'), /@font-face/)
    })
    await t.test('挂起子集到期终止，下一任务仍可继续', async () => {
      globalThis.setTimeout = (callback, ms, ...args) => saved.setTimeout(callback, ms === 5000 ? 10 : ms, ...args)
      readingFontCss('SubsetCards', '超时')
      await tick(); const stuck = workers.at(-1)
      await new Promise(resolve => saved.setTimeout(resolve, 30))
      assert.ok(stuck.terminated)
      assert.equal(readingFontCss('SubsetCards', '超时'), '')
      readingFontCss('SubsetCards', '继续')
      await tick(); workers.at(-1).finish(); await tick()
      assert.match(readingFontCss('SubsetCards', '继续'), /@font-face/)
      globalThis.setTimeout = saved.setTimeout
    })
    await t.test('章节销毁释放自己的缓存与任务，不因历史章节耗尽名额', async () => {
      assert.equal(typeof readingFonts.releaseReadingFontSubsets, 'function')
      const scope = Symbol('chapter')
      for (let i = 0; i < 40; i++) {
        const before = workers.length
        readingFontCss('SubsetCards', `章节${i}`, scope); await tick()
        assert.equal(workers.length, before + 1)
        if (i % 2 === 0) { workers.at(-1).finish(); await tick() }
        const worker = workers.at(-1)
        readingFonts.releaseReadingFontSubsets(scope); await tick()
        assert.ok(worker.terminated)
      }
      assert.match(readingFontCss('SubsetCards', '甲乙'), /@font-face/, '不能删除其他范围仍在使用的字集')
    })
    await t.test('多卡缓存耗尽后失败关闭，不继续创建 Worker', async () => {
      // 每个成功结果为 512KiB；总缓存不得超过新增的 4MiB 子集配额。
      const initialCount = workers.length
      for (let i = 0; i < 12; i++) {
        const before = workers.length
        readingFontCss('SubsetCards', `容量${i}`); await tick()
        if (workers.length > before) { workers.at(-1).finish(new Uint8Array(512 * 1024)); await tick() }
      }
      assert.ok(workers.length - initialCount >= 6 && workers.length - initialCount <= 8, '应先成功填充缓存，再验证预算拒绝')
      const before = workers.length
      readingFontCss('SubsetCards', '预算耗尽'); await tick()
      assert.equal(workers.length, before)
      assert.equal(readingFontCss('SubsetCards', '预算耗尽'), '')
    })
  } finally { for (const [key, value] of Object.entries(saved)) globalThis[key] = value }
})
