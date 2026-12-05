import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { pathToFileURL } from 'node:url'

const require = createRequire(new URL('../package.json', import.meta.url))
const { parse, compileScript } = require('vue/compiler-sfc')
const { transpileModule, ModuleKind } = require('typescript')
const { nextTick } = require('vue')
const pending = []
globalThis.__reviewTestAPI = {
  getParagraphReviews: input =>
    new Promise(resolve => pending.push({ input, resolve })),
  getProxyImageUrl: (bookUrl, src, width) =>
    `/image?url=${bookUrl}&path=${encodeURIComponent(src)}&width=${width}`,
}
async function setup(name, props) {
  const { descriptor } = parse(
    readFileSync(
      new URL(`../src/components/${name}.vue`, import.meta.url),
      'utf8',
    ),
  )
  const script = compileScript(descriptor, { id: name })
  const js = transpileModule(script.content, {
    compilerOptions: { module: ModuleKind.ESNext },
  })
    .outputText.replace(
      /from (['"])vue\1/g,
      `from ${JSON.stringify(pathToFileURL(require.resolve('vue')).href)}`,
    )
    .replace(
      /import API from ['"]@api['"];?/,
      'const API = globalThis.__reviewTestAPI;',
    )
    .replace(
      /import ParagraphReviewItem from [^;]+;/,
      'const ParagraphReviewItem = {};',
    )
    .replace(/import \{[^}]+\} from ['"]element-plus['"];?/, '')
    .replace(
      /from ['"]@\/utils\/paragraphReview.js['"]/g,
      `from ${JSON.stringify(new URL('../src/utils/paragraphReview.js', import.meta.url).href)}`,
    )
  const component = (
    await import(
      `data:text/javascript;base64,${Buffer.from(js).toString('base64')}`
    )
  ).default
  const emitted = []
  return Object.assign(
    component.setup(props, {
      expose() {},
      emit: (...event) => emitted.push(event),
    }),
    { emitted },
  )
}
const deliver = (request, items = []) =>
  request.resolve({
    data: {
      isSuccess: true,
      data: {
        mode: 'native',
        sessionId: 's',
        page: 0,
        items,
        quote: '短引用',
        hasMore: false,
      },
    },
  })

test('failed badge image retries through the book proxy once, then falls back to its name', async () => {
  const badge = { name: '老中医白', imageUrl: 'https://example.com/badge.png' }
  const item = await setup('ParagraphReviewItem', {
    item: { id: 'r', replyCount: 0 },
    bookUrl: 'book',
  })
  assert.equal(item.badgeImageSrc(badge, 0), badge.imageUrl)
  item.retryBadgeImage(badge, 0)
  assert.match(item.badgeImageSrc(badge, 0), /^\/image\?url=book/)
  item.retryBadgeImage(badge, 0)
  assert.equal(item.badgeImageSrc(badge, 0), '')
  assert.equal(item.failedBadgeImages.value.has(0), true)
})

test('whole-card click toggles replies without collapsing comment text or hijacking controls', async () => {
  const review = { id: 'root', content: '不应被折叠的长评论', replyCount: 2 }
  const item = await setup('ParagraphReviewItem', { item: review })
  const card = {}
  const target = {
    closest: selector => (selector === '.review-card' ? card : null),
  }
  item.toggleCard({ target, currentTarget: card })
  assert.deepEqual(item.emitted, [['toggle-replies', review]])
  const control = {
    closest: selector => (selector === '.review-card' ? card : {}),
  }
  item.toggleCard({ target: control, currentTarget: card })
  assert.equal(item.emitted.length, 1)
  const nested = {
    closest: selector => (selector === '.review-card' ? {} : null),
  }
  item.toggleCard({ target: nested, currentTarget: card })
  assert.equal(item.emitted.length, 2, 'nested reply content toggles its root once')
  const reply = await setup('ParagraphReviewItem', { item: { id: 'child', replyCount: 0 }, isReply: true })
  reply.toggleCard({ target: nested, currentTarget: {} })
  assert.equal(reply.emitted.length, 0, 'child leaves the click to the root')
  const source = readFileSync(
    new URL('../src/components/ParagraphReviewItem.vue', import.meta.url),
    'utf8',
  )
  assert.doesNotMatch(source, /收起评论|展开全文|-webkit-line-clamp/)
})

test('reply loading does not collapse, duplicate requests are guarded, and failures retry', async () => {
  const panel = await setup('ParagraphReviewPanel', {
    bookUrl: 'book',
    chapterIndex: 0,
    paragraphId: '1',
  })
  deliver(pending.shift())
  await nextTick()
  await nextTick()
  const item = { id: 'root', replies: [], replyCount: 1 }
  const first = panel.toggleReplies(item)
  assert.equal(pending.length, 1)
  await panel.toggleReplies(item)
  assert.equal(panel.replies.root.expanded, true)
  assert.equal(pending.length, 1)
  pending.shift().resolve({ data: { isSuccess: false, errorMsg: '失败' } })
  await first
  assert.equal(panel.replies.root.error, '失败')
  const retry = panel.loadReplies(item)
  assert.equal(panel.replies.root.loading, true)
  deliver(pending.shift(), [{ id: 'reply' }])
  await retry
  assert.equal(panel.visibleReplies(item)[0].id, 'reply')
})

test('inline replies stay collapsed until the root card is opened and require no request', async () => {
  const panel = await setup('ParagraphReviewPanel', {
    bookUrl: 'book',
    chapterIndex: 0,
    paragraphId: '1',
  })
  deliver(pending.shift())
  await nextTick()
  await nextTick()
  const item = { id: 'inline', replies: [{ id: 'one' }], replyCount: 1 }
  assert.equal(panel.visibleReplies(item).length, 0)
  await panel.toggleReplies(item)
  assert.equal(pending.length, 0)
  assert.equal(panel.visibleReplies(item).length, 1)
  await panel.toggleReplies(item)
  assert.equal(panel.visibleReplies(item).length, 0)
})

test('quote toggle exists only for measured overflow and expansion preserves the collapse affordance', async () => {
  const panel = await setup('ParagraphReviewPanel', {
    bookUrl: 'book',
    chapterIndex: 0,
    paragraphId: '1',
  })
  deliver(pending.shift())
  await nextTick()
  await nextTick()
  panel.quoteElement.value = { clientHeight: 40, scrollHeight: 40 }
  panel.measureQuote()
  assert.equal(panel.quoteOverflowing.value, false)
  panel.quoteElement.value.scrollHeight = 80
  panel.measureQuote()
  assert.equal(panel.quoteOverflowing.value, true)
  panel.toggleQuote()
  assert.equal(panel.quoteExpanded.value, true)
  panel.quoteElement.value.clientHeight = 80
  panel.measureQuote()
  assert.equal(panel.quoteOverflowing.value, true)
})
