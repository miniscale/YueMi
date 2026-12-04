import test from 'node:test'
import assert from 'node:assert/strict'
import { previewCard, previewText, previewTypography, previewDetails, previewRowGap, previewColor, previewDivider } from '../src/utils/reviewCardPreview.js'

test('colors resolve per mode and translate Android alpha before safe CSS output', () => {
  assert.equal(previewColor({ day: '#123456', night: '#80112233' }, 'day'), '#123456')
  assert.equal(previewColor({ day: '#123456', night: '#80112233' }, 'night'), '#11223380')
  assert.equal(previewColor({ day: '#112233' }, 'night'), undefined)
  for (const value of ['', '#fff', 'red', 'url(x)', null]) assert.equal(previewColor({ day: value }), undefined)
})

test('avatar controls are independent and missing values inherit the legacy toggle', () => {
  const draft = snapshot()
  draft.template.showAuthorAvatar = false
  assert.equal(previewCard(draft, 'authorSay').showAvatar, false)
  assert.equal(previewCard(draft, 'chapterSay').showAvatar, true)
  draft.template.showChapterAvatar = false
  draft.template.showAuthorAvatar = true
  assert.equal(previewCard(draft, 'authorSay').showAvatar, true)
  assert.equal(previewCard(draft, 'chapterSay').showAvatar, false)
})

test('card and text color edits select the current mode without mutating the draft', () => {
  const draft = snapshot()
  draft.template.cardBackground = { chapterSay: { day: '#123456', night: '#80112233' } }
  assert.equal(previewCard(draft, 'chapterSay', 'night').style.backgroundColor, '#11223380')
  assert.equal(previewCard(draft, 'authorSay').style.backgroundColor, undefined)
  assert.equal(previewTypography(undefined, { day: '#123456' }).color, '#123456')
})

test('divider uses an actual line size with symmetric spacing and zero thickness hides it', () => {
  const style = previewDivider({ lengthRatio: 0.5, thicknessDp: 2.5, verticalSpacingDp: 8, color: { night: '#80112233' } }, 'night')
  assert.equal(style.width, '50%')
  assert.equal(style.height, '2.5px')
  assert.equal(style.marginTop, '8px')
  assert.equal(style.marginBottom, '8px')
  assert.equal(style.backgroundColor, '#11223380')
  assert.equal(previewDivider({ thicknessDp: 0 }).display, 'none')
  assert.equal(previewDivider({ lengthRatio: 8, thicknessDp: 99, verticalSpacingDp: 120 }).width, '100%')
  assert.equal(previewDivider({ thicknessDp: NaN }).height, previewDivider().height)
})

test('mixed rows use the largest nonempty item gap on the outer paragraph', () => {
  const items = { a: { paragraphSpacingDp: 12.5 }, b: { paragraphSpacingDp: 20 }, empty: { paragraphSpacingDp: 96 } }
  const parts = [{ text: '群名称', key: 'a' }, { text: '提示', key: 'b' }, { text: ' ', key: 'empty' }]
  assert.equal(previewRowGap(items, parts).marginBottom, '20px')
  items.a.paragraphSpacingDp = 24.5
  assert.equal(previewRowGap(items, parts).marginBottom, '24.5px')
})

const snapshot = () => ({
  showTypes: ['godReview', 'authorReview', 'authorSay', 'chapterSay'],
  template: { paddingEm: 0.75, gapEm: 0.55, cornerRadiusEm: 0.5, showAvatar: true },
  typography: { items: { 'chapterSay.body': { sizeSp: 17.5, lineSpacingMultiplier: 1.25, paragraphSpacingDp: 7.5 } } },
})

test('preview selects the paired appearance and inherits unspecified legacy dimensions', () => {
  const draft = snapshot()
  draft.template.appearance = { review: { paddingEm: 1 }, discussion: { gapEm: 2, cornerRadiusEm: 1 } }
  assert.equal(previewCard(draft, 'godReview').style.padding, '16px')
  assert.equal(previewCard(draft, 'authorReview').style.padding, '16px')
  assert.equal(previewCard(draft, 'authorSay').style['--card-gap'], '32px')
  assert.equal(previewCard(draft, 'chapterSay').style['--card-gap'], '35px')
  assert.equal(previewCard(draft, 'chapterSay').style.padding, '14px')
})

test('preview derives geometry from the current body size without mutating drafts', () => {
  const draft = snapshot()
  const before = JSON.stringify(draft)
  assert.deepEqual(previewCard(draft, 'chapterSay').style, {
    fontSize: '17.5px', padding: '14px', borderRadius: '8.75px',
    '--card-gap': '10px', '--avatar-size': '35px', '--avatar-gap': '10px', '--avatar-corner': '17.5px', '--badge-inset': '6px',
  })
  assert.equal(JSON.stringify(draft), before)
  draft.template.cornerRadiusEm = 1.25
  assert.equal(previewCard(draft, 'chapterSay').style.borderRadius, '21.875px')
  draft.typography.items['chapterSay.body'].sizeSp = 20
  assert.equal(previewCard(draft, 'chapterSay').style.padding, '15px')
})

test('avatar geometry is independent, inherits each omitted dimension and leaves draft unchanged', () => {
  const draft = snapshot()
  draft.template.appearance = { discussion: { gapEm: 1.25 } }
  draft.template.avatars = { authorSay: { sizeDp: 48, gapDp: 0, cornerRadiusDp: 3 }, chapterSay: { sizeDp: 25 } }
  const before = JSON.stringify(draft)
  const author = previewCard(draft, 'authorSay').style
  assert.equal(author['--avatar-size'], '48px')
  assert.equal(author['--avatar-gap'], '0px')
  assert.equal(author['--avatar-corner'], '3px')
  const chapter = previewCard(draft, 'chapterSay').style
  assert.equal(chapter['--avatar-size'], '25px')
  assert.equal(chapter['--avatar-gap'], '22px')
  assert.equal(chapter['--avatar-corner'], '12.5px')
  assert.equal(chapter['--card-gap'], '22px')
  assert.equal(JSON.stringify(draft), before)
})

test('type visibility and avatar toggle reflect unsaved changes', () => {
  const draft = snapshot()
  assert.equal(previewCard(draft, 'chapterSay').visible, true)
  draft.showTypes = ['authorSay']
  draft.template.showAvatar = false
  assert.equal(previewCard(draft, 'chapterSay').visible, false)
  assert.equal(previewCard(draft, 'authorSay').showAvatar, false)
})

test('typography retains fractional sizes and tolerates temporarily cleared number controls', () => {
  assert.deepEqual(previewTypography(snapshot().typography.items['chapterSay.body']), {
    fontSize: '17.5px', lineHeight: '1.5', marginBottom: '7.5px',
  })
  for (const value of [undefined, null, NaN, Infinity]) {
    const style = previewTypography({ sizeSp: value, lineSpacingMultiplier: value, paragraphSpacingDp: value })
    assert.equal(style.fontSize, '16px')
    assert.equal(style.lineHeight, '1.2')
    assert.equal(style.marginBottom, '0px')
  }
})

test('template substitution is literal, single pass and leaves unknown tokens visible', () => {
  assert.equal(previewText('${authorName} / ${unknown}', { authorName: '<img src=x> $& ${totalCount}' }),
    '<img src=x> $& ${totalCount} / ${unknown}')
  assert.equal(previewText('', { authorName: '示例作者' }), '')
})

test('custom detail tokens keep independent time and likes typography', () => {
  assert.deepEqual(previewDetails('点赞 ${agreeAmount} · ${time}', '昨天', '24'), [
    { text: '点赞 ', key: 'chapterSay.time' }, { text: '24', key: 'chapterSay.likes' },
    { text: ' · ', key: 'chapterSay.time' }, { text: '昨天', key: 'chapterSay.time' },
  ])
})
