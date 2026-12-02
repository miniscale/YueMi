import test from 'node:test'
import assert from 'node:assert/strict'
import { templateKeysForKind, typographyForKind } from '../src/utils/reviewCardFields.js'

test('each card exposes only its own template fields', () => {
  assert.deepEqual(templateKeysForKind('godReview'), ['godReviewTitle'])
  assert.deepEqual(templateKeysForKind('authorReview'), ['authorReviewTitle'])
  assert.deepEqual(templateKeysForKind('authorSay'), ['authorSayTitle', 'replyCount', 'groupNumber'])
  assert.deepEqual(templateKeysForKind('chapterSay'), ['chapterSayTitle', 'reviewDetails', 'reviewDetailsNoTime'])
  assert.deepEqual(templateKeysForKind('unknown'), [])
})

test('switching card types preserves the original typography drafts', () => {
  const items = {
    'godReview.label': { sizeSp: 14.5 }, 'godReview.body': { sizeSp: 16 },
    'authorReview.label': { sizeSp: 15 }, 'authorReview.body': { sizeSp: 17 },
    'authorSay.title': { sizeSp: 18 }, 'chapterSay.title': { sizeSp: 19 },
    'chapterSay.body': { sizeSp: 20 }
  }
  const originalKeys = Object.keys(items)
  assert.deepEqual(typographyForKind(items, 'godReview').map(item => item.key), ['godReview.label', 'godReview.body'])
  const paragraph = typographyForKind(items, 'chapterSay')
  assert.deepEqual(paragraph.map(item => item.key), ['chapterSay.title', 'chapterSay.body'])
  assert.equal(paragraph[1].style, items['chapterSay.body'])
  paragraph[1].style.sizeSp = 24.5
  typographyForKind(items, 'authorSay')[0].style.sizeSp = 22
  assert.equal(typographyForKind(items, 'chapterSay')[1].style.sizeSp, 24.5)
  assert.equal(items['godReview.label'].sizeSp, 14.5)
  assert.deepEqual(Object.keys(items), originalKeys)
  assert.deepEqual(typographyForKind(items, 'god'), [])
})
