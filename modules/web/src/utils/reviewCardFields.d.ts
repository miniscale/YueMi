import type { TypographyStyle } from './reviewCardSettings'

export function templateKeysForKind(kind: string): string[]
export function typographyForKind(items: Record<string, TypographyStyle>, kind: string): { key: string; style: TypographyStyle }[]
