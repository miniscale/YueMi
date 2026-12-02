// This flag belongs to the old document only; a full reload creates a clean store and router.
let serviceNavigationPending = false

export function isServiceNavigationPending() {
  return serviceNavigationPending
}

/** Capture before writing so a later storage/navigation failure can restore this document. */
export function snapshotStorage(storage: Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>, keys: string[]) {
  const previous = keys.map(key => [key, storage.getItem(key)] as const)
  return () => {
    let failed = false
    for (const [key, value] of previous) {
      try {
        if (storage.getItem(key) === value) continue
        if (value === null) storage.removeItem(key)
        else storage.setItem(key, value)
      } catch { failed = true }
    }
    if (failed) throw new Error('无法恢复浏览器存储')
  }
}

/** Stop late reading watchers from restoring A's locator after preparing service B. */
export function prepareServiceNavigation() {
  const keys = ['bookUrl', 'bookName', 'bookAuthor', 'chapterIndex', 'chapterPos', 'isSeachBook']
  const restoreRecent = snapshotStorage(localStorage, ['readingRecent'])
  const restoreLocator = snapshotStorage(sessionStorage, keys)
  const previousPending = serviceNavigationPending
  const rollback = () => {
    serviceNavigationPending = previousPending
    try { restoreRecent() } finally { restoreLocator() }
  }
  serviceNavigationPending = true
  try {
    localStorage.removeItem('readingRecent')
    for (const key of keys) sessionStorage.removeItem(key)
  } catch (error) {
    try { rollback() } catch {
      throw Object.assign(new Error('阅读定位恢复失败'), { rollbackFailed: true })
    }
    throw error
  }
  return rollback
}
