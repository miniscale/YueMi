import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { subsetFontBytes } from '../src/utils/readingFontSubsetCore.js'

const font = new Uint8Array(await readFile(new URL('../src/assets/fonts/popfont.ttf', import.meta.url)))
const view = new DataView(font.buffer, font.byteOffset, font.byteLength)
const entries = Array.from({ length: view.getUint16(4) }, (_, i) => 12 + i * 16)
const os2 = entries.find(offset => view.getUint32(offset) === 0x4f532f32)
assert.notEqual(os2, undefined)

test('字体禁止嵌入、禁止子集或仅位图时，在进入 WASM 前拒绝', () => {
  for (const flag of [0x0002, 0x0100, 0x0200]) {
    const bytes = font.slice(), data = new DataView(bytes.buffer)
    data.setUint16(data.getUint32(os2 + 8) + 8, flag)
    assert.throws(() => subsetFontBytes(null, bytes, '目录'), /不允许此类子集嵌入/)
  }
  const invalid = font.slice(), invalidView = new DataView(invalid.buffer)
  invalidView.setUint32(entries.at(-1) + 8, font.length)
  invalidView.setUint32(entries.at(-1) + 12, 1)
  assert.throws(() => subsetFontBytes(null, invalid, '目录'), /字体表越界/)
})

test('真实 HarfBuzz 子集保留 sfnt，并在无效输入后仍可继续', async () => {
  const { instance } = await WebAssembly.instantiate(await readFile(new URL(import.meta.resolve('harfbuzzjs/dist/harfbuzz-subset.wasm'))))
  const hb = instance.exports; hb._initialize()
  assert.throws(() => subsetFontBytes(hb, font, String.fromCodePoint(...Array.from({ length: 4097 }, (_, i) => 0x4e00 + i))), /字符集过大/)
  const padded = new Uint8Array(513 * 1024); padded.set(font)
  const subset = subsetFontBytes(hb, padded, '目录')
  assert.ok(subset.length > 0 && subset.length <= 512 * 1024)
  assert.equal(new DataView(subset.buffer).getUint32(0), 0x00010000)
  assert.throws(() => subsetFontBytes(hb, new Uint8Array(24 * 1024 * 1024 + 1), '目录'), /大小无效/)
  assert.ok(subsetFontBytes(hb, font, '目录').length > 0)
})
