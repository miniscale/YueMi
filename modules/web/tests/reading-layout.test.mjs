import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'
import vm from 'node:vm'
const load = () => {
 const source = readFileSync(new URL('../src/utils/readingConfig.ts', import.meta.url), 'utf8')
 const exports = {}
 vm.runInNewContext(ts.transpile(source, { module: ts.ModuleKind.CommonJS }), { exports })
 return exports
}
test('legacy and corrupt configuration is normalized without losing width preference', () => {
 const { normalizeReadingConfig: normalize } = load()
 const old = normalize({ readWidth: 1920, spacing: { line: -99 }, font: 99, fontSize: NaN })
 assert.equal(old.readWidth, 1920)
 assert.equal(old.reviewFontSize, 16)
 assert.equal(old.fontSize, 18)
 assert.equal(old.font, 0)
 assert.equal(old.spacing.line, 0.2)
 assert.equal(old.spacing.paragraph, 1)
 assert.equal(normalize({ reviewFontSize: 99 }).reviewFontSize, 24)
 assert.equal(normalize({ readWidth: 1 }).readWidth, 640)
 assert.equal(normalize({ readWidth: Infinity }).readWidth, 800)
 assert.notEqual(normalize().spacing, normalize().spacing)
})
test('all requested viewports constrain actual width without mutating preference', () => {
 const { readingOuterWidth } = load()
 for (const viewport of [375, 768, 1244, 1920]) for (const preferred of [1, 960, 100000]) for (const panel of [false, true]) {
  const width = readingOuterWidth(preferred, viewport, panel)
  assert.ok(width > 0 && width <= viewport)
  if (viewport >= 776) assert.ok(width + (panel && viewport >= 1200 ? 440 : 0) + 136 <= viewport)
 }
})
