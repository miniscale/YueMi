const namespaces = ['ruleSearch', 'ruleExplore', 'ruleBookInfo', 'ruleToc', 'ruleContent']
const plain = value => value !== null && typeof value === 'object' && !Array.isArray(value) && [Object.prototype, null].includes(Object.getPrototypeOf(value))

/** 仅将缺省的书源规则对象补为空对象；导入根对象或必填名称、地址无效时拒绝导入。 */
export function normalizeSourceForEdit(value, bookSource) {
  if (!plain(value)) throw new Error('源必须是 JSON 对象，不能是 null、数组或普通文本')
  const name = bookSource ? 'bookSourceName' : 'sourceName'
  const url = bookSource ? 'bookSourceUrl' : 'sourceUrl'
  if (typeof value[name] !== 'string' || !value[name].trim() || typeof value[url] !== 'string' || !value[url].trim()) {
    throw new Error(`请提供当前类型的源名称和地址（${name}、${url}）`)
  }
  const result = JSON.parse(JSON.stringify(value))
  if (bookSource) for (const key of namespaces) {
    if (result[key] == null) result[key] = {}
    else if (!plain(result[key])) throw new Error(`${key} 必须是规则对象，不能是数组或普通值`)
  }
  return result
}

export function createEditHistory(source) {
  return { past: [], present: JSON.stringify(source), future: [], lastEdit: 0 }
}

/** 合并短时间内的连续编辑；通过 boundary 将替换、清空等操作划为独立撤销步骤。 */
export function recordEdit(history, source, now = Date.now(), boundary = false) {
  const snapshot = JSON.stringify(source)
  if (snapshot === history.present) return
  if (boundary || !history.lastEdit || now - history.lastEdit > 400 || history.future.length) {
    history.past.push(history.present)
    if (history.past.length > 50) history.past.shift()
  }
  history.present = snapshot
  history.future = []
  history.lastEdit = boundary ? 0 : now
}
export function undoEdit(history) {
  if (!history.past.length) return undefined
  history.future.push(history.present)
  history.present = history.past.pop()
  history.lastEdit = 0
  return JSON.parse(history.present)
}
export function redoEdit(history) {
  if (!history.future.length) return undefined
  history.past.push(history.present)
  history.present = history.future.pop()
  history.lastEdit = 0
  return JSON.parse(history.present)
}
