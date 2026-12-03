// 浏览器预览以 CSS px 近似 Android 的 sp/dp；Android 字体缩放等环境差异不在此模拟。
// 预览过程也要容忍控件编辑中的空值或无效数值：非有限数回退默认值，其他值限制在可预览范围内。
function number(value, fallback, min, max) {
  return typeof value === 'number' && Number.isFinite(value) ? Math.min(max, Math.max(min, value)) : fallback
}

// Android 八位颜色按 AARRGGBB 保存，而 CSS 的八位十六进制按 RRGGBBAA 解释；转换后再交给浏览器绘制。
export function previewColor(value, mode = 'day') {
  const color = value?.[mode]
  if (typeof color !== 'string' || !/^#(?:[0-9a-f]{6}|[0-9a-f]{8})$/i.test(color)) return undefined
  return color.length === 9 ? `#${color.slice(3)}${color.slice(1, 3)}` : color
}

// 将分隔线配置换算为 CSS 样式；零粗细直接隐藏，颜色沿用与手机设置相同的日夜选择和透明度换算。
export function previewDivider(divider, mode = 'day') {
  const thickness = number(divider?.thicknessDp, 1, 0, 16)
  const spacing = number(divider?.verticalSpacingDp, 0, 0, 96)
  return {
    display: thickness === 0 ? 'none' : 'block',
    width: `${number(divider?.lengthRatio, 1, 0, 1) * 100}%`,
    height: `${thickness}px`,
    marginTop: `${spacing}px`, marginBottom: `${spacing}px`,
    marginLeft: 'auto', marginRight: 'auto',
    ...(previewColor(divider?.color, mode) ? { backgroundColor: previewColor(divider.color, mode) } : {}),
  }
}

export function previewTypography(style, colors, mode = 'day') {
  return {
    ...(previewColor(colors, mode) ? { color: previewColor(colors, mode) } : {}),
    fontSize: `${number(style?.sizeSp, 16, 1, 160)}px`,
    lineHeight: String(1.2 * number(style?.lineSpacingMultiplier, 1, 0.8, 2)),
    marginBottom: `${number(style?.paragraphSpacingDp, 0, 0, 96)}px`,
  }
}

// 一行由多个文字样式片段组成时，共用该行非空片段中的最大段间距，避免片段拆分造成间距丢失。
export function previewRowGap(items, parts) {
  return { marginBottom: `${Math.max(0, ...parts.filter(part => part.text.trim()).map(part => number(items[part.key]?.paragraphSpacingDp, 0, 0, 96)))}px` }
}

// 从当前未保存快照计算卡片显隐、头像继承关系和尺寸；所有尺寸以正文 sp 近似值作为 em 基准。
export function previewCard(snapshot, kind, mode = 'day') {
  const template = snapshot.template ?? {}
  const body = number(snapshot.typography?.items?.[`${kind}.body`]?.sizeSp, 16, 1, 160)
  const avatarKey = kind === 'authorSay' ? 'showAuthorAvatar' : 'showChapterAvatar'
  return {
    visible: snapshot.showTypes?.includes(kind) ?? false,
    showAvatar: typeof template[avatarKey] === 'boolean' ? template[avatarKey] : template.showAvatar !== false,
    style: {
      ...(previewColor(template.cardBackground?.[kind], mode) ? { backgroundColor: previewColor(template.cardBackground[kind], mode) } : {}),
      fontSize: `${body}px`,
      padding: `${Math.ceil(body * number(template.paddingEm, 0.75, 0, 4))}px`,
      borderRadius: `${body * number(template.cornerRadiusEm, 0.5, 0, 4)}px`,
      '--card-gap': `${Math.ceil(body * number(template.gapEm, 0.55, 0, 4))}px`,
      '--avatar-size': `${Math.ceil(body * 2)}px`,
      '--badge-inset': `${Math.ceil(body * 0.3)}px`,
    },
  }
}

// 仅替换已提供的占位符值；替换单次完成，未知占位符保留原文供用户辨认。
export function previewText(template, values) {
  return template.replace(/\$\{(\w+)\}/g, (token, key) => Object.prototype.hasOwnProperty.call(values, key) ? values[key] : token)
}

// 将时间/点赞文案拆成带独立排版键的片段，使用户自定义顺序时仍能分别套用两种文字样式。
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
