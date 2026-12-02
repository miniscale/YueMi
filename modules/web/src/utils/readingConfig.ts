import type { webReadConfig } from '@/web'

export const readingLimits = {
  fontSize: [12, 48], reviewFontSize: [14, 24], readWidth: [640, 2560],
  line: [0.2, 3], paragraph: [0, 4], letter: [-0.05, 0.3], jumpDuration: [0, 3000],
} as const

const bounded = (value: unknown, fallback: number, min: number, max: number) =>
  typeof value === 'number' && Number.isFinite(value)
    ? Math.min(max, Math.max(min, value)) : fallback

/** Merge legacy partial configs and reject malformed values before they reach CSS. */
export const normalizeReadingConfig = (input?: unknown): webReadConfig => {
  const raw = input && typeof input === 'object' ? input as Record<string, unknown> : {}
  const spacing = raw.spacing && typeof raw.spacing === 'object' ? raw.spacing as Record<string, unknown> : {}
  return {
    theme: Math.round(bounded(raw.theme, 0, 0, 6)),
    font: typeof raw.font === 'number' && [-1, 0, 1, 2].includes(raw.font) ? raw.font : 0,
    fontSize: bounded(raw.fontSize, 18, ...readingLimits.fontSize),
    reviewFontSize: bounded(raw.reviewFontSize, 16, ...readingLimits.reviewFontSize),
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

/** Width includes chapter padding; viewport constraints never overwrite the preference. */
export const readingOuterWidth = (preferred: number, viewport: number, panel: boolean): number => {
  if (viewport < 776) return viewport
  const reserve = panel && viewport >= 1200 ? 440 : 0
  return Math.max(0, Math.min(Math.max(640, preferred), viewport * 0.92 - reserve - 136))
}
