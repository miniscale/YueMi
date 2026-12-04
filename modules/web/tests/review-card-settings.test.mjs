import test from 'node:test'
import assert from 'node:assert/strict'
import { decodeSnapshot, encodeSnapshot, normalizeSnapshot, validateSnapshot, encodeSettingsForExport, decodeImportedSettings } from '../src/utils/reviewCardSettings.js'
test('preserves revisions beyond JavaScript safe integers', () => {
  const raw = '{"v":1,"revision":9223372036854775806,"showTypes":[],"typography":{"v":2,"items":{}}}'
  const snapshot = decodeSnapshot(raw)
  snapshot.showTypes = ['godReview']
  assert.match(encodeSnapshot(snapshot), /"revision":9223372036854775806/)
})
test('rejects malformed revision rather than silently rounding it', () => {
  assert.throws(() => decodeSnapshot('{"revision":1.5}'))
  assert.throws(() => decodeSnapshot('{"revision":-1}'))
})

test('normalizes legacy optional containers without mutating input', () => {
  const legacy = { v: 1, revision: '7', template: { v: 1, showAvatar: true }, typography: { v: 2, items: {} } }
  const normalized = normalizeSnapshot(legacy)
  assert.deepEqual(normalized.template.textColors, {})
  assert.deepEqual(normalized.template.cardBackground, {})
  assert.deepEqual(normalized.template.divider, {})
  assert.equal(legacy.template.textColors, undefined)
})

test('portable export excludes revision and tokens; import adopts current revision', () => {
  const source = normalizeSnapshot({ ...validPortableSettings(), revision: '9', token: 'secret' })
  source.template.paddingEm = 1
  const exported = encodeSettingsForExport(source)
  assert.doesNotMatch(exported, /revision|token|secret/)
  const imported = decodeImportedSettings(exported, '9223372036854775806')
  assert.equal(imported.revision, '9223372036854775806')
  assert.equal(imported.template.paddingEm, 1)
})

test('rejects invalid colors and divider values before save', () => {
  const value = normalizeSnapshot({ v: 1, revision: '1', template: {}, typography: {} })
  value.template.textColors['chapterSay.body'] = { day: '#12' }
  assert.throws(() => validateSnapshot(value), /颜色格式无效/)
  delete value.template.textColors['chapterSay.body']
  value.template.divider.thicknessDp = 17
  assert.throws(() => validateSnapshot(value), /超出范围/)
})

test('rejects imports over 128 KiB and malformed JSON without a fallback draft', () => {
  assert.throws(() => decodeImportedSettings('{'.padEnd(128 * 1024 + 1, ' '), '2'))
  assert.throws(() => decodeImportedSettings('{"v":2}', '2'))
})

const typographyKeys = [
  'godReview.label', 'godReview.body', 'authorReview.label', 'authorReview.body',
  'authorSay.title', 'authorSay.body', 'authorSay.groupIntro', 'authorSay.groupName',
  'authorSay.groupTips', 'authorSay.groupNumber', 'authorSay.reply', 'authorSay.footer',
  'authorSay.ribbonBadge', 'chapterSay.title', 'chapterSay.totalCount', 'chapterSay.userName',
  'chapterSay.body', 'chapterSay.time', 'chapterSay.likes',
]
function validPortableSettings() {
  return {
    v: 1,
    showTypes: ['godReview', 'authorReview', 'authorSay', 'chapterSay'],
    convertLegacySvg: true,
    template: {
      v: 1, paddingEm: 0.75, gapEm: 0.55, cornerRadiusEm: 0.5,
      bodyTextScale: 1, titleTextScale: 1, detailTextScale: 0.85,
      showAvatar: true, godReviewTitle: '神评', authorReviewTitle: '作家评论',
      authorSayTitle: '${authorName}', chapterSayTitle: '本章说',
      replyCount: '查看${replyCount}条回复 >', groupNumber: '${number}, 申请加群',
      reviewDetails: '${time} · 赞 ${agreeAmount}', reviewDetailsNoTime: '赞 ${agreeAmount}',
      showAuthorAvatar: null, showChapterAvatar: false,
      textColors: { 'godReview.body': { day: '#112233' } },
      cardBackground: { godReview: { night: '#102030ff' } },
      divider: { lengthRatio: 0.5, thicknessDp: 2, verticalSpacingDp: 4, color: { day: '#ffffff' } },
    },
    typography: { v: 2, items: Object.fromEntries(typographyKeys.map(key => [key, {
      sizeSp: 16, lineSpacingMultiplier: 1, paragraphSpacingDp: 0,
    }])) },
    styleSource: 'custom',
    legacyTextSize: 16,
  }
}

function importJson(value, revision = '9223372036854775806') {
  return decodeImportedSettings(JSON.stringify(value), revision)
}

test('strictly accepts and preserves the complete native portable schema', () => {
  const imported = importJson(validPortableSettings())
  assert.equal(imported.revision, '9223372036854775806')
  assert.deepEqual(imported.showTypes, ['godReview', 'authorReview', 'authorSay', 'chapterSay'])
  assert.equal(imported.template.showAuthorAvatar, null)
  assert.equal(imported.template.showChapterAvatar, false)
  assert.deepEqual(imported.template.textColors['godReview.body'], { day: '#112233' })
  assert.deepEqual(imported.template.divider.color, { day: '#ffffff' })
  assert.equal(imported.typography.items['chapterSay.likes'].paragraphSpacingDp, 0)
})

test('import validates all values and ignores only a valid untrusted revision', () => {
  const input = validPortableSettings()
  input.revision = 1
  assert.equal(importJson(input, '11').revision, '11')
  for (const mutate of [
    value => { value.v = 2 },
    value => { value.unknown = true },
    value => { value.showTypes = ['godReview', 'bogus'] },
    value => { value.showTypes = ['godReview', 'godReview'] },
    value => { value.convertLegacySvg = 'true' },
    value => { value.template.paddingEm = 4.01 },
    value => { value.template.showAuthorAvatar = 1 },
    value => { value.template.textColors.bogus = { day: '#112233' } },
    value => { value.template.cardBackground.godReview = { day: '#12345' } },
    value => { value.template.divider.thicknessDp = 16.01 },
    value => { value.template.divider.unknown = 1 },
    value => { value.template.authorSayTitle = '${unknown}' },
    value => { value.template.chapterSayTitle = '${totalCount}' + String.fromCharCode(0xd800) },
    value => { delete value.typography.items['chapterSay.likes'] },
    value => { value.typography.items['chapterSay.likes'].sizeSp = 160.01 },
    value => { value.typography.items['chapterSay.likes'].unknown = 1 },
    value => { value.styleSource = 's'.repeat(257) },
    value => { value.legacyTextSize = 9 },
    value => { value.revision = '9223372036854775808' },
  ]) {
    const invalid = validPortableSettings()
    mutate(invalid)
    assert.throws(() => importJson(invalid, '11'))
  }
})

test('import rejects duplicate keys, including escaped-equivalent keys, atomically', () => {
  const duplicateRoot = '{"v":1,"v":2}'
  const duplicateNested = JSON.stringify(validPortableSettings()).replace('"paddingEm":0.75', '"paddingEm":0.75,"paddingEm":1')
  const escapedDuplicate = '{"v":1,"\\u0076":2}'
  for (const raw of [duplicateRoot, duplicateNested, escapedDuplicate]) {
    assert.throws(() => decodeImportedSettings(raw, '19'))
  }
})

test('export includes all supported optional style fields but strips credentials and revisions', () => {
  const source = validPortableSettings()
  source.revision = '9223372036854775806'
  source.token = 'credential'
  const exported = encodeSettingsForExport(source)
  assert.doesNotMatch(exported, /revision|token|credential/)
  const roundTrip = decodeImportedSettings(exported, '22')
  assert.equal(roundTrip.revision, '22')
  assert.deepEqual(roundTrip.template.cardBackground, source.template.cardBackground)
  assert.deepEqual(roundTrip.template.divider, source.template.divider)
})

test('import rejects null legacy avatar while allowing nullable independent overrides', () => {
  const settings = validPortableSettings()
  settings.template.showAvatar = null
  assert.throws(() => decodeImportedSettings(JSON.stringify(settings), '23'), /头像/)
  settings.template.showAvatar = false
  settings.template.showAuthorAvatar = null
  settings.template.showChapterAvatar = null
  const imported = decodeImportedSettings(JSON.stringify(settings), '23')
  assert.equal(imported.template.showAvatar, false)
  assert.equal(imported.template.showAuthorAvatar, null)
  assert.equal(imported.template.showChapterAvatar, null)
})

test('full snapshot wire codec preserves signed-Long range exactly and rejects overflow', () => {
  const snapshot = validPortableSettings()
  snapshot.revision = '9223372036854775806'
  assert.match(encodeSnapshot(snapshot), /"revision":9223372036854775806/)
  assert.equal(decodeSnapshot(encodeSnapshot(snapshot)).revision, '9223372036854775806')
  assert.throws(() => decodeSnapshot(JSON.stringify({ ...snapshot, revision: 9223372036854775808 })))
})

test('avatars preserve optional geometry through wire and portable round trips without adding defaults', () => {
  const source = { ...validPortableSettings(), revision: '24' }
  assert.equal(validateSnapshot(source).template.avatars, undefined)
  for (const avatars of [{}, { authorSay: {} }, { chapterSay: {} }, { authorSay: { sizeDp: 8, gapDp: 0, cornerRadiusDp: 0 }, chapterSay: { sizeDp: 96, gapDp: 96, cornerRadiusDp: 48 } }]) {
    source.template.avatars = avatars
    assert.deepEqual(validateSnapshot(source).template.avatars, avatars)
    assert.deepEqual(decodeSnapshot(encodeSnapshot(source)).template.avatars, avatars)
    assert.deepEqual(decodeImportedSettings(encodeSettingsForExport(source), '25').template.avatars, avatars)
  }
})

test('avatars reject unknown, nullable, wrong-type, duplicate and out-of-range values', () => {
  const source = { ...validPortableSettings(), revision: '24' }
  for (const avatars of [null, [], { review: {} }, { authorSay: null }, { chapterSay: [] }, { authorSay: { unknown: 1 } }, ...['sizeDp', 'gapDp', 'cornerRadiusDp'].flatMap(key => [null, '12', NaN, Infinity, -1, 97].map(value => ({ authorSay: { [key]: value } }))), { chapterSay: { sizeDp: 7.9 } }, { chapterSay: { cornerRadiusDp: 48.1 } }]) {
    source.template.avatars = avatars
    assert.throws(() => validateSnapshot(source))
    assert.throws(() => decodeImportedSettings(encodeSettingsForExport(source), '25'))
  }
  source.template.avatars = { authorSay: { sizeDp: 32 } }
  const duplicate = encodeSettingsForExport(source).replace('"sizeDp":32', '"sizeDp":32,"sizeDp":40')
  assert.throws(() => decodeImportedSettings(duplicate, '25'), /重复/)
})

test('appearance supports optional independent review and discussion geometry', () => {
  const snapshot = validPortableSettings()
  snapshot.revision = '24'
  snapshot.template.appearance = {
    review: { paddingEm: 0, gapEm: 1.25, cornerRadiusEm: 4 },
    discussion: { paddingEm: 2.5, gapEm: 0, cornerRadiusEm: 3.75 },
  }
  const validated = validateSnapshot(snapshot)
  assert.deepEqual(validated.template.appearance, snapshot.template.appearance)
  const decoded = decodeSnapshot(encodeSnapshot(validated))
  assert.deepEqual(decoded.template.appearance, snapshot.template.appearance)
  const portable = decodeImportedSettings(encodeSettingsForExport(snapshot), '25')
  assert.deepEqual(portable.template.appearance, snapshot.template.appearance)
  assert.equal(portable.revision, '25')
})

test('appearance accepts empty groups and preserves old snapshots without adding defaults', () => {
  const snapshot = validPortableSettings()
  snapshot.revision = '24'
  for (const appearance of [{}, { review: {} }, { discussion: {} }, { review: {}, discussion: {} }]) {
    snapshot.template.appearance = appearance
    assert.deepEqual(validateSnapshot(snapshot).template.appearance, appearance)
    assert.deepEqual(decodeImportedSettings(encodeSettingsForExport(snapshot), '25').template.appearance, appearance)
  }

  const legacy = validPortableSettings()
  legacy.revision = '24'
  const normalized = normalizeSnapshot(legacy)
  assert.equal(Object.hasOwn(normalized.template, 'appearance'), false)
  assert.equal(Object.hasOwn(decodeSnapshot(encodeSnapshot(legacy)).template, 'appearance'), false)
  assert.equal(Object.hasOwn(decodeImportedSettings(encodeSettingsForExport(legacy), '25').template, 'appearance'), false)
  assert.doesNotMatch(encodeSnapshot(legacy), /"appearance"/)
})

test('appearance rejects null, unknown groups and fields, wrong types, and out-of-range numbers', () => {
  const mutateAppearance = mutation => {
    const snapshot = validPortableSettings()
    snapshot.revision = '24'
    snapshot.template.appearance = { review: {}, discussion: {} }
    mutation(snapshot.template.appearance)
    return snapshot
  }
  for (const appearance of [
    null,
    { unknown: {} },
    { review: null },
    { review: { unknown: 1 } },
    { review: { paddingEm: '1' } },
    { review: { paddingEm: -0.01 } },
    { review: { gapEm: 4.01 } },
    { discussion: { cornerRadiusEm: NaN } },
  ]) {
    const snapshot = validPortableSettings()
    snapshot.revision = '24'
    snapshot.template.appearance = appearance
    assert.throws(() => validateSnapshot(snapshot))
    assert.throws(() => decodeImportedSettings(encodeSettingsForExport(snapshot), '25'))
  }
  assert.throws(() => validateSnapshot(mutateAppearance(value => { value.review = { paddingEm: Infinity } })))
})
