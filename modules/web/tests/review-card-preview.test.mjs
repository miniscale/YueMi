import test from 'node:test'
import assert from 'node:assert/strict'
import { previewCard, previewText, previewTypography, previewDetails, previewRowGap } from '../src/utils/reviewCardPreview.js'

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

test('preview derives geometry from the current body size without mutating drafts', () => {
  const draft = snapshot()
  const before = JSON.stringify(draft)
  assert.deepEqual(previewCard(draft, 'chapterSay').style, {
    fontSize: '17.5px', padding: '14px', borderRadius: '8.75px',
    '--card-gap': '10px', '--avatar-size': '35px', '--badge-inset': '6px',
  })
  assert.equal(JSON.stringify(draft), before)
  draft.template.cornerRadiusEm = 1.25
  assert.equal(previewCard(draft, 'chapterSay').style.borderRadius, '21.875px')
  draft.typography.items['chapterSay.body'].sizeSp = 20
  assert.equal(previewCard(draft, 'chapterSay').style.padding, '15px')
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
