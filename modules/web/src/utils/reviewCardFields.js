const templateKeys = {
  godReview: ['godReviewTitle'],
  authorReview: ['authorReviewTitle'],
  authorSay: ['authorSayTitle', 'replyCount', 'groupNumber'],
  chapterSay: ['chapterSayTitle', 'reviewDetails', 'reviewDetailsNoTime'],
}

export function templateKeysForKind(kind) {
  return Object.prototype.hasOwnProperty.call(templateKeys, kind) ? [...templateKeys[kind]] : []
}

// 保留样式对象在完整草稿中的引用，切换类型时不丢失已有编辑。
export function typographyForKind(items, kind) {
  if (!Object.prototype.hasOwnProperty.call(templateKeys, kind)) return []
  return Object.entries(items)
    .filter(([key]) => key.startsWith(`${kind}.`))
    .map(([key, style]) => ({ key, style }))
}
