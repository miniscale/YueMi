// CSS pixels approximate Android sp/dp at the browser's default font scale.
function number(value, fallback, min, max) {
  return typeof value === 'number' && Number.isFinite(value) ? Math.min(max, Math.max(min, value)) : fallback
}

export function previewTypography(style) {
  return {
    fontSize: `${number(style?.sizeSp, 16, 1, 160)}px`,
    lineHeight: String(1.2 * number(style?.lineSpacingMultiplier, 1, 0.8, 2)),
    marginBottom: `${number(style?.paragraphSpacingDp, 0, 0, 96)}px`,
  }
}

export function previewRowGap(items, parts) {
  return { marginBottom: `${Math.max(0, ...parts.filter(part => part.text.trim()).map(part => number(items[part.key]?.paragraphSpacingDp, 0, 0, 96)))}px` }
}

export function previewCard(snapshot, kind) {
  const template = snapshot.template
  const body = number(snapshot.typography.items[`${kind}.body`]?.sizeSp, 16, 1, 160)
  return {
    visible: snapshot.showTypes.includes(kind),
    showAvatar: template.showAvatar,
    style: {
      fontSize: `${body}px`,
      padding: `${Math.ceil(body * number(template.paddingEm, 0.75, 0, 4))}px`,
      borderRadius: `${body * number(template.cornerRadiusEm, 0.5, 0, 4)}px`,
      '--card-gap': `${Math.ceil(body * number(template.gapEm, 0.55, 0, 4))}px`,
      '--avatar-size': `${Math.ceil(body * 2)}px`,
      '--badge-inset': `${Math.ceil(body * 0.3)}px`,
    },
  }
}

export function previewText(template, values) {
  return template.replace(/\$\{(\w+)\}/g, (token, key) => Object.prototype.hasOwnProperty.call(values, key) ? values[key] : token)
}

export function previewDetails(template, time, likes) {
  const result = []
  const token = /\$\{(time|agreeAmount)\}/g
  let offset = 0
  for (const match of template.matchAll(token)) {
    if (match.index > offset) result.push({ text: template.slice(offset, match.index), key: 'chapterSay.time' })
    result.push({ text: match[1] === 'time' ? time : likes, key: match[1] === 'time' ? 'chapterSay.time' : 'chapterSay.likes' })
    offset = match.index + match[0].length
  }
  if (offset < template.length) result.push({ text: template.slice(offset), key: 'chapterSay.time' })
  return result
}
