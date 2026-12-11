import type { webReadConfig } from '@/web'

export const readingLimits = {
  fontSize: [12, 48], titleFontSize: [12, 64], fontWeight: [100, 900],
  reviewFontSize: [14, 24], readWidth: [640, 2560],
  line: [0.2, 3], paragraph: [0, 4], letter: [-0.05, 0.3], jumpDuration: [0, 3000],
} as const

const bounded = (value: unknown, fallback: number, min: number, max: number) =>
  typeof value === 'number' && Number.isFinite(value)
    ? Math.min(max, Math.max(min, value)) : fallback

const readingColor = (value: unknown, fallback: string) =>
  typeof value === 'string' && /^#[0-9a-f]{6}([0-9a-f]{2})?$/i.test(value) ? value : fallback

/** 合并旧版不完整配置，避免非法值进入 CSS。 */
export const normalizeReadingConfig = (input?: unknown): webReadConfig => {
  const raw = input && typeof input === 'object' ? input as Record<string, unknown> : {}
  const spacing = raw.spacing && typeof raw.spacing === 'object' ? raw.spacing as Record<string, unknown> : {}
  return {
    theme: Math.round(bounded(raw.theme, 0, 0, 7)),
    customTheme: {
      background: readingColor((raw.customTheme as Record<string, unknown> | undefined)?.background, '#faf5eb'),
      text: readingColor((raw.customTheme as Record<string, unknown> | undefined)?.text, '#262626'),
    },
    font: typeof raw.font === 'number' && [-1, 0, 1, 2].includes(raw.font) ? raw.font : 0,
    fontSize: bounded(raw.fontSize, 18, ...readingLimits.fontSize),
    titleFontSize: bounded(raw.titleFontSize, 24, ...readingLimits.titleFontSize),
    titleFontWeight: bounded(raw.titleFontWeight, 400, ...readingLimits.fontWeight),
    fontWeight: bounded(raw.fontWeight, 400, ...readingLimits.fontWeight),
    reviewFontSize: bounded(raw.reviewFontSize, 16, ...readingLimits.reviewFontSize),
    reviewLetterSpacing: bounded(raw.reviewLetterSpacing, 0, ...readingLimits.letter),
    readWidth: bounded(raw.readWidth, 800, ...readingLimits.readWidth),
    infiniteLoading: raw.infiniteLoading === true,
    customFontName: typeof raw.customFontName === 'string' ? raw.customFontName : '',
    jumpDuration: bounded(raw.jumpDuration, 1000, ...readingLimits.jumpDuration),
    spacing: {
      paragraph: bounded(spacing.paragraph, 1, ...readingLimits.paragraph),
      line: bounded(spacing.line, 0.8, ...readingLimits.line),
      letter: bounded(spacing.letter, 0, ...readingLimits.letter),
    },
  }
}

/** 宽度包含正文内边距；段评浮层不挤压正文，避免重排改变阅读进度。 */
export const readingOuterWidth = (preferred: number, viewport: number): number => {
  if (viewport < 776) return viewport
  return Math.max(0, Math.min(Math.max(640, preferred), viewport * 0.92 - 136))
}
