import { hasEmbeddedFontBudget, readingFontCss } from './readingFont.js'

const escape = value => String(value ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]))
const decodeAttribute = value => value.replace(/&(?:amp|lt|gt|quot|apos|#\d+|#x[\da-f]+);/gi, entity => {
  const named = { '&amp;': '&', '&lt;': '<', '&gt;': '>', '&quot;': '"', '&apos;': "'" }
  if (named[entity.toLowerCase()]) return named[entity.toLowerCase()]
  const hex = entity[2].toLowerCase() === 'x'
  const code = parseInt(entity.slice(hex ? 3 : 2, -1), hex ? 16 : 10)
  return code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : '\ufffd'
})
const svgUrl = svg => `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`

export const safeMediaUrl = value => {
  if (typeof value !== 'string' || value.length > 8192 || /[\u0000-\u0020\u007f]/.test(value)) return ''
  try {
    const url = new URL(value)
    return ['http:', 'https:'].includes(url.protocol) && !url.username && !url.password ? url.href : ''
  } catch { return '' }
}

/** 选项是 JSON 后缀，而非可执行的图片操作。无效后缀保留在 URL 中。 */
export function parseReviewSource(src) {
  let image = src
  let options = {}
  const delimiter = /,\s*(?=\{)/.exec(src)
  if (delimiter && src.length - delimiter.index <= 147456) {
    try {
      const candidate = JSON.parse(src.slice(delimiter.index + 1))
      if (candidate && typeof candidate === 'object' && !Array.isArray(candidate)) {
        options = candidate
        image = src.slice(0, delimiter.index)
      }
    } catch { /* 不是 Legado 选项后缀：保留普通 URL。 */ }
  }
  const click = options.pclick || options.click
  const match = typeof click === 'string' && /^\s*showBrowser\s*\(\s*(['"]?)(-10|-1|0|[1-9]\d{0,23})\1\s*\)\s*;?\s*$/.exec(click)
  return { image, options, paragraphId: match ? match[2] : null }
}

// 普通 HTML 解析器会丢失旧版 src 属性中未转义的 JSON 引号。
// 仅对 img 属性进行词法分析，将括号配对完整的 JSON 后缀作为一个值整体跳过。
function jsonEnd(text, start) {
  let depth = 0
  let quoted = false
  let escaped = false
  for (let i = start; i < text.length; i++) {
    const c = text[i]
    if (quoted) {
      if (escaped) escaped = false
      else if (c === '\\') escaped = true
      else if (c === '"') quoted = false
    } else if (c === '"') quoted = true
    else if (c === '{' || c === '[') depth++
    else if ((c === '}' || c === ']') && --depth === 0) return i + 1
  }
  return start
}
function readImage(text, start) {
  let i = start + 4
  const attributes = []
  while (i < text.length) {
    while (/\s/.test(text[i] ?? '') && i < text.length) i++
    if (text[i] === '>' || (text[i] === '/' && text[i + 1] === '>')) {
      return { end: i + (text[i] === '/' ? 2 : 1), attributes }
    }
    const nameStart = i
    while (i < text.length && !/[\s=/>]/.test(text[i])) i++
    if (i === nameStart) return null
    const name = text.slice(nameStart, i).toLowerCase()
    while (i < text.length && /\s/.test(text[i])) i++
    let value = ''
    if (text[i] === '=') {
      i++
      while (i < text.length && /\s/.test(text[i])) i++
      const quote = /["']/.test(text[i] ?? '') ? text[i++] : null
      const valueStart = i
      while (i < text.length) {
        if (name === 'src' && text[i] === ',') {
          let jsonStart = i + 1
          while (jsonStart < text.length && /\s/.test(text[jsonStart])) jsonStart++
          if (text[jsonStart] === '{') {
            const end = jsonEnd(text, jsonStart)
            if (end > jsonStart) { i = end; continue }
          }
        }
        if (quote ? text[i] === quote : /[\s>]/.test(text[i])) break
        i++
      }
      value = decodeAttribute(text.slice(valueStart, i))
      if (quote) {
        if (text[i] !== quote) return null
        i++
      }
    }
    attributes.push([name, value])
  }
  return null
}
function mapImages(content, replace) {
  const pattern = /<img(?=[\s/>])/gi
  let result = ''
  let end = 0
  let match
  while ((match = pattern.exec(content))) {
    const image = readImage(content, match.index)
    if (!image) continue
    result += content.slice(end, match.index) + replace(content.slice(match.index, image.end), image, match.index)
    end = image.end
    pattern.lastIndex = end
  }
  return result + content.slice(end)
}
export function replaceChapterImageTags(content, replace) {
  return mapImages(content, tag => replace(tag))
}

/** 矢量布局使用与 NativeReviewCardRenderer 相同的四种卡片类型和字段顺序。 */
function nativeSvg(encoded, fontFamily) {
  try {
    if (typeof encoded !== 'string' || encoded.length > 131072) return null
    const card = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(Uint8Array.from(atob(encoded), c => c.charCodeAt(0))))
    const string = (value, max = 16384) => {
      if (typeof value !== 'string' || value.length > max || /[\u0000-\u0008\u000b\u000c\u000e-\u001f]/.test(value)) throw new Error('Invalid card text')
      return value
    }
    const count = value => {
      if (!Number.isInteger(value) || value < 0) throw new Error('Invalid card count')
      return value
    }
    if (card.v !== 1) return null
    const nodes = []
    let y = 20
    const text = (value, { x = 20, width = 440, size = 16, fill = '#626552', weight = 400 } = {}) => {
      const lines = []
      for (const paragraph of string(value).split('\n')) {
        let line = '', used = 0
        for (const char of paragraph) {
          const units = /[\u0020-\u007e]/u.test(char) ? 0.62 : 1
          if (used + units > width / size && line) { lines.push(line); line = ''; used = 0 }
          line += char; used += units
        }
        lines.push(line)
      }
      for (const line of lines) {
        nodes.push(`<text x="${x}" y="${y + size}" font-size="${size}" font-weight="${weight}" fill="${fill}">${escape(line)}</text>`)
        y += size * 1.6
      }
      y += 8
    }
    const divider = () => { nodes.push(`<path d="M20 ${y}H460" stroke="#cdd5bf"/>`); y += 16 }
    const header = (name, label) => {
      string(name, 1024)
      nodes.push(`<circle cx="36" cy="${y + 16}" r="16" fill="#dce3cd"/><text x="36" y="${y + 22}" text-anchor="middle" font-size="16" fill="#48513c">${escape(Array.from(name)[0] || '作')}</text>`)
      text(label, { x: 60, width: 400, weight: 600, fill: '#48513c' })
    }
    if (card.kind === 'godReview' || card.kind === 'authorReview') {
      string(card.paragraphId, 128)
      const god = card.kind === 'godReview'
      nodes.push(`<rect x="20" y="20" width="64" height="28" rx="4" fill="${god ? '#4CAF50' : '#869efe'}"/><text x="52" y="39" text-anchor="middle" font-size="14" fill="white">${god ? '神评论' : '作家评论'}</text>`)
      text(card.text, { x: 96, width: 364 })
    } else if (card.kind === 'authorSay') {
      header(card.authorName, `${card.authorName}的话`)
      text(card.text)
      if (!Array.isArray(card.groups) || card.groups.length > 8) return null
      if (card.groups.length) text('欢迎加入本作品书友群')
      for (const group of card.groups) {
        string(group.name, 1024); string(group.tips); string(group.number, 128); string(group.actionUrl, 4096)
        text(`${group.name}${group.tips ? ` (${group.tips})` : ''}`)
        if (group.number) text(`群号：${group.number}`, { fill: '#47759b' })
      }
      if (count(card.replyCount)) text(`${card.replyCount}条回复`, { size: 14 })
      string(card.footer)
      if (card.footer.trim()) text(`${card.authorName ? `${card.authorName}：` : ''}${card.footer}`, { size: 14 })
    } else if (card.kind === 'chapterSay') {
      const total = count(card.totalCount)
      text(`本章说                     ${total > 9999 ? '9999+' : total}条评论 ›`, { size: 18, weight: 600, fill: '#48513c' })
      if (!Array.isArray(card.reviews) || card.reviews.length > 3) return null
      for (const [index, review] of card.reviews.entries()) {
        if (index) divider()
        header(review.userName, review.userName)
        text(review.text)
        string(review.createTime, 1024)
        text(`${review.createTime}   赞 ${count(review.agreeAmount)}`, { size: 13 })
      }
    } else return null
    const height = Math.max(68, Math.ceil(y + 12))
    return svgUrl(`<svg xmlns="http://www.w3.org/2000/svg" width="480" height="${height}" viewBox="0 0 480 ${height}"><rect x=".5" y=".5" width="479" height="${height - 1}" rx="10" fill="#e6ecda" stroke="#cdd5bf"/><g font-family="${escape(fontFamily || 'system-ui, sans-serif')}">${nodes.join('')}</g></svg>`)
  } catch { return null }
}

/** SVG 图片有独立字体上下文；仅调整字体属性，仍以图片渲染，不把书源 SVG 插入页面 DOM。 */
export function withReadingFont(image, fontFamily, fontScope) {
  if (!fontFamily || !/^data:image\/svg\+xml[;,]/i.test(image) || image.length > 2_800_000) return image
  try {
    const comma = image.indexOf(',')
    let svg = /;base64$/i.test(image.slice(0, comma))
      ? new TextDecoder('utf-8', { fatal: true }).decode(Uint8Array.from(atob(image.slice(comma + 1)), c => c.charCodeAt(0)))
      : decodeURIComponent(image.slice(comma + 1))
    if (svg.length > 2_097_152 || !/<svg\b/i.test(svg)) return image
    const family = String(fontFamily).slice(0, 512).replace(/[\u0000-\u001f\u007f]/g, '')
    svg = svg.replace(/\sfont-family\s*=\s*(["'])[\s\S]*?\1/gi, '')
      .replace(/<svg\b/i, () => `<svg font-family="${escape(family)}"`)
    // 只提取文字作为子集输入，不解析或挂载书源 SVG 的 DOM。
    const text = [...svg.matchAll(/<text\b[^>]*>([\s\S]*?)<\/text\s*>/gi)]
      .map(match => decodeAttribute(match[1].replace(/<[^>]*>/g, ''))).join('')
    const fontCss = readingFontCss(family, text, fontScope)
    if (fontCss && hasEmbeddedFontBudget(svg.length, family, text, fontScope)) svg = svg.replace(/<svg\b[^>]*>/i, root => `${root}<style>${fontCss.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')}</style>`)
    if (svg.length > 2_097_152) return image
    const output = svgUrl(svg)
    return output.length <= 2_800_000 ? output : image
  } catch { return image }
}

export function renderChapterImages(content, proxy, fontFamily = '', fontScope) {
  // 段尾气泡不属于正文内容，不能让独占一段的插图退回一个字高的内联尺寸。
  let contentImageCount = 0
  const text = mapImages(content, (_tag, parsed) => {
    const { image, options, paragraphId } = parseReviewSource(new Map(parsed.attributes).get('src') || '')
    const inlineReview = /^(dp:|bubble:)/i.test(image) ||
      (paragraphId !== null && image !== 'native://review' && options.style !== 'full')
    if (!inlineReview) contentImageCount++
    return ''
  })
  const standalone = !text.trim() && contentImageCount === 1
  return mapImages(content, (_tag, parsed) => {
    const attributes = new Map(parsed.attributes)
    const raw = attributes.get('src')
    if (!raw) return ''
    attributes.delete('style')
    const { image, options, paragraphId } = parseReviewSource(raw)
    const bubble = /^(dp:|bubble:)/i.test(image)
    const native = image === 'native://review'
    const full = !bubble && (native || options.style === 'full' || (standalone && paragraphId === null))
    let src = image
    if (bubble) {
      // 气泡模板、颜色和徽标由 Android 管理；保留完整的书源选项。
      src = proxy(raw, false)
      const scale = Number(attributes.get('data-web-bubble-scale'))
      if (Number.isFinite(scale) && scale >= 0.5 && scale <= 1.5) {
        attributes.set('style', `height:${scale}em`)
      }
    } else if (native) {
      src = nativeSvg(options.nativeCard, fontFamily)
      if (!src) return '<span class="review-invalid">评论卡片数据无效</span>'
    } else if (!/^data:image\//i.test(image)) {
      // 书源专用选项作为数据转发给现有图片代理，不在此处求值。
      if (/^(?:javascript|vbscript|file|content):/i.test(image)) return '<span class="review-invalid">图片地址无效</span>'
      src = proxy(raw, full)
    }
    // 服务端已自包含的书源卡片也需要跟随当前阅读字体。
    src = withReadingFont(src, fontFamily, fontScope)
    attributes.set('src', src)
    attributes.set('class', [attributes.get('class'), full ? (paragraphId !== null || native ? 'review-full' : 'chapter-full') : 'chapter-image'].filter(Boolean).join(' '))
    if (!attributes.has('alt')) attributes.set('alt', paragraphId !== null ? '段评' : '')
    if (!attributes.has('loading')) attributes.set('loading', 'lazy')
    for (const name of attributes.keys()) {
      if (/^on/i.test(name) || ['srcset', 'data-review-source', 'role', 'tabindex'].includes(name)) attributes.delete(name)
    }
    if (paragraphId !== null) {
      attributes.set('data-review-source', raw)
      attributes.set('role', 'button')
      attributes.set('tabindex', '0')
      attributes.set('aria-label', '打开段评')
    }
    return `<img ${Array.from(attributes, ([name, value]) => `${name}="${escape(value)}"`).join(' ')}>`
  })
}
