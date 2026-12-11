// 正文卡片文字排版的字号、行距倍数和段间距配置。
export type TypographyStyle = { sizeSp: number; lineSpacingMultiplier: number; paragraphSpacingDp: number }
export type AppearanceGeometry = { paddingEm?: number; gapEm?: number; cornerRadiusEm?: number }
export type AvatarGeometry = { sizeDp?: number; gapDp?: number; cornerRadiusDp?: number }
/** Web 与手机端传输的卡片设置快照；revision 用字符串承载 Long，避免 JavaScript 整数精度损失。 */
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
    // null 或缺省表示继承旧的共享头像开关；boolean 表示为对应卡片单独覆盖。
    showAuthorAvatar?: boolean | null
    showChapterAvatar?: boolean | null
    textColors?: Record<string, { day?: string; night?: string }>
    cardBackground?: Record<string, { day?: string; night?: string }>
    divider?: { lengthRatio?: number; thicknessDp?: number; verticalSpacingDp?: number; color?: { day?: string; night?: string } }
    appearance?: { review?: AppearanceGeometry; discussion?: AppearanceGeometry }
    contentSpacing?: Record<string, { topDp?: number; bottomDp?: number }>
    avatars?: { authorSay?: AvatarGeometry; chapterSay?: AvatarGeometry }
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
// 导入与导出 JSON 文件大小上限（128 KiB；TextEncoder 可用时按 UTF-8 字节数计算）。
export const MAX_SETTINGS_BYTES: number
/** 补齐旧快照的可选容器，并校验或覆盖版本号；不原地修改输入对象。 */
export function normalizeSnapshot(snapshot: unknown, revisionOverride?: string): ReviewCardSnapshot
/** 校验将要保存的快照，成功时返回规范化后的值。 */
export function validateSnapshot(snapshot: unknown): ReviewCardSnapshot
/** 生成不包含连接凭据和手机 revision 的可移植备份 JSON。 */
export function encodeSettingsForExport(snapshot: ReviewCardSnapshot): string
/** 完整校验导入 JSON，并把当前手机 revision 赋给待审阅草稿。 */
export function decodeImportedSettings(raw: string, currentRevision: string): ReviewCardSnapshot
export function decodeSnapshot(raw: string): ReviewCardSnapshot
export function encodeSnapshot(snapshot: ReviewCardSnapshot): string
