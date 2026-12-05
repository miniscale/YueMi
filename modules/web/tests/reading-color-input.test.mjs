import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { pathToFileURL } from 'node:url'
const require = createRequire(new URL('../package.json', import.meta.url))
const { parse, compileScript } = require('vue/compiler-sfc')
const { transpileModule, ModuleKind } = require('typescript')
const { descriptor } = parse(readFileSync(new URL('../src/components/ReadingColorInput.vue', import.meta.url), 'utf8'))
const compiled = compileScript(descriptor, { id: 'ReadingColorInput', inlineTemplate: true })
const js = transpileModule(compiled.content, { compilerOptions: { module: ModuleKind.ESNext } }).outputText.replace(/from (['"])vue\1/g, `from ${JSON.stringify(pathToFileURL(require.resolve('vue')).href)}`)
const ColorInput = (await import(`data:text/javascript;base64,${Buffer.from(js).toString('base64')}`)).default
function field(modelValue = '#11223381') {
  const emitted = []
  const render = ColorInput.setup({ modelValue, label: '背景' }, { emit: (...args) => emitted.push(args) })
  const inputs = []
  function walk(node) {
    if (!node || typeof node !== 'object') return
    if (node.type === 'input') inputs.push(node)
    if (Array.isArray(node.children)) node.children.forEach(walk)
  }
  walk(render({}, []))
  return { inputs, emitted }
}
test('RGB edits preserve the exact alpha byte and accept existing opaque colors', () => {
  const f = field()
  assert.equal(f.inputs[0].props.value, '#112233')
  assert.equal(f.inputs[1].props.value, 49)
  f.inputs[0].props.onInput({ target: { value: '#445566' } })
  assert.deepEqual(f.emitted, [['update:modelValue', '#44556681']])
  const opaque = field('#112233')
  assert.equal(opaque.inputs[1].props.value, 0)
})
test('transparency clamps, rounds and covers opaque, half and transparent endpoints', () => {
  const f = field()
  for (const value of ['-1', '50', '100', '120', '49.7']) f.inputs[1].props.onChange({ target: { value } })
  assert.deepEqual(f.emitted.map(event => event[1]), ['#112233ff', '#11223380', '#11223300', '#11223300', '#11223380'])
})
test('empty and invalid transparency edits restore the value without emitting', () => {
  const f = field()
  for (const value of ['', 'invalid']) {
    const target = { value }
    f.inputs[1].props.onChange({ target })
    assert.equal(target.value, '49')
  }
  assert.deepEqual(f.emitted, [])
})
