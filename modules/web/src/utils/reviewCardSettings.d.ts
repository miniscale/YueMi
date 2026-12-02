export type TypographyStyle = { sizeSp: number; lineSpacingMultiplier: number; paragraphSpacingDp: number }
export type ReviewCardSnapshot = {
  v: number
  revision: string
  showTypes: string[]
  convertLegacySvg: boolean
  template: {
    v: number
    paddingEm: number
    gapEm: number
    cornerRadiusEm: number
    bodyTextScale: number
    titleTextScale: number
    detailTextScale: number
    showAvatar: boolean
    godReviewTitle: string
    authorReviewTitle: string
    authorSayTitle: string
    chapterSayTitle: string
    replyCount: string
    groupNumber: string
    reviewDetails: string
    reviewDetailsNoTime: string
  }
  typography: { v: number; items: Record<string, TypographyStyle> }
  styleSource: string
  legacyTextSize: number
}
export function decodeSnapshot(raw: string): ReviewCardSnapshot
export function encodeSnapshot(snapshot: ReviewCardSnapshot): string
