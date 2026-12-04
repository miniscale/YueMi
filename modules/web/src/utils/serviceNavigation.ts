// 此标记仅属于当前旧文档；完整重新加载后会创建新的状态与路由实例。
let serviceNavigationPending = false

export function isServiceNavigationPending() {
  return serviceNavigationPending
}

/** 写入前保存指定存储项的快照，返回恢复函数，供后续存储或导航失败时回滚。 */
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

/** 清除旧服务的阅读定位并标记切换中，防止延迟触发的阅读监听将旧定位写回。 */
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
