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
globalThis.__reviewTestAPI = { getParagraphReviews: input => new Promise(resolve => pending.push({ input, resolve })) }
async function setup(name, props) {
  const { descriptor } = parse(readFileSync(new URL(`../src/components/${name}.vue`, import.meta.url), 'utf8'))
  const script = compileScript(descriptor, { id: name })
  const js = transpileModule(script.content, { compilerOptions: { module: ModuleKind.ESNext } }).outputText
    .replace(/from (['"])vue\1/g, `from ${JSON.stringify(pathToFileURL(require.resolve('vue')).href)}`)
    .replace(/import API from ['"]@api['"];?/, 'const API = globalThis.__reviewTestAPI;')
    .replace(/import ParagraphReviewItem from [^;]+;/, 'const ParagraphReviewItem = {};')
    .replace(/import \{[^}]+\} from ['"]element-plus['"];?/, '')
    .replace(/from ['"]@\/utils\/paragraphReview.js['"]/g, `from ${JSON.stringify(new URL('../src/utils/paragraphReview.js', import.meta.url).href)}`)
  const component = (await import(`data:text/javascript;base64,${Buffer.from(js).toString('base64')}`)).default
  return component.setup(props, { expose() {} })
}
const deliver = (request, items = []) => request.resolve({ data: { isSuccess:true, data:{ mode:'native', sessionId:'s', page:0, items, quote:'短引用', hasMore:false } } })

test('whole-card toggle ignores controls, links and nested reply cards', async () => {
  const item = await setup('ParagraphReviewItem', {item:{id:'root',content:'长评论'}})
  item.contentElement.value = {clientHeight:40,scrollHeight:80}
  item.measureContent()
  const card = {}
  const target = {closest: selector => selector === '.review-card' ? card : null}
  item.toggleCard({target,currentTarget:card})
  assert.equal(item.contentExpanded.value, true)
  const control = {closest: selector => selector === '.review-card' ? card : {}}
  item.toggleCard({target:control,currentTarget:card})
  assert.equal(item.contentExpanded.value, true)
  const nested = {closest: () => ({})}
  item.toggleCard({target:nested,currentTarget:card})
  assert.equal(item.contentExpanded.value, true)
  item.toggleCard({target,currentTarget:card})
  assert.equal(item.contentExpanded.value, false)
})

test('reply loading does not collapse, duplicate requests are guarded, and failures retry', async () => {
  const panel = await setup('ParagraphReviewPanel', {bookUrl:'book', chapterIndex:0, paragraphId:'1'})
  deliver(pending.shift()); await nextTick(); await nextTick()
  const item = {id:'root', replies:[], replyCount:1}
  const first = panel.toggleReplies(item)
  assert.equal(pending.length, 1)
  await panel.toggleReplies(item)
  assert.equal(panel.replies.root.expanded, true)
  assert.equal(pending.length, 1)
  pending.shift().resolve({data:{isSuccess:false,errorMsg:'失败'}})
  await first
  assert.equal(panel.replies.root.error, '失败')
  const retry = panel.loadReplies(item)
  assert.equal(panel.replies.root.loading, true)
  deliver(pending.shift(), [{id:'reply'}]); await retry
  assert.equal(panel.visibleReplies(item)[0].id, 'reply')
})

test('quote toggle exists only for measured overflow and expansion preserves the collapse affordance', async () => {
  const panel = await setup('ParagraphReviewPanel', {bookUrl:'book', chapterIndex:0, paragraphId:'1'})
  deliver(pending.shift()); await nextTick(); await nextTick()
  panel.quoteElement.value = { clientHeight:40, scrollHeight:40 }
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
