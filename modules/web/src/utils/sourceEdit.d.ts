export function normalizeSourceForEdit(value: unknown, bookSource: boolean): Record<string, unknown>
export interface EditHistory { past: string[]; present: string; future: string[]; lastEdit: number }
export function createEditHistory(source: unknown): EditHistory
export function recordEdit(history: EditHistory, source: unknown, now?: number, boundary?: boolean): void
export function undoEdit(history: EditHistory): Record<string, unknown> | undefined
export function redoEdit(history: EditHistory): Record<string, unknown> | undefined
