import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { pathToFileURL } from 'node:url'

const require = createRequire(new URL('../package.json', import.meta.url))
const { parse, compileScript } = require('vue/compiler-sfc')
const { transpileModule, ModuleKind, ScriptTarget } = require('typescript')
const { effectScope, nextTick } = require('vue')
const { descriptor } = parse(readFileSync(new URL('../src/views/ReviewCardSettings.vue', import.meta.url), 'utf8'))
const compiled = compileScript(descriptor, { id: 'ReviewCardEditorTest' })
const stub = 'data:text/javascript,export default {}'
const content = transpileModule(compiled.content, { compilerOptions: { module: ModuleKind.ESNext, target: ScriptTarget.ES2022 } }).outputText
  .replace(/from (['"])vue\1/g, `from ${JSON.stringify(pathToFileURL(require.resolve('vue')).href)}`)
  .replace(/import \{[^}]+\} from ['"]vue-router['"];?/, 'const useRouter = () => globalThis.__editorTest.router; const onBeforeRouteLeave = guard => { globalThis.__editorTest.guard = guard }')
  .replace(/import ajax from ['"]@\/api\/axios['"];?/, 'const ajax = { get: (...args) => globalThis.__editorTest.get(...args), post: (...args) => globalThis.__editorTest.post(...args) }')
  .replace(/from ['"]@\/components\/[^'"]+['"]/g, `from ${JSON.stringify(stub)}`)
  .replaceAll("from '@/utils/reviewCardSettings'", `from ${JSON.stringify(new URL('../src/utils/reviewCardSettings.js', import.meta.url).href)}`)
  .replaceAll("from '@/utils/reviewCardPreview'", `from ${JSON.stringify(new URL('../src/utils/reviewCardPreview.js', import.meta.url).href)}`)
  .replaceAll("from '@/utils/reviewCardFields'",  `from ${JSON.stringify(new URL('../src/utils/reviewCardFields.js', import.meta.url).href)}`)
  .replaceAll("from '@/utils/reviewCardColors'", `from ${JSON.stringify(new URL('../src/utils/reviewCardColors.js', import.meta.url).href)}`)
  .replace(/\bonMounted\(/g, 'globalThis.__editorTest.onMounted(')
  .replace(/\bonBeforeUnmount\(/g, 'globalThis.__editorTest.onBeforeUnmount(')
const Editor = (await import(`data:text/javascript;base64,${Buffer.from(content).toString('base64')}`)).default

function snapshot(revision = '9007199254740993') {
  return {
    v: 1, revision, showTypes: ['chapterSay'], convertLegacySvg: true,
    template: { v: 1, paddingEm: 0.75, gapEm: 0.55, cornerRadiusEm: 0.5, bodyTextScale: 1, titleTextScale: 1, detailTextScale: 0.85, showAvatar: true, godReviewTitle: '神评', authorReviewTitle: '作家评论', authorSayTitle: '${authorName}', chapterSayTitle: '本章说', replyCount: '查看${replyCount}条回复 >', groupNumber: '${number}, 申请加群', reviewDetails: '${time} · 赞 ${agreeAmount}', reviewDetailsNoTime: '赞 ${agreeAmount}' },
    typography: { v: 2, items: Object.fromEntries(['godReview.label', 'godReview.body', 'authorReview.label', 'authorReview.body', 'authorSay.title', 'authorSay.body', 'authorSay.groupIntro', 'authorSay.groupName', 'authorSay.groupTips', 'authorSay.groupNumber', 'authorSay.reply', 'authorSay.footer', 'authorSay.ribbonBadge', 'chapterSay.title', 'chapterSay.totalCount', 'chapterSay.userName', 'chapterSay.body', 'chapterSay.time', 'chapterSay.likes'].map(key => [key, { sizeSp: 16, lineSpacingMultiplier: 1, paragraphSpacingDp: 0 }])) }, styleSource: 'web', legacyTextSize: 16,
  }
}
const wire = value => JSON.stringify(value).replace(/"revision":"([0-9]+)"/, '"revision":$1')
function setup() {
  const callbacks = []
  const pushes = []
  const requests = []
  const state = {
    guard: null, get: async () => ({ data: { isSuccess: true, data: wire(snapshot()) } }),
    post: async (_url, raw) => { requests.push(raw); return { data: { isSuccess: true, data: raw.replace('9007199254740993', '9007199254740994') } } },
    router: { push: async to => { pushes.push(to) } },
    onMounted() {}, onBeforeUnmount(callback) { callbacks.push(callback) },
  }
  globalThis.window = { removeEventListener() {} }
  globalThis.__editorTest = state
  const scope = effectScope()
  const editor = scope.run(() => Editor.setup({}, { expose() {} }))
  editor.accept(wire(snapshot()))
  return { editor, state, pushes, requests, cleanup() { callbacks.forEach(fn => fn()); scope.stop(); delete globalThis.__editorTest } }
}

test('appearance edits share geometry and background within each pair while avatars stay independent', () => {
  const ctx = setup()
  try {
    const { editor } = ctx
    editor.selectedKind.value = 'godReview'
    editor.updateAppearance('paddingEm', 1.25)
    editor.updateBackground({ day: '#80112233' })
    editor.selectedKind.value = 'authorReview'
    assert.equal(editor.currentAppearance.value.paddingEm, 1.25)
    assert.equal(editor.snapshot.value.template.cardBackground.authorReview.day, '#80112233')
    editor.selectedKind.value = 'authorSay'
    assert.equal(editor.currentAppearance.value.paddingEm, 0.75)
    editor.updateAppearance('paddingEm', 0.25)
    editor.avatarVisible.value = false
    editor.selectedKind.value = 'chapterSay'
    assert.equal(editor.currentAppearance.value.paddingEm, 0.25)
    assert.equal(editor.avatarVisible.value, true)
    assert.equal(editor.snapshot.value.template.paddingEm, 0.75)
  } finally { ctx.cleanup() }
})

test('typography owns avatar controls and content spacing instead of appearance or background', () => {
  const source = descriptor.template.content
  const appearance = source.slice(source.indexOf('<h2>卡片外观'), source.indexOf('<h2>背景'))
  const background = source.slice(source.indexOf('<h2>背景'), source.indexOf('<h2>评论分隔线'))
  const typography = source.slice(source.indexOf('<h2>文字排版'))
  assert.doesNotMatch(appearance, /gapEm|内容间距/)
  assert.doesNotMatch(background, /v-model="avatarVisible"/)
  assert.match(typography, /v-model="avatarVisible"/)
  for (const key of ['sizeDp', 'gapDp', 'cornerRadiusDp']) assert.ok(typography.includes(`updateAvatar('${key}', $event)`))
  assert.match(typography, /v-else label="内容间距（em）"/)
})

test('avatar defaults are read-only, individual edits and clearing preserve other fields and legacy spacing', () => {
  const ctx = setup()
  try {
    const { editor } = ctx
    const before = JSON.stringify(editor.snapshot.value)
    assert.deepEqual(editor.currentAvatar.value, { sizeDp: 32, gapDp: 9, cornerRadiusDp: 16 })
    assert.equal(JSON.stringify(editor.snapshot.value), before)
    assert.equal(editor.dirty.value, false)
    editor.updateAvatar('sizeDp', 45)
    editor.updateAvatar('gapDp', 0)
    assert.equal(editor.currentAvatar.value.cornerRadiusDp, 22.5)
    editor.selectedKind.value = 'authorSay'
    assert.equal(editor.currentAvatar.value.sizeDp, 32)
    editor.updateAvatar('cornerRadiusDp', 0)
    editor.selectedKind.value = 'chapterSay'
    assert.equal(editor.currentAvatar.value.sizeDp, 45)
    editor.updateAvatar('sizeDp', undefined)
    assert.equal(editor.currentAvatar.value.sizeDp, 32)
    assert.equal(editor.currentAvatar.value.gapDp, 0)
    assert.equal(editor.snapshot.value.template.gapEm, 0.55)
    editor.selectedKind.value = 'godReview'
    editor.updateAppearance('gapEm', 1.5)
    editor.selectedKind.value = 'authorReview'
    assert.equal(editor.currentAppearance.value.gapEm, 1.5)
    assert.equal(editor.snapshot.value.template.gapEm, 0.55)
  } finally { ctx.cleanup() }
})

// 运行真实 SFC 的 setup，只替换 HTTP 与路由边界。
test('dirty navigation offers a choice and only leaves after a successful save or explicit discard', async () => {
  const ctx = setup()
  try {
    const { editor, state, pushes } = ctx
    editor.snapshot.value.template.chapterSayTitle = '编辑中的本章说'
    assert.equal(state.guard({ fullPath: '/' }), false)
    assert.equal(editor.pendingLeave.value, '/')
    state.post = async () => ({ data: { isSuccess: false, errorMsg: '版本冲突' } })
    await editor.leave(true)
    assert.equal(pushes.length, 0)
    assert.equal(editor.dirty.value, true)
    assert.match(editor.error.value, /版本冲突/)
    assert.equal(editor.pendingLeave.value, '/')
    assert.equal(editor.leaving.value, false)
    assert.equal(editor.autoSavePaused.value, true)
    editor.continueEditing()
    assert.equal(editor.pendingLeave.value, '')
    assert.equal(state.guard({ fullPath: '/' }), false)
    await editor.leave(false)
    assert.deepEqual(pushes, ['/'])
  } finally { ctx.cleanup() }
})

test('leave dialog closes as continue-editing and blocks close or repeated actions throughout save/navigation', async () => {
  const ctx = setup()
  try {
    const { editor, state, pushes } = ctx
    editor.snapshot.value.template.chapterSayTitle = '未保存'
    state.guard({ fullPath: '/books' })
    editor.closeLeaveDialog()
    assert.equal(editor.pendingLeave.value, '')
    assert.equal(editor.dirty.value, true)
    state.guard({ fullPath: '/books' })
    let complete
    let uploads = 0
    state.post = async (_url, raw) => { uploads++; return new Promise(resolve => { complete = () => resolve({ data: { isSuccess: true, data: raw } }) }) }
    const leaving = editor.leave(true)
    editor.closeLeaveDialog()
    editor.continueEditing()
    await editor.leave(false)
    await editor.leave(true)
    assert.equal(editor.pendingLeave.value, '/books')
    assert.equal(uploads, 1)
    assert.deepEqual(pushes, [])
    assert.equal(state.guard({ fullPath: '/different-route' }), false)
    assert.equal(editor.pendingLeave.value, '/books')
    let finishNavigation
    state.router.push = async target => {
      assert.equal(state.guard({ fullPath: target }), true)
      pushes.push(target)
      return new Promise(resolve => { finishNavigation = resolve })
    }
    complete()
    await new Promise(resolve => setImmediate(resolve))
    assert.equal(editor.leaving.value, true)
    assert.equal(state.guard({ fullPath: '/other' }), false)
    assert.equal(state.guard({ fullPath: '/books' }), false)
    assert.equal(editor.pendingLeave.value, '/books')
    editor.closeLeaveDialog()
    await editor.leave(false)
    assert.deepEqual(pushes, ['/books'])
    finishNavigation()
    await leaving
    assert.equal(editor.leaving.value, false)
  } finally { ctx.cleanup() }
})

test('leave confirmation uses a dialog with protected mask, guarded close and visible save errors', () => {
  const source = descriptor.template.content
  const dialog = source.slice(source.indexOf('<el-dialog'), source.indexOf('</el-dialog>'))
  assert.ok(dialog)
  assert.match(dialog, /:model-value="!!pendingLeave"/)
  assert.match(dialog, /:close-on-click-modal="false"/)
  assert.match(dialog, /:before-close="closeLeaveDialog"/)
  assert.match(dialog, /:close-on-press-escape="!busy && !leaving"/)
  assert.match(dialog, /:show-close="!busy && !leaving"/)
  assert.match(dialog, /v-if="error" role="alert"/)
  for (const action of ['leave(true)', 'leave(false)', 'continueEditing']) assert.ok(dialog.includes(`@click="${action}"`))
})

test('save-and-leave can finish a pending navigation after an in-flight request leaves no dirty edits', async () => {
  const ctx = setup()
  try {
    const { editor, state, pushes, requests } = ctx
    editor.busy.value = true
    assert.equal(state.guard({ fullPath: '/books' }), false)
    editor.busy.value = false
    assert.equal(editor.dirty.value, false)
    await editor.leave(true)
    assert.deepEqual(pushes, ['/books'])
    assert.equal(requests.length, 0)
  } finally { ctx.cleanup() }
})

test('save keeps the exact server revision and updates the baseline only on success', async () => {
  const ctx = setup()
  try {
    const { editor, requests, state, pushes } = ctx
    editor.snapshot.value.template.chapterSayTitle = '新标题'
    state.guard({ fullPath: '/' })
    await editor.leave(true)
    assert.deepEqual(pushes, ['/'])
    assert.match(requests[0], /"revision":9007199254740993/)
    assert.equal(editor.snapshot.value.revision, '9007199254740994')
    assert.equal(editor.dirty.value, false)
  } finally { ctx.cleanup() }
})

test('a delayed save preserves later edits and does not leave with them unsaved', async () => {
  const ctx = setup()
  try {
    const { editor, state, pushes } = ctx
    let complete
    state.post = async (_url, raw) => new Promise(resolve => { complete = () => resolve({ data: { isSuccess: true, data: raw.replace('9007199254740993', '9007199254740994') } }) })
    editor.snapshot.value.template.paddingEm = 1
    state.guard({ fullPath: '/' })
    const leaving = editor.leave(true)
    editor.snapshot.value.template.paddingEm = 2
    complete()
    await leaving
    assert.equal(editor.snapshot.value.template.paddingEm, 2)
    assert.equal(editor.snapshot.value.revision, '9007199254740994')
    assert.equal(editor.dirty.value, true)
    assert.equal(pushes.length, 0)
  } finally { ctx.cleanup() }
})

test('reloading a dirty draft waits for the explicit discard action and preserves it on a read error', async () => {
  const ctx = setup()
  try {
    const { editor, state } = ctx
    editor.snapshot.value.template.chapterSayTitle = '未保存'
    let reads = 0
    state.get = async () => { reads++; throw new Error('连接失败') }
    await editor.load()
    assert.equal(reads, 0)
    assert.equal(editor.reloadRequested.value, true)
    await editor.load(true)
    assert.equal(reads, 1)
    assert.equal(editor.snapshot.value.template.chapterSayTitle, '未保存')
    assert.equal(editor.autoSavePaused.value, true)
  } finally { ctx.cleanup() }
})

test('autosave debounces changes and a failed upload pauses retries', async () => {
  const ctx = setup()
  try {
    const { editor, state } = ctx
    let uploads = 0
    state.post = async () => { uploads++; throw new Error('断线') }
    editor.autoSave.value = true
    editor.snapshot.value.template.chapterSayTitle = '一'
    await nextTick()
    editor.snapshot.value.template.chapterSayTitle = '二'
    await nextTick()
    await new Promise(resolve => setTimeout(resolve, 850))
    assert.equal(uploads, 1)
    assert.equal(editor.autoSavePaused.value, true)
    editor.snapshot.value.template.chapterSayTitle = '三'
    await nextTick()
    await new Promise(resolve => setTimeout(resolve, 850))
    assert.equal(uploads, 1)
    assert.equal(editor.snapshot.value.template.chapterSayTitle, '三')
  } finally { ctx.cleanup() }
})

test('invalid imports do not replace the draft, valid imports pause autosave and retain the loaded revision', async () => {
  const ctx = setup()
  try {
    const { editor, requests } = ctx
    editor.autoSave.value = true
    const before = JSON.stringify(editor.snapshot.value)
    await editor.importSettings({ target: { files: [{ size: 2, text: async () => '{}' }], value: 'file' } })
    assert.equal(JSON.stringify(editor.snapshot.value), before)
    const imported = snapshot('123')
    imported.template.chapterSayTitle = '导入标题'
    await editor.importSettings({ target: { files: [{ size: 1500, text: async () => JSON.stringify(imported) }], value: 'file' } })
    assert.equal(editor.snapshot.value.template.chapterSayTitle, '导入标题')
    assert.equal(editor.snapshot.value.revision, '9007199254740993')
    assert.equal(editor.autoSavePaused.value, true)
    await nextTick()
    await new Promise(resolve => setTimeout(resolve, 850))
    assert.equal(requests.length, 0)
  } finally { ctx.cleanup() }
})
