import { shallowReactive } from 'vue'
import { requestFontSubset } from './readingFontSubset.js'
import { MAX_FONT_BYTES, MAX_CARD_FONT_BYTES, MAX_CARD_CHARACTERS } from './readingFontSubsetCore.js'

const MAX_TOTAL_BYTES = 64 * 1024 * 1024
const MAX_SUBSET_CACHE_BYTES = 4 * 1024 * 1024
const MAX_SUBSETS = 32
const requests = new Map()
// 渲染期间读取同名字体；重新下载该字体也会触发卡片更新。
const fonts = shallowReactive(new Map())
const MIME_FORMATS = new Map([
  ['font/woff2', 'woff2'], ['application/font-woff2', 'woff2'],
  ['font/woff', 'woff'], ['application/font-woff', 'woff'],
  ['font/ttf', 'truetype'], ['application/x-font-ttf', 'truetype'],
  ['font/otf', 'opentype'], ['application/vnd.ms-opentype', 'opentype'],
])

const safeFamily = value => String(value ?? '').trim().slice(0, 128).replace(/[\u0000-\u001f\u007f]/g, '')
const cssString = value => `"${value.replace(/\\/g, '\\\\').replace(/"/g, '\\"')}"`
const toBase64 = bytes => {
  let binary = ''
  for (let offset = 0; offset < bytes.length; offset += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + 0x8000))
  }
  return btoa(binary)
}

const subsetBytes = font => [...font.subsets.values()].reduce((sum, entry) => sum + entry.bytes, 0)
const totalFontBytes = () => [...fonts.values()].reduce((sum, font) => sum + font.bytes + subsetBytes(font), 0)
const fontCss = (name, dataUrl, format) => `@font-face{font-family:${cssString(name)};src:url(${cssString(dataUrl)}) format(${cssString(format)});font-display:block}`

/**
 * 图片仅携带单卡所需的有限字集；生成成功后响应式刷新，仍保留 SVG 图片隔离。
 * 子集与排队预留一并计入原有 64MiB 总预算，额外缓存至多 4MiB / 32 项。
 */
export function readingFontCss(family, text = '', scope = null) {
  const key = safeFamily(family).toLowerCase()
  const font = fonts.get(key)
  if (!font) return ''
  if (font.css) return font.css
  if (!font.source || typeof Worker !== 'function' || typeof text !== 'string' || !text.length || text.length > 65536) return ''
  const characters = [...new Set(text)]
  if (characters.length > MAX_CARD_CHARACTERS) return ''
  const subsetKey = characters.sort((a, b) => a.codePointAt(0) - b.codePointAt(0)).join('')
  const cached = font.subsets.get(subsetKey)
  if (cached) { cached.scopes.add(scope); return cached.css }
  const records = [...fonts.values()]
  if (records.reduce((sum, item) => sum + item.subsets.size, 0) >= MAX_SUBSETS ||
      records.reduce((sum, item) => sum + subsetBytes(item), 0) + MAX_CARD_FONT_BYTES > MAX_SUBSET_CACHE_BYTES ||
      totalFontBytes() + MAX_CARD_FONT_BYTES > MAX_TOTAL_BYTES) return ''
  // 为每个排队任务预留最坏大小；失败项也留记号，避免更新循环反复请求。
  const entry = { css: '', bytes: MAX_CARD_FONT_BYTES, scopes: new Set([scope]), abort: new AbortController() }
  font.subsets.set(subsetKey, entry)
  const cancel = () => entry.abort.abort()
  font.abort.signal.addEventListener('abort', cancel, { once: true })
  requestFontSubset(font.source, subsetKey, entry.abort.signal).then(bytes => {
    const current = fonts.get(key)
    if (current?.id !== font.id || current.subsets.get(subsetKey) !== entry) return
    entry.bytes = bytes.length
    const format = bytes[0] === 0x4f ? 'opentype' : 'truetype'
    entry.css = fontCss(font.name, `data:font/${format === 'opentype' ? 'otf' : 'ttf'};base64,${toBase64(bytes)}`, format)
    fonts.set(key, { ...current })
  }).catch(() => {
    entry.bytes = 0
    // 失败保留当前正文和卡片；不靠增大预算或嵌入整字体兜底。
  }).finally(() => font.abort.signal.removeEventListener('abort', cancel))
  return ''
}

/** 章节卸载或换内容后释放其字集；共享同一字集的其他章节不受影响。 */
export function releaseReadingFontSubsets(scope) {
  if (typeof scope !== 'symbol') return
  for (const [key, font] of fonts) {
    let changed = false
    for (const [subsetKey, entry] of font.subsets) {
      if (!entry.scopes.delete(scope) || entry.scopes.size) continue
      font.subsets.delete(subsetKey)
      entry.abort.abort()
      changed = true
    }
    if (changed) fonts.set(key, { ...font })
  }
}

export function hasEmbeddedFontBudget(svgLength, fontFamily, text = '', scope = null) {
  return svgLength + readingFontCss(fontFamily, text, scope).length <= 2_097_152
}

/** 下载并注册字体；取消和三十秒期限覆盖下载、流读取及字体解码，提交前重新核对代次与总量。 */
export async function loadReadingFont(family, sourceUrl, { signal } = {}) {
  const name = safeFamily(family)
  if (!name) throw new Error('字体名称为空')
  if (typeof FontFace !== 'function' || !globalThis.document?.fonts) throw new Error('浏览器不支持 FontFace')
  const url = new URL(sourceUrl, globalThis.location?.href)
  if (!['http:', 'https:'].includes(url.protocol)) throw new Error('字体地址协议不支持')
  const key = name.toLowerCase()
  const requestId = Symbol(key)
  const controller = new AbortController()
  const cancel = () => controller.abort(new Error('字体下载已取消'))
  if (signal?.aborted) throw new Error('字体下载已取消')
  signal?.addEventListener('abort', cancel, { once: true })
  const timer = setTimeout(() => controller.abort(new Error('字体下载超时，请重试')), 30_000)
  let rejectAbort
  const aborted = new Promise((_, reject) => { rejectAbort = () => reject(controller.signal.reason) })
  controller.signal.addEventListener('abort', rejectAbort, { once: true })
  // FontFace.load 不能中止；竞速退出等待，并在提交前再次检查取消状态。
  const wait = task => Promise.race([task, aborted])
  requests.set(key, requestId)
  try {
    const response = await wait(fetch(url.href, { mode: 'cors', credentials: 'omit', redirect: 'follow', signal: controller.signal }))
    if (!response.ok) throw new Error(`字体下载失败：${response.status}`)
    if (!['http:', 'https:'].includes(new URL(response.url || url.href).protocol)) throw new Error('字体地址协议不支持')
    const declaredLength = Number(response.headers.get('content-length'))
    if (Number.isFinite(declaredLength) && declaredLength > MAX_FONT_BYTES) throw new Error('字体文件过大')
    if (!response.body) throw new Error('字体响应为空')
    const reader = response.body.getReader()
    const chunks = []
    let length = 0
    try {
      for (;;) {
        const { done, value } = await wait(reader.read())
        if (done) break
        length += value.length
        if (length > MAX_FONT_BYTES) throw new Error('字体文件过大')
        chunks.push(value)
      }
    } finally {
      // 不等待远端的 cancel 回调，避免取消本身再次被挂住。
      reader.cancel().catch(() => {})
      reader.releaseLock()
    }
    if (!length) throw new Error('字体响应为空')
    const bytes = new Uint8Array(length)
    let offset = 0
    for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length }
    const responseMime = (response.headers.get('content-type') || '').split(';', 1)[0].trim().toLowerCase()
    const extension = new URL(response.url || url.href).pathname.toLowerCase().match(/\.(woff2?|ttf|otf|ttc)$/)?.[1]
    const mime = MIME_FORMATS.has(responseMime) ? responseMime : ({ woff2: 'font/woff2', woff: 'font/woff', ttf: 'font/ttf', otf: 'font/otf', ttc: 'font/collection' })[extension]
    const format = MIME_FORMATS.get(mime) || (mime === 'font/collection' ? 'collection' : '')
    if (!mime || !format) throw new Error('不支持的字体格式')
    // 大字体不再为正文额外创建整份 Base64 字符串；原字节只供隔离的子集任务读取。
    const dataUrl = length <= MAX_CARD_FONT_BYTES ? `data:${mime};base64,${toBase64(bytes)}` : ''
    const face = new FontFace(name, dataUrl ? `url(${cssString(dataUrl)})` : bytes.buffer)
    await wait(face.load())
    if (controller.signal.aborted) throw controller.signal.reason
    const previous = fonts.get(key)
    if (totalFontBytes() - (previous ? previous.bytes + subsetBytes(previous) : 0) + length > MAX_TOTAL_BYTES) throw new Error('本标签页下载字体总量过大，请刷新后重试')
    if (requests.get(key) !== requestId) throw new Error('字体下载已被更新的请求取代')
    const css = dataUrl ? fontCss(name, dataUrl, format) : ''
    globalThis.document.fonts.add(face)
    if (previous?.face) globalThis.document.fonts.delete(previous.face)
    previous?.abort.abort()
    fonts.set(key, {
      id: Symbol(key), name, face, css, bytes: length,
      source: !css && ['truetype', 'opentype'].includes(format) ? bytes : null,
      abort: new AbortController(), subsets: new Map(),
    })
  } finally {
    clearTimeout(timer)
    signal?.removeEventListener('abort', cancel)
    controller.signal.removeEventListener('abort', rejectAbort)
    if (requests.get(key) === requestId) requests.delete(key)
  }
}
