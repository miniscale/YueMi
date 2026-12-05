export interface ReviewImageSource {
  image: string
  options: Record<string, unknown>
  paragraphId: string | null
}
export function safeMediaUrl(raw: unknown): string
export function parseReviewSource(src: string): ReviewImageSource
export function replaceChapterImageTags(content: string, replace: (tag: string) => string): string
export function withReadingFont(image: string, fontFamily: string, fontScope?: symbol): string
export function renderChapterImages(content: string, proxy: (source: string, full: boolean) => string, fontFamily?: string, fontScope?: symbol): string
