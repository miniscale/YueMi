import type { ReviewCardSnapshot, TypographyStyle } from './reviewCardSettings'

export function previewRowGap(items: Record<string, TypographyStyle>, parts: { text: string; key: string }[]): { marginBottom: string }
export function previewTypography(style?: TypographyStyle): { fontSize: string; lineHeight: string; marginBottom: string }
export function previewCard(snapshot: ReviewCardSnapshot, kind: string): { visible: boolean; showAvatar: boolean; style: Record<string, string> }
export function previewText(template: string, values: Record<string, string>): string
export function previewDetails(template: string, time: string, likes: string): { text: string; key: string }[]
