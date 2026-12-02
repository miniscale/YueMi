export interface ReviewBadge {
  name: string
  imageUrl?: string
  description: string
  highlighted: boolean
}
export interface ReviewItem {
  id: string
  userId: string
  userName: string
  avatar?: string
  avatarFrame?: string
  content: string
  imageUrl?: string
  audioUrl?: string
  audioSeconds: number
  likes: number
  replyCount: number
  createdAt: string
  location: string
  badges: string[]
  badgeDetails: ReviewBadge[]
  replies: ReviewItem[]
  floor?: number
  isGod: boolean
  authorLiked: boolean
  authorName: string
  replyToName: string
  replyToId: string
}
export interface ReviewPage {
  mode: 'native'
  sessionId: string
  items: ReviewItem[]
  page: number
  hasMore: boolean
  pageKey: string
  quote: string
  total?: number
  imageCount?: number
  audioCount?: number
}

export interface LegacyReviewPage {
  mode: 'legacy'
  sessionId: string
  legacy: { html?: string; url?: string; baseUrl?: string }
}

export type ParagraphReviewResult = ReviewPage | LegacyReviewPage
