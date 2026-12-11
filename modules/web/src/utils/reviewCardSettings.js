// 编辑时将 Long 版本号保留为字符串，避免 JavaScript Number 舍入并发校验版本；
// 与手机交换 JSON 时，再由专用编解码函数转换数值形式的 revision。
export const MAX_SETTINGS_BYTES = 128 * 1024

const REVISION_RE = /^(0|[1-9][0-9]*)$/
const COLOR_RE = /^#[0-9a-f]{6}(?:[0-9a-f]{2})?$/i

function isRecord(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

function byteLength(value) {
  if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(value).length
  return value.length
}

function revisionString(value) {
  const text = typeof value === 'number' && Number.isSafeInteger(value) ? String(value) : value
  if (typeof text === 'string' && REVISION_RE.test(text) && BigInt(text) <= 9223372036854775807n) return text
  throw new Error('卡片设置版本格式无效')
}

// 单独使用 JSON.parse 会接受重复键，且会舍入数值形式的 Long 版本号。
// 先由 JSON.parse 校验语法，再扫描 token，保留根级 revision 的原始整数并拒绝任意层级的重复字段。
function parseSettings(raw) {
  JSON.parse(raw)
  const tokens = raw.match(/"(?:\\.|[^"\\])*"|[{}\[\]:,]|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?|true|false|null/g) || []
  let index = 0
  function value(depth, revision = false) {
    if (depth > 12) throw new Error('卡片设置嵌套过深')
    const token = tokens[index++]
    if (token === '{') {
      const result = {}
      const seen = new Set()
      while (tokens[index] !== '}') {
        const key = JSON.parse(tokens[index++])
        if (seen.has(key)) throw new Error('卡片设置包含重复字段')
        seen.add(key)
        index++ // 跳过冒号；JSON.parse 已经校验过语法。
        Object.defineProperty(result, key, { value: value(depth + 1, depth === 0 && key === 'revision'), enumerable: true, configurable: true, writable: true })
        if (tokens[index] !== ',') break
        index++
      }
      index++
      return result
    }
    if (token === '[') {
      const result = []
      while (tokens[index] !== ']') {
        result.push(value(depth + 1))
        if (tokens[index] !== ',') break
        index++
      }
      index++
      return result
    }
    return revision && REVISION_RE.test(token) ? revisionString(token) : JSON.parse(token)
  }
  return value(0)
}

function cloneWithoutSensitive(value) {
  if (Array.isArray(value)) return value.map(cloneWithoutSensitive)
  if (!isRecord(value)) return value
  const result = {}
  for (const [key, child] of Object.entries(value)) {
    // token 是连接凭据，revision 是手机端的乐观锁版本号；二者都不应进入可移植的个人备份。
    if (key === 'token' || key === 'revision') continue
    result[key] = cloneWithoutSensitive(child)
  }
  return result
}

/** 规范化旧版快照，补齐可选容器和版本默认值，同时保留用户自定义字段。 */
export function normalizeSnapshot(snapshot, revisionOverride) {
  if (!isRecord(snapshot)) throw new Error('卡片设置文件格式无效')
  const revision = revisionOverride === undefined
    ? (snapshot.revision === undefined ? undefined : revisionString(snapshot.revision))
    : revisionString(revisionOverride)
  if (revision === undefined) throw new Error('卡片设置版本格式无效')
  const template = isRecord(snapshot.template) ? snapshot.template : {}
  const typography = isRecord(snapshot.typography) ? snapshot.typography : {}
  return {
    ...snapshot,
    v: snapshot.v === undefined ? 1 : snapshot.v,
    revision,
    showTypes: Array.isArray(snapshot.showTypes) ? snapshot.showTypes : [],
    template: {
      ...template,
      v: template.v === undefined ? 1 : template.v,
      // 新增控件对应的字段在传输模型中允许缺省；规范化时补齐容器，
      // 使旧设置可以直接进入编辑流程，而不必在每次访问时判空。
      textColors: isRecord(template.textColors) ? { ...template.textColors } : {},
      cardBackground: isRecord(template.cardBackground) ? { ...template.cardBackground } : {},
      divider: isRecord(template.divider) ? { ...template.divider } : {},
    },
    typography: {
      ...typography,
      v: typography.v === undefined ? 1 : typography.v,
      items: isRecord(typography.items) ? { ...typography.items } : {},
    },
  }
}

/** 解码手机端 JSON 快照并补齐兼容字段；保留大整数 revision 的精确值。 */
export function decodeSnapshot(raw) {
  if (typeof raw !== 'string') throw new Error('卡片设置文件格式无效')
  // 仅在解析前识别根级数值 revision；若先交给 JSON.parse，超过 Number.MAX_SAFE_INTEGER 的 Long 会被舍入。
  const parsed = parseSettings(raw)
  return normalizeSnapshot(parsed)
}

/** 编码完整快照供手机接口使用，并将字符串形式的 revision 还原为 JSON 整数。 */
export function encodeSnapshot(snapshot) {
  const value = normalizeSnapshot(snapshot)
  return JSON.stringify(value).replace(/("revision"\s*:\s*)"([0-9]+)"/, '$1$2')
}

const COLOR_KEYS = new Set([
  'godReview.label', 'godReview.body', 'authorReview.label', 'authorReview.body',
  'authorSay.title', 'authorSay.body', 'authorSay.groupIntro', 'authorSay.groupName',
  'authorSay.groupTips', 'authorSay.groupNumber', 'authorSay.reply', 'authorSay.footer',
  'authorSay.ribbonBadge', 'chapterSay.title', 'chapterSay.totalCount', 'chapterSay.userName',
  'chapterSay.body', 'chapterSay.time', 'chapterSay.likes',
])
const CARD_KINDS = new Set(['godReview', 'authorReview', 'authorSay', 'chapterSay'])
const TEMPLATE_FIELDS = new Set([
  'v', 'paddingEm', 'gapEm', 'cornerRadiusEm', 'bodyTextScale', 'titleTextScale', 'detailTextScale',
  'showAvatar', 'showAuthorAvatar', 'showChapterAvatar', 'textColors', 'cardBackground', 'divider', 'appearance', 'avatars', 'contentSpacing',
  'godReviewTitle', 'authorReviewTitle', 'authorSayTitle', 'chapterSayTitle', 'replyCount',
  'groupNumber', 'reviewDetails', 'reviewDetailsNoTime',
])
const ROOT_FIELDS = new Set([
  'v', 'revision', 'showTypes', 'convertLegacySvg', 'template', 'typography', 'styleSource', 'legacyTextSize',
])
const STYLE_FIELDS = new Set(['sizeSp', 'lineSpacingMultiplier', 'paragraphSpacingDp'])

// 对对象字段执行白名单与必填项校验，防止导入时静默接受未知结构。
function assertKeys(value, allowed, required = []) {
  if (!isRecord(value) || Object.keys(value).some(key => !allowed.has(key)) || required.some(key => !(key in value))) {
    throw new Error('卡片设置文件字段无效')
  }
}

// 颜色对象仅允许日间/夜间键；非空值必须是六位 RGB 或八位 Android ARGB 十六进制色。
function assertColor(value) {
  assertKeys(value, new Set(['day', 'night']))
  for (const color of Object.values(value)) {
    if (typeof color !== 'string' || (color !== '' && !COLOR_RE.test(color))) throw new Error('颜色格式无效，请完成颜色输入')
  }
}

function assertColors(value, allowedKeys) {
  assertKeys(value, allowedKeys)
  for (const colors of Object.values(value)) assertColor(colors)
}

// 拒绝非数值、非有限值和越界值，防止控件暂态或非法配置进入手机设置。
function assertNumber(value, min, max) {
  if (typeof value !== 'number' || !Number.isFinite(value) || value < min || value > max) {
    throw new Error('卡片设置数值超出范围或格式无效')
  }
}

// 分组外观只保存显式覆盖项；缺省维度沿用原有模板值，不在规范化时补默认值。
function validateAppearance(appearance) {
  assertKeys(appearance, new Set(['review', 'discussion']))
  for (const geometry of Object.values(appearance)) {
    assertKeys(geometry, new Set(['paddingEm', 'gapEm', 'cornerRadiusEm']))
    for (const dimension of Object.values(geometry)) assertNumber(dimension, 0, 4)
  }
}

// 校验模板字段、范围、占位符白名单及可选配色/分隔线，避免把不支持的配置写回设备。
function validateTemplate(template) {
  assertKeys(template, TEMPLATE_FIELDS, [
    'v', 'paddingEm', 'gapEm', 'cornerRadiusEm', 'bodyTextScale', 'titleTextScale', 'detailTextScale',
    'showAvatar', 'godReviewTitle', 'authorReviewTitle', 'authorSayTitle', 'chapterSayTitle',
    'replyCount', 'groupNumber', 'reviewDetails', 'reviewDetailsNoTime',
  ])
  if (template.v !== 1) throw new Error('卡片模板版本无效')
  for (const key of ['paddingEm', 'gapEm', 'cornerRadiusEm']) assertNumber(template[key], 0, 4)
  for (const key of ['bodyTextScale', 'titleTextScale', 'detailTextScale']) assertNumber(template[key], 0.5, 2)
  if (typeof template.showAvatar !== 'boolean') throw new Error('头像设置格式无效')
  for (const key of ['showAuthorAvatar', 'showChapterAvatar']) {
    if (template[key] !== undefined && template[key] !== null && typeof template[key] !== 'boolean') throw new Error('头像设置格式无效')
  }
  for (const key of ['godReviewTitle', 'authorReviewTitle', 'authorSayTitle', 'chapterSayTitle', 'replyCount', 'groupNumber', 'reviewDetails', 'reviewDetailsNoTime']) {
    const text = template[key]
    const allowed = { authorSayTitle: ['authorName'], chapterSayTitle: ['totalCount'], replyCount: ['replyCount'], groupNumber: ['number'], reviewDetails: ['time', 'agreeAmount'], reviewDetailsNoTime: ['agreeAmount'] }[key] || []
    if (typeof text !== 'string' || text.length > 512 || !/^(?:[^\uD800-\uDFFF]|[\uD800-\uDBFF][\uDC00-\uDFFF])*$/.test(text)) throw new Error('卡片文案格式无效')
    let start = text.indexOf('${')
    while (start >= 0) {
      const end = text.indexOf('}', start + 2)
      if (end < 0 || !allowed.includes(text.slice(start + 2, end))) throw new Error('卡片文案占位符无效')
      start = text.indexOf('${', end + 1)
    }
  }
  if (template.textColors !== undefined) assertColors(template.textColors, COLOR_KEYS)
  if (template.cardBackground !== undefined) assertColors(template.cardBackground, CARD_KINDS)
  if (template.appearance !== undefined) validateAppearance(template.appearance)
  if (template.contentSpacing !== undefined) {
    assertKeys(template.contentSpacing, new Set([...COLOR_KEYS].filter(key => /^(authorSay|chapterSay)\./.test(key) && key !== 'authorSay.ribbonBadge')))
    for (const spacing of Object.values(template.contentSpacing)) {
      assertKeys(spacing, new Set(['topDp', 'bottomDp']))
      for (const value of Object.values(spacing)) assertNumber(value, 0, 96)
    }
  }
  if (template.avatars !== undefined) {
    assertKeys(template.avatars, new Set(['authorSay', 'chapterSay']))
    for (const avatar of Object.values(template.avatars)) {
      assertKeys(avatar, new Set(['sizeDp', 'gapDp', 'cornerRadiusDp']))
      for (const [key, value] of Object.entries(avatar)) {
        assertNumber(value, key === 'sizeDp' ? 8 : 0, key === 'cornerRadiusDp' ? 48 : 96)
      }
    }
  }
  if (template.divider !== undefined) {
    assertKeys(template.divider, new Set(['lengthRatio', 'thicknessDp', 'verticalSpacingDp', 'color']))
    for (const [key, min, max] of [['lengthRatio', 0, 1], ['thicknessDp', 0, 16], ['verticalSpacingDp', 0, 96]]) {
      if (template.divider[key] !== undefined) assertNumber(template.divider[key], min, max)
    }
    if (template.divider.color !== undefined) assertColor(template.divider.color)
  }
}

// 排版项目必须覆盖所有已知文本键；逐项检查字段集合和字号、行距、段间距边界。
function validateTypography(typography) {
  assertKeys(typography, new Set(['v', 'items']), ['v', 'items'])
  if (typography.v !== 2) throw new Error('文字排版版本无效')
  assertKeys(typography.items, COLOR_KEYS)
  if (Object.keys(typography.items).length !== COLOR_KEYS.size) throw new Error('文字排版项目不完整')
  for (const style of Object.values(typography.items)) {
    assertKeys(style, STYLE_FIELDS, ['sizeSp', 'lineSpacingMultiplier', 'paragraphSpacingDp'])
    assertNumber(style.sizeSp, 1, 160)
    assertNumber(style.lineSpacingMultiplier, 0.8, 2)
    assertNumber(style.paragraphSpacingDp, 0, 96)
  }
}

// 可移植设置采用严格根级字段白名单；revision 可缺省，但其他必需配置必须完整有效。
function validatePortableShape(value) {
  assertKeys(value, ROOT_FIELDS, ['v', 'showTypes', 'convertLegacySvg', 'template', 'typography', 'styleSource', 'legacyTextSize'])
  if (value.v !== 1) throw new Error('卡片设置版本无效')
  if (value.revision !== undefined) revisionString(value.revision)
  if (!Array.isArray(value.showTypes) || value.showTypes.some(kind => typeof kind !== 'string' || !CARD_KINDS.has(kind)) || new Set(value.showTypes).size !== value.showTypes.length) {
    throw new Error('卡片类型设置无效')
  }
  if (typeof value.convertLegacySvg !== 'boolean') throw new Error('SVG 转换设置格式无效')
  if (typeof value.styleSource !== 'string' || value.styleSource.length > 256) throw new Error('样式来源格式无效')
  assertNumber(value.legacyTextSize, 10, 40)
  if (!Number.isInteger(value.legacyTextSize)) throw new Error('旧版字号必须为整数')
  validateTemplate(value.template)
  validateTypography(value.typography)
}

/** 上传前校验完整快照，拒绝尚未完成的颜色输入以及超出支持范围的分隔线参数。 */
export function validateSnapshot(snapshot) {
  const value = normalizeSnapshot(snapshot)
  const template = value.template
  assertColors(template.textColors, COLOR_KEYS)
  assertColors(template.cardBackground, CARD_KINDS)
  if (template.divider.color !== undefined) assertColor(template.divider.color)
  for (const [key, min, max] of [['lengthRatio', 0, 1], ['thicknessDp', 0, 16], ['verticalSpacingDp', 0, 96]]) {
    if (template.divider[key] !== undefined) assertNumber(template.divider[key], min, max)
  }
  validatePortableShape(value)
  return value
}

/** 序列化可移植备份；移除手机端 revision 和连接 token，不把它们带入导出文件。 */
export function encodeSettingsForExport(snapshot) {
  const value = cloneWithoutSensitive(normalizeSnapshot(snapshot))
  delete value.revision
  const raw = JSON.stringify(value)
  if (byteLength(raw) > MAX_SETTINGS_BYTES) throw new Error('导出文件超过 128 KiB 限制')
  return raw
}

/** 完整解码并校验备份后才返回草稿；忽略备份中的版本号，改用当前手机 revision 以供后续并发校验。 */
export function decodeImportedSettings(raw, currentRevision) {
  if (typeof raw !== 'string' || byteLength(raw) > MAX_SETTINGS_BYTES) {
    throw new Error('导入文件超过 128 KiB 限制')
  }
  const safeRevision = revisionString(currentRevision)
  const parsed = parseSettings(raw)
  validatePortableShape(parsed)
  const imported = { ...parsed, revision: safeRevision }
  return validateSnapshot(normalizeSnapshot(imported, safeRevision))
}

// 为界面调用与针对性 Node 测试保留简短别名。
export const exportSettings = encodeSettingsForExport
export const importSettings = decodeImportedSettings
