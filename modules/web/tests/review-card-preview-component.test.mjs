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
    .replaceAll("from '@/utils/reviewCardColors'", `from ${JSON.stringify(new URL('../src/utils/reviewCardColors.js', import.meta.url).href)}`)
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

test('preview renders independent avatar dimensions and CSS applies them only to avatar rows', async () => {
  const draft = snapshot()
  draft.template.avatars = { authorSay: { sizeDp: 8, gapDp: 0, cornerRadiusDp: 0 }, chapterSay: { sizeDp: 48, gapDp: 21, cornerRadiusDp: 4 } }
  const author = await render('authorSay', draft)
  const chapter = await render('chapterSay', draft)
  assert.match(author, /--avatar-size:8px;--avatar-gap:0px;--avatar-corner:0px/)
  assert.match(chapter, /--avatar-size:48px;--avatar-gap:21px;--avatar-corner:4px/)
  const source = readFileSync(new URL('../src/components/ReviewCardPreview.vue', import.meta.url), 'utf8')
  assert.match(source, /\.avatar-row \{[^}]*gap: var\(--avatar-gap\)/)
  assert.match(source, /\.sample-avatar \{[^}]*border-radius: var\(--avatar-corner\);[^}]*overflow: hidden/)
  assert.match(source, /\.detail-row, \.avatar-row, \.review-row \{[^}]*gap: var\(--card-gap\)/)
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

function colorInputs(value, defaults = { day: '#eaeede', night: '#2c2c2e' }) {
  const emitted = []
  const props = { value, defaults, label: '正文' }
  const render = ColorField.setup(props, { emit: (...args) => emitted.push(args) })
  function inputs() {
    const found = []
    function walk(node) {
      if (!node || typeof node !== 'object') return
      if (node.type === 'input') found.push(node)
      if (Array.isArray(node.children)) node.children.forEach(walk)
    }
    walk(render({}, []))
    return found
  }
  return { props, inputs, emitted }
}

const inputEvent = value => ({ target: { value } })

test('color picker preserves exact Android alpha, repairs invalid color input and emits new objects', () => {
  const value = { day: '#81112233', night: '#abcdef' }
  const valid = colorInputs(value)
  valid.inputs()[0].props.onInput(inputEvent('#112244'))
  assert.deepEqual(valid.emitted, [['update', { day: '#81112244', night: '#abcdef' }]])
  assert.equal(value.day, '#81112233')
  const invalid = colorInputs({ day: '#ZZ112233' })
  invalid.inputs()[0].props.onInput(inputEvent('#112244'))
  assert.deepEqual(invalid.emitted, [['update', { day: '#112244' }]])
  valid.inputs()[1].props.onInput(inputEvent(''))
  assert.deepEqual(valid.emitted[1], ['update', { night: '#abcdef' }])
})

test('empty colors show actual default RGB and hex placeholders and follow new defaults without overrides', () => {
  const field = colorInputs({ night: '#abcdef' })
  assert.equal(field.inputs()[0].props.value, '#eaeede')
  assert.equal(field.inputs()[1].props.value, '')
  assert.equal(field.inputs()[1].props.placeholder, '#eaeede')
  field.props.defaults = { day: '#123456', night: '#111111' }
  assert.equal(field.inputs()[0].props.value, '#123456')
  assert.equal(field.inputs()[1].props.placeholder, '#123456')
  assert.equal(field.inputs()[3].props.value, '#abcdef')
  assert.deepEqual(field.emitted, [])
})

test('transparency edits use default RGB, encode Android alpha and retain the other mode', () => {
  const field = colorInputs({ night: '#abcdef' })
  const alpha = field.inputs()[2]
  assert.equal(alpha.props.type, 'number')
  assert.equal(alpha.props.min, '0')
  assert.equal(alpha.props.max, '100')
  alpha.props.onInput(inputEvent('50'))
  assert.deepEqual(field.emitted[0], ['update', { day: '#80eaeede', night: '#abcdef' }])
  alpha.props.onInput(inputEvent('100'))
  assert.deepEqual(field.emitted[1], ['update', { day: '#00eaeede', night: '#abcdef' }])
  alpha.props.onInput(inputEvent('0'))
  assert.deepEqual(field.emitted[2], ['update', { day: '#ffeaeede', night: '#abcdef' }])
})

test('color editor marks unsafe text invalid, keeps inputs disabled during saves, and names both modes', async () => {
  const html = await renderToString(createSSRApp(ColorField, { value: { day: 'url(x)', night: '#80112233' }, label: '正文', disabled: true }))
  assert.match(html, /aria-label="正文日间颜色"[^>]*disabled[^>]*aria-invalid="true"/)
  assert.match(html, /aria-label="正文夜间颜色"[^>]*disabled[^>]*aria-invalid="false"/)
  assert.match(html, /value="#112233"/)
})
