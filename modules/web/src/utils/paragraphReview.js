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

/** Options are a JSON suffix, not executable image actions. Invalid suffixes stay in the URL. */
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
    } catch { /* Not a Legado option suffix: retain the ordinary URL. */ }
  }
  const click = options.pclick || options.click
  const match = typeof click === 'string' && /^\s*showBrowser\s*\(\s*(['"]?)(-10|0|[1-9]\d{0,23})\1\s*\)\s*;?\s*$/.exec(click)
  return { image, options, paragraphId: match ? match[2] : null }
}

// A normal HTML parser loses unescaped JSON quotes in legacy src attributes.
// Tokenize only img attributes, skipping the balanced JSON suffix as one value.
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

/** Vector layout uses the same four card kinds and field order as NativeReviewCardRenderer. */
function nativeSvg(encoded) {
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
    return svgUrl(`<svg xmlns="http://www.w3.org/2000/svg" width="480" height="${height}" viewBox="0 0 480 ${height}"><rect x=".5" y=".5" width="479" height="${height - 1}" rx="10" fill="#e6ecda" stroke="#cdd5bf"/><g font-family="system-ui, sans-serif">${nodes.join('')}</g></svg>`)
  } catch { return null }
}

export function renderChapterImages(content, proxy) {
  return mapImages(content, (tag, parsed, index) => {
    const attributes = new Map(parsed.attributes)
    const raw = attributes.get('src')
    if (!raw) return ''
    attributes.delete('style')
    const { image, options, paragraphId } = parseReviewSource(raw)
    const bubble = /^(dp:|bubble:)/i.test(image)
    const native = image === 'native://review'
    const standalone = !content.slice(0, index).trim() && !content.slice(index + tag.length).trim()
    const full = !bubble && (native || options.style === 'full' || (standalone && paragraphId === null))
    let src = image
    if (bubble) {
      // Android owns bubble templates, colors and badges; preserve the complete source options.
      src = proxy(raw, false)
      const scale = Number(attributes.get('data-web-bubble-scale'))
      if (Number.isFinite(scale) && scale >= 0.5 && scale <= 1.5) {
        attributes.set('style', `height:${scale}em`)
      }
    } else if (native) {
      src = nativeSvg(options.nativeCard)
      if (!src) return '<span class="review-invalid">评论卡片数据无效</span>'
    } else if (!/^data:image\//i.test(image)) {
      // Source-specific options are forwarded as data to the existing image proxy, never evaluated here.
      if (/^(?:javascript|vbscript|file|content):/i.test(image)) return '<span class="review-invalid">图片地址无效</span>'
      src = proxy(raw, full)
    }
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
