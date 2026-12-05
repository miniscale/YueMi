import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { pathToFileURL } from 'node:url'
const require = createRequire(new URL('../package.json', import.meta.url))
const { parse, compileScript } = require('vue/compiler-sfc')
const { transpileModule, ModuleKind } = require('typescript')
async function component() {
  const { descriptor } = parse(
    readFileSync(
      new URL('../src/components/ReadingNumberInput.vue', import.meta.url),
      'utf8',
    ),
  )
  const compiled = compileScript(descriptor, {
    id: 'ReadingNumberInput',
    inlineTemplate: true,
  })
  const js = transpileModule(compiled.content, {
    compilerOptions: { module: ModuleKind.ESNext },
  }).outputText.replace(
    /from (['"])vue\1/g,
    `from ${JSON.stringify(pathToFileURL(require.resolve('vue')).href)}`,
  )
  return (
    await import(
      `data:text/javascript;base64,${Buffer.from(js).toString('base64')}`
    )
  ).default
}
const NumberInput = await component()
function field(overrides = {}) {
  const props = {
    modelValue: 0.2,
    min: -0.05,
    max: 0.3,
    step: 0.01,
    precision: 2,
    label: '字距',
    unit: '',
    ...overrides,
  }
  const emitted = []
  const render = NumberInput.setup(props, {
    emit: (...args) => emitted.push(args),
  })
  const nodes = () => {
    const found = []
    const walk = node => {
      if (!node || typeof node !== 'object') return
      if (node.type === 'input' || node.type === 'button') found.push(node)
      if (Array.isArray(node.children)) node.children.forEach(walk)
    }
    walk(render({}, []))
    return found
  }
  return { props, emitted, nodes }
}
test('numeric edits clamp bounds, round precision, and restore empty/invalid edits', () => {
  const f = field()
  const edit = value => f.nodes()[1].props.onChange({ target: { value } })
  edit('5')
  edit('-2')
  edit('0.156')
  edit('')
  edit('bad')
  assert.deepEqual(f.emitted, [
    ['update:modelValue', 0.3],
    ['update:modelValue', -0.05],
    ['update:modelValue', 0.16],
  ])
  const target = { value: '' }
  f.nodes()[1].props.onChange({ target })
  assert.equal(target.value, '0.20')
})
test('step buttons avoid floating point drift and stop at bounds', () => {
  const f = field({ modelValue: 0.29 })
  f.nodes()[2].props.onClick()
  assert.deepEqual(f.emitted[0], ['update:modelValue', 0.3])
  f.props.modelValue = 0.3
  assert.equal(f.nodes()[2].props.disabled, true)
  f.nodes()[0].props.onClick()
  assert.deepEqual(f.emitted[1], ['update:modelValue', 0.29])
})
test('connection entry lives in reading settings and global component retains dialog only', () => {
  const settings = readFileSync(
    new URL('../src/components/ReadSettings.vue', import.meta.url),
    'utf8',
  )
  const auth = readFileSync(
    new URL('../src/components/AuthSettings.vue', import.meta.url),
    'utf8',
  )
  assert.match(settings, /连接与令牌/)
  assert.match(settings, /authSettingsVisible\s*=\s*true/)
  assert.doesNotMatch(auth, /class="auth-settings-entry"/)
  assert.match(auth, /legado:open-auth-settings/)
  assert.match(settings, /loadFontFromURL/)
})
