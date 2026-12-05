/** 下载并注册正文及自包含 SVG 共用的字体；失败时保留原字体。 */
export function loadReadingFont(family: string, sourceUrl: string, options?: { signal?: AbortSignal }): Promise<void>
export function readingFontCss(family: string, text?: string, scope?: symbol): string
export function hasEmbeddedFontBudget(svgLength: number, fontFamily: string, text?: string, scope?: symbol): boolean
/** 释放已卸载章节持有的卡片字集及其排队任务。 */
export function releaseReadingFontSubsets(scope: symbol): void
