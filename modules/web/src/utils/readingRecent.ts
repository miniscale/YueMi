export interface ReadingRecent {
  name: string
  author: string
  bookUrl: string
  chapterIndex: number
  chapterPos: number
  isSeachBook: boolean
}

export function parseReadingRecent(raw: string | null): ReadingRecent | undefined {
  if (!raw) return undefined
  try {
    const value: unknown = JSON.parse(raw)
    if (!value || typeof value !== 'object' || Array.isArray(value)) return undefined
    const item = value as Record<string, unknown>
    if (typeof item.name !== 'string' || typeof item.author !== 'string' || typeof item.bookUrl !== 'string') return undefined
    return {
      name: item.name,
      author: item.author,
      bookUrl: item.bookUrl,
      chapterIndex: typeof item.chapterIndex === 'number' && Number.isFinite(item.chapterIndex) ? item.chapterIndex : 0,
      chapterPos: typeof item.chapterPos === 'number' && Number.isFinite(item.chapterPos) ? item.chapterPos : 0,
      isSeachBook: item.isSeachBook === true,
    }
  } catch {
    return undefined
  }
}
