import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'
import vm from 'node:vm'

function load(path) {
  const source = readFileSync(new URL(path, import.meta.url), 'utf8').replace(/^import .* from .*\.png'$/gm, '')
  const exports = {}
  const images = Object.fromEntries(['body', 'content', 'popup'].flatMap(kind => [0, 1, 2, 3, 5, 6].map(index => [`${kind}_${index}`, 'texture.png'])))
  vm.runInNewContext(ts.transpile(source, { module: ts.ModuleKind.CommonJS }), { exports, ...images })
  return exports
}

test('custom colors survive normalization and invalid CSS is rejected', () => {
  const { normalizeReadingConfig: normalize } = load('../src/utils/readingConfig.ts')
  const config = normalize({ theme: 7, customTheme: { background: '#123456', text: '#ABCDEF' } })
  assert.equal(config.theme, 7)
  assert.equal(config.customTheme.background, '#123456')
  assert.equal(config.customTheme.text.toLowerCase(), '#abcdef')
  const invalid = normalize({ customTheme: { background: 'url(https://invalid)', text: 'red;display:none' } })
  assert.equal(invalid.customTheme.background, '#faf5eb')
  assert.equal(invalid.customTheme.text, '#262626')
  assert.notEqual(normalize().customTheme, normalize().customTheme)
})

test('title size and independent text weights migrate, clamp, and survive reload', () => {
  const { normalizeReadingConfig: normalize } = load('../src/utils/readingConfig.ts')
  const defaults = normalize({ fontSize: 26 })
  assert.equal(defaults.titleFontSize, 24)
  assert.equal(defaults.titleFontWeight, 400)
  assert.equal(defaults.fontWeight, 400)
  const custom = normalize({ titleFontSize: 36, titleFontWeight: 700, fontWeight: 500 })
  const reloaded = normalize(JSON.parse(JSON.stringify(custom)))
  assert.equal(reloaded.titleFontSize, 36)
  assert.equal(reloaded.titleFontWeight, 700)
  assert.equal(reloaded.fontWeight, 500)
  const invalid = normalize({ titleFontSize: 999, titleFontWeight: -1, fontWeight: Infinity })
  assert.equal(invalid.titleFontSize, 64)
  assert.equal(invalid.titleFontWeight, 100)
  assert.equal(invalid.fontWeight, 400)
})

test('review spacing is independent, normalized, and survives reload', () => {
  const { normalizeReadingConfig: normalize } = load('../src/utils/readingConfig.ts')
  const config = normalize({ reviewLetterSpacing: 0.12, spacing: { letter: 0.03 } })
  assert.equal(config.reviewLetterSpacing, 0.12)
  assert.equal(config.spacing.letter, 0.03)
  assert.equal(normalize(JSON.parse(JSON.stringify(config))).reviewLetterSpacing, 0.12)
  assert.equal(normalize().reviewLetterSpacing, 0)
  assert.equal(normalize({ reviewLetterSpacing: 99 }).reviewLetterSpacing, 0.3)
})

test('CSS alpha colors survive normalization and custom theme rendering', () => {
  const { normalizeReadingConfig: normalize } = load('../src/utils/readingConfig.ts')
  const { resolveReadingTheme: resolve } = load('../src/config/themeConfig.ts')
  const config = normalize({ theme: 7, customTheme: { background: '#11223380', text: '#abcdef00' } })
  assert.equal(config.customTheme.background, '#11223380')
  assert.equal(config.customTheme.text, '#abcdef00')
  assert.equal(resolve(config).surface, '#11223380')
  assert.equal(resolve(config).text, '#abcdef00')
  assert.equal(normalize(JSON.parse(JSON.stringify(config))).customTheme.background, '#11223380')
})

test('every preset and the custom theme resolve reader and panel colors', () => {
  const { resolveReadingTheme: resolve } = load('../src/config/themeConfig.ts')
  for (let theme = 0; theme <= 7; theme++) {
    const result = resolve({ theme, customTheme: { background: '#112233', text: '#eeeeee' } })
    assert.ok(result.body && result.content && result.popup && result.text)
  }
  const custom = resolve({ theme: 7, customTheme: { background: '#112233', text: '#eeeeee' } })
  assert.equal(custom.content, '#112233')
  assert.equal(custom.popup, '#112233')
  assert.equal(custom.text, '#eeeeee')
  assert.equal(custom.isNight, true)
})

test('opening and closing a review cannot change reading layout geometry', () => {
  const { readingOuterWidth: width } = load('../src/utils/readingConfig.ts')
  for (const viewport of [375, 768, 1244, 1920]) for (const preferred of [640, 960, 1920]) {
    assert.equal(width(preferred, viewport, true), width(preferred, viewport, false))
  }
  const chapter = readFileSync(new URL('../src/views/BookChapter.vue', import.meta.url), 'utf8')
  assert.doesNotMatch(chapter, /:has\(\.review-panel\)/)
})
