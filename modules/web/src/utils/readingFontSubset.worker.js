import wasmUrl from 'harfbuzzjs/dist/harfbuzz-subset.wasm?url'
import { subsetFontBytes, MAX_FONT_BYTES, MAX_CARD_CHARACTERS } from './readingFontSubsetCore.js'

// 一项任务一个 Worker；主线程无论成功、失败、取消或超时都会终止它。
self.onmessage = async ({ data }) => {
  try {
    if (!(data.bytes instanceof ArrayBuffer) || data.bytes.byteLength > MAX_FONT_BYTES ||
        typeof data.text !== 'string' || data.text.length > MAX_CARD_CHARACTERS * 2) throw new Error('字体子集输入无效')
    const response = await fetch(wasmUrl)
    if (!response.ok) throw new Error('字体子集组件加载失败')
    const { instance } = await WebAssembly.instantiate(await response.arrayBuffer())
    const hb = instance.exports
    hb._initialize()
    const bytes = subsetFontBytes(hb, new Uint8Array(data.bytes), data.text)
    self.postMessage({ bytes: bytes.buffer }, [bytes.buffer])
  } catch (error) {
    self.postMessage({ error: error instanceof Error ? error.message : '字体子集生成失败' })
  }
}
