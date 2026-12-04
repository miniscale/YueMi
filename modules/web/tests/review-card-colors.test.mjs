import test from 'node:test'
import assert from 'node:assert/strict'
const colors = await import(new URL('../src/utils/reviewCardColors.js', import.meta.url).href)

test('card backgrounds match native review and discussion defaults', () => {
  assert.deepEqual(colors.defaultCardColors('godReview'), { day: '#eaeede', night: '#2c2c2e' })
  assert.deepEqual(colors.defaultCardColors('authorReview'), { day: '#eaeede', night: '#2c2c2e' })
  assert.deepEqual(colors.defaultCardColors('authorSay'), { day: '#e6ecda', night: '#2c2c2e' })
  assert.deepEqual(colors.defaultCardColors('chapterSay'), { day: '#e6ecda', night: '#2c2c2e' })
})

test('text colors expose native defaults by card kind and field', () => {
  assert.deepEqual(colors.defaultTextColors('godReview.body'), { day: '#626552', night: '#c7c7cc' })
  assert.deepEqual(colors.defaultTextColors('authorReview.label'), { day: '#ffffff', night: '#ffffff' })
  assert.deepEqual(colors.defaultTextColors('authorSay.title'), { day: '#4d5a4e', night: '#f2f2f7' })
  assert.deepEqual(colors.defaultTextColors('authorSay.groupNumber'), { day: '#49986f', night: '#30d158' })
  assert.deepEqual(colors.defaultTextColors('authorSay.reply'), { day: '#39443a', night: '#aeaeb2' })
  assert.deepEqual(colors.defaultTextColors('authorSay.groupName'), { day: '#505a51', night: '#c7c7cc' })
  assert.deepEqual(colors.defaultTextColors('authorSay.ribbonBadge'), { day: '#ffffff', night: '#ffffff' })
  assert.deepEqual(colors.defaultTextColors('chapterSay.userName'), { day: '#333333', night: '#ffffff' })
  assert.deepEqual(colors.defaultTextColors('chapterSay.totalCount'), { day: '#999999', night: '#8e8e93' })
  assert.deepEqual(colors.defaultTextColors('chapterSay.likes'), { day: '#666666', night: '#aeaeb2' })
  assert.deepEqual(colors.defaultTextColors('unknown.unknown'), { day: '#626552', night: '#c7c7cc' })
})

test('divider defaults blend chapter surface and title color as native renderer does', () => {
  assert.deepEqual(colors.defaultDividerColors(), { day: '#d4d9c9', night: '#414142' })
  assert.deepEqual(colors.defaultDividerColors({ day: '#123456', night: '#000000' }), { day: '#153352', night: '#191919' })
})
