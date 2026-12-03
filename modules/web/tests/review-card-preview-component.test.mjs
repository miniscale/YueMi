import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { pathToFileURL } from 'node:url'

const require = createRequire(new URL('../package.json', import.meta.url))
const { parse, compileScript } = require('vue/compiler-sfc')
const { transpileModule, ModuleKind } = require('typescript')
const { createSSRApp } = require('vue')
const { renderToString } = require('vue/server-renderer')

async function component(name) {
  const path = new URL(`../src/components/${name}.vue`, import.meta.url)
  const { descriptor, errors } = parse(readFileSync(path, 'utf8'))
  assert.deepEqual(errors, [])
  const compiled = compileScript(descriptor, { id: name, inlineTemplate: true })
  const js = transpileModule(compiled.content, { compilerOptions: { module: ModuleKind.ESNext } }).outputText
    .replace(/from (['"])vue\1/g, `from ${JSON.stringify(pathToFileURL(require.resolve('vue')).href)}`)
    .replaceAll("from '@/utils/reviewCardPreview'", `from ${JSON.stringify(new URL('../src/utils/reviewCardPreview.js', import.meta.url).href)}`)
  return (await import(`data:text/javascript;base64,${Buffer.from(js).toString('base64')}`)).default
}

const Preview = await component('ReviewCardPreview')
const ColorField = await component('ReviewCardColorField')
const snapshot = () => ({
  showTypes: ['authorSay', 'chapterSay'],
  template: {
    showAvatar: true, authorSayTitle: '${authorName}', chapterSayTitle: '本章说',
    replyCount: '${replyCount}条回复', groupNumber: '${number}',
    reviewDetails: '${time} · 赞 ${agreeAmount}', reviewDetailsNoTime: '赞 ${agreeAmount}',
  },
  typography: { items: {} },
})

async function render(kind, draft = snapshot()) {
  return renderToString(createSSRApp(Preview, { snapshot: draft, expanded: true, kind }))
}

test('preview renders a real separator and each avatar toggle only affects its own card', async () => {
  const draft = snapshot()
  draft.template.showAuthorAvatar = false
  assert.doesNotMatch(await render('authorSay', draft), /class="sample-avatar"/)
  const chapter = await render('chapterSay', draft)
  assert.equal((chapter.match(/class="sample-avatar"/g) || []).length, 2)
  assert.match(chapter, /class="sample-divider"[^>]*role="separator"/)
  draft.template.showChapterAvatar = false
  draft.template.divider = { thicknessDp: 0 }
  const hidden = await render('chapterSay', draft)
  assert.doesNotMatch(hidden, /class="sample-avatar"/)
  assert.match(hidden, /class="sample-divider"[^>]*display:none/)
})

test('preview applies Android alpha and exposes day/night choices', async () => {
  const draft = snapshot()
  draft.template.textColors = { 'chapterSay.body': { day: '#80112233' } }
  draft.template.cardBackground = { chapterSay: { day: '#123456' } }
  const html = await render('chapterSay', draft)
  assert.match(html, /background-color:#123456/)
  assert.match(html, /color:#11223380/)
  assert.match(html, /aria-label="预览日夜模式"/)
  assert.match(html, /value="night"/)
})

test('color picker preserves valid Android alpha, repairs invalid color input and emits new objects', () => {
  function inputs(value) {
    const emitted = []
    const render = ColorField.setup({ value, label: '正文' }, { emit: (...args) => emitted.push(args) })
    const root = render({}, [])
    const rows = root.children[0].children
    return { day: rows[0].children[1].children, emitted }
  }
  const value = { day: '#80112233', night: '#abcdef' }
  const valid = inputs(value)
  valid.day[0].props.onInput({ target: { value: '#112244' } })
  assert.deepEqual(valid.emitted, [['update', { day: '#80112244', night: '#abcdef' }]])
  assert.equal(value.day, '#80112233')
  const invalid = inputs({ day: '#ZZ112233' })
  invalid.day[0].props.onInput({ target: { value: '#112244' } })
  assert.deepEqual(invalid.emitted, [['update', { day: '#112244' }]])
  valid.day[1].props.onInput({ target: { value: '' } })
  assert.deepEqual(valid.emitted[1], ['update', { night: '#abcdef' }])
})

test('color editor marks unsafe text invalid, keeps inputs disabled during saves, and names both modes', async () => {
  const html = await renderToString(createSSRApp(ColorField, { value: { day: 'url(x)', night: '#80112233' }, label: '正文', disabled: true }))
  assert.match(html, /aria-label="正文日间颜色"[^>]*disabled[^>]*aria-invalid="true"/)
  assert.match(html, /aria-label="正文夜间颜色"[^>]*disabled[^>]*aria-invalid="false"/)
  assert.match(html, /value="#112233"/)
})
