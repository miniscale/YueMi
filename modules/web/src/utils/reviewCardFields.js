const templateKeys = {
  godReview: ['godReviewTitle'],
  authorReview: ['authorReviewTitle'],
  authorSay: ['authorSayTitle', 'replyCount', 'groupNumber'],
  chapterSay: ['chapterSayTitle', 'reviewDetails', 'reviewDetailsNoTime'],
}

export function templateKeysForKind(kind) {
  return Object.prototype.hasOwnProperty.call(templateKeys, kind) ? [...templateKeys[kind]] : []
}

// Keep references into the full draft so switching types never discards edits.
export function typographyForKind(items, kind) {
  if (!Object.prototype.hasOwnProperty.call(templateKeys, kind)) return []
  return Object.entries(items)
    .filter(([key]) => key.startsWith(`${kind}.`))
    .map(([key, style]) => ({ key, style }))
}
