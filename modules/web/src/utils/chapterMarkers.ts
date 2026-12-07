import type { BookChapter } from '@/book'

/** 与 App 的章节变量协议保持一致，旧目录或损坏的变量按无标记处理。 */
export function chapterMarkers(chapter: BookChapter) {
  const empty = { hasImage: false, hasVideo: false, badge: '' }
  if (chapter.isVolume || !chapter.variable) return empty
  try {
    const variables: unknown = JSON.parse(chapter.variable)
    if (!variables || typeof variables !== 'object' || Array.isArray(variables)) return empty
    const values = variables as Record<string, unknown>
    return {
      hasImage: values['legado.toc.hasImage'] === 'true',
      hasVideo: values['legado.toc.hasVideo'] === 'true',
      badge: typeof values['legado.toc.chapterBadge'] === 'string'
        ? values['legado.toc.chapterBadge'].trim() : '',
    }
  } catch {
    return empty
  }
}
