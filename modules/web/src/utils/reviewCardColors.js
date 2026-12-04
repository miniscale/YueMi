const pair = (day, night = '#c7c7cc') => ({ day, night })

/** 原生渲染器的卡片底色；返回新对象，避免控件修改共享默认值。 */
export function defaultCardColors(kind) {
  return pair(kind === 'authorSay' || kind === 'chapterSay' ? '#e6ecda' : '#eaeede', '#2c2c2e')
}

/** 按原生排版项的完整键名读取文字默认色。 */
export function defaultTextColors(key) {
  const [kind, field] = key.split('.')
  if (field === 'label' || field === 'ribbonBadge') return pair('#ffffff', '#ffffff')
  if (kind === 'authorSay') {
    if (field === 'title') return pair('#4d5a4e', '#f2f2f7')
    if (field === 'reply' || field === 'footer') return pair('#39443a', '#aeaeb2')
    if (field === 'groupNumber') return pair('#49986f', '#30d158')
    return pair('#505a51')
  }
  if (kind === 'chapterSay') {
    if (field === 'title' || field === 'userName') return pair('#333333', '#ffffff')
    if (field === 'totalCount' || field === 'time') return pair('#999999', '#8e8e93')
    if (field === 'likes') return pair('#666666', '#aeaeb2')
    return pair('#444444')
  }
  return pair('#626552')
}

/** 分隔线沿用本章说边框：背景与默认标题色混合 10%，截断通道且固定不透明。 */
export function defaultDividerColors(background) {
  const defaults = defaultCardColors('chapterSay')
  const title = defaultTextColors('chapterSay.title')
  return Object.fromEntries(['day', 'night'].map(mode => {
    const value = background?.[mode]
    const color = typeof value === 'string' && /^#(?:[\da-f]{6}|[\da-f]{8})$/i.test(value) ? `#${value.slice(-6)}` : defaults[mode]
    const rgb = [1, 3, 5].map(offset => {
      const bg = parseInt(color.slice(offset, offset + 2), 16)
      const fg = parseInt(title[mode].slice(offset, offset + 2), 16)
      return Math.trunc(bg + (fg - bg) * 0.1).toString(16).padStart(2, '0')
    }).join('')
    return [mode, `#${rgb}`]
  }))
}
