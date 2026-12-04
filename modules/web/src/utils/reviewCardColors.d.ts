export type ReviewCardColors = { day?: string; night?: string }

export function defaultCardColors(kind: string): Required<ReviewCardColors>
export function defaultTextColors(key: string): Required<ReviewCardColors>
export function defaultDividerColors(background?: ReviewCardColors): Required<ReviewCardColors>
