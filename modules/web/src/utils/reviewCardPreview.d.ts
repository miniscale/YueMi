import type { ReviewCardSnapshot, TypographyStyle, AvatarGeometry } from './reviewCardSettings'

// 日间、夜间分别可选；缺少当前模式颜色时由调用方沿用原有默认样式。
type DayNightColor = { day?: string; night?: string }
type PreviewMode = 'day' | 'night'
// 返回适用于 CSS 的颜色；Android AARRGGBB 会调整为 CSS RGBA 顺序，无效或缺省值返回 undefined。
export function previewColor(value?: DayNightColor, mode?: PreviewMode): string | undefined
export function previewDivider(divider?: { lengthRatio?: number; thicknessDp?: number; verticalSpacingDp?: number; color?: DayNightColor }, mode?: PreviewMode): Record<string, string>
export function previewRowGap(items: Record<string, TypographyStyle>, parts: { text: string; key: string }[]): { marginBottom: string }
export function previewContentSpacing(spacing?: { topDp?: number; bottomDp?: number }, paragraphGap?: number): { paddingTop: string; paddingBottom: string }
export function previewTypography(style?: TypographyStyle, colors?: DayNightColor, mode?: PreviewMode): { fontSize: string; lineHeight: string; marginBottom: string; color?: string }
export function resolveAvatarGeometry(snapshot: ReviewCardSnapshot, kind: string): Required<AvatarGeometry>
export function previewCard(snapshot: ReviewCardSnapshot, kind: string, mode?: PreviewMode): { visible: boolean; showAvatar: boolean; style: Record<string, string> }
export function previewText(template: string, values: Record<string, string>): string
// 将详情模板拆成文本片段并标明各片段的排版键，以供时间和点赞分别使用各自样式。
export function previewDetails(template: string, time: string, likes: string): { text: string; key: string }[]
