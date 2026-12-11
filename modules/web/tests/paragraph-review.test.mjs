import test from 'node:test'
import assert from 'node:assert/strict'
import { parseReviewSource, renderChapterImages, replaceChapterImageTags, safeMediaUrl } from '../src/utils/paragraphReview.js'

const proxy = src => `proxy:${src}`
test('title review accepts the original -1 action and keeps its count and inline size', () => {
 for (const image of ['dp:80', 'bubble:80', 'data:image/svg+xml;base64,PHN2Zy8+']) {
  const raw = `${image},{"click":"showBrowser(-1)"}`
  assert.equal(parseReviewSource(raw).paragraphId, '-1')
  const html = renderChapterImages(`完本活动<img src='${raw}'>`, proxy)
  assert.match(html, /data-review-source=/)
  assert.doesNotMatch(html, /chapter-full|review-full/)
 }
 for (const action of ['showBrowser(-2)', 'showBrowser(-1);evil()', 'showBrowser(-11)']) {
  assert.equal(parseReviewSource(`dp:80,${JSON.stringify({click: action})}`).paragraphId, null)
 }
})
test('media accepts Android signed URL lengths and rejects unsafe schemes and credentials', () => {
 const url = 'https://example.org/image?signature=' + 'a'.repeat(8100)
 assert.equal(safeMediaUrl(url), url)
 assert.equal(safeMediaUrl(url + 'a'.repeat(100)), '')
 for (const value of ['javascript:alert(1)', 'https://user:pass@example.org/x', 'https://example.org/\nimage']) assert.equal(safeMediaUrl(value), '')
})
test('ordinary illustrations keep attributes before and after src and fill a standalone paragraph', () => {
 const html = renderChapterImages('<img alt="封面 > 插图" src="https://example.org/a.png" width="320" height="180" title="插图">', proxy)
 assert.match(html, /alt="封面 &gt; 插图"/)
 assert.match(html, /width="320"/)
 assert.match(html, /height="180"/)
 assert.match(html, /title="插图"/)
 assert.match(html, /class="[^"]*chapter-full/)
 assert.match(html, /src="proxy:https:/)
})
test('illustrations followed by paragraph review bubbles retain full width and proxy resolution', () => {
 for (const bubble of ['dp:4', 'bubble:4', 'data:image/svg+xml;base64,PHN2Zy8+']) {
  const calls = []
  const html = renderChapterImages(`<img src="https://example.org/photo.jpg"> <img src='${bubble},{"click":"showBrowser(4)"}'>`, (src, full) => { calls.push({ src, full }); return `proxy:${src}` })
  assert.match(html, /class="chapter-full"/)
  assert.equal(calls[0].full, true)
  assert.match(html, /class="chapter-image"/)
  assert.match(html, /data-review-source=/)
 }
})
test('text with an inline illustration and review bubble keeps the illustration inline', () => {
 const html = renderChapterImages('正文<img src="https://example.org/emoji.png"><img src=\'dp:4,{"click":"showBrowser(4)"}\'>', proxy)
 assert.doesNotMatch(html, /chapter-full|review-full/)
})
test('standalone bubbles stay inline sized and malformed options do not truncate URLs', () => {
 const html = renderChapterImages('<img src=\'dp:3,{"click":"showBrowser(3)"}\'>', proxy)
 assert.doesNotMatch(html, /review-full|chapter-full/)
 const src = 'https://example.org/image,{not-json}'
 assert.equal(parseReviewSource(src).image, src)
})
test('options support whitespace and text containing angle brackets without losing the image', () => {
 const src = 'dp:12, {"click":"showBrowser(12)","displayText":"<12>"}'
 const html = renderChapterImages(`<img title="bubble" src='${src}' alt="段评">`, proxy)
 assert.match(html, /data-review-source=/)
 assert.equal(parseReviewSource(src).paragraphId, '12')
 assert.equal(replaceChapterImageTags(`<b>x</b><img src='${src}' alt="a>b">y`, () => ' '), '<b>x</b> y')
})
test('inline images remain inline and existing classes survive', () => {
 const html = renderChapterImages('a<img class="emoji" src="https://example.org/x.png" alt="笑">b', proxy)
 assert.match(html, /class="emoji chapter-image"/)
 assert.doesNotMatch(html, /chapter-full/)
})
test('JSON within JSON options is not mistaken for the start delimiter', () => {
 const src = 'dp:2,{"displayText":",{xx}","click":"showBrowser(2)"}'
 assert.equal(parseReviewSource(src).paragraphId, '2')
})
test('invalid action types and javascript media never become active images', () => {
 assert.equal(parseReviewSource('dp:1,{"click":{}}').paragraphId, null)
 const html = renderChapterImages('<img src="javascript:alert(1)" onerror="alert(2)">', proxy)
 assert.doesNotMatch(html, /javascript:|onerror|alert\(/)
})
test('native cards reject oversized and invalid structured metadata instead of partial content', () => {
 const card = Buffer.from(JSON.stringify({v:1,kind:'chapterSay',totalCount:1,reviews:[{text:123}]})).toString('base64')
 const html = renderChapterImages(`<img src='native://review,{"nativeCard":"${card}"}'>`, proxy)
 assert.match(html, /评论卡片数据无效/)
})

test('inline SVG keeps img and separates source options with embedded quotes', () => {
 const src = 'data:image/svg+xml;base64,PHN2Zy8+,{"click":"showBrowser(12)","style":"full"}'
 const html = renderChapterImages(`正文<img src='${src}'>`, x => x)
 assert.match(html, /<img /)
 assert.match(html, /src="data:image\/svg\+xml;base64,PHN2Zy8\+"/)
 assert.match(html, /data-review-source=/)
 assert.equal(parseReviewSource(src).paragraphId, '12')
})
test('dp bubbles use the Android image endpoint and preserve the complete configuration', () => {
 const raw = 'dp:23,{"pclick":"showBrowser(-10)"}'
 const calls = []
 const html = renderChapterImages(`<img src='${raw}'>`, (src, full) => { calls.push({ src, full }); return 'https://reader.test/image?native=1' })
 assert.deepEqual(calls, [{ src: raw, full: false }])
 assert.match(html, /https:\/\/reader.test\/image/)
 assert.doesNotMatch(html, /data:image\/svg\+xml/)
 assert.equal(parseReviewSource('dp:23,{"pclick":"showBrowser(-10)"}').paragraphId, '-10')
})
test('Android bubble scale remains font-relative and rejects invalid scale attributes', () => {
 const html = renderChapterImages('<img data-web-bubble-scale="1.5" src="dp:2">', proxy)
 assert.match(html, /height:\s*1\.5em/)
 for (const scale of ['NaN', 'Infinity', '-1', '0', '100', '1;display:none']) {
  const invalid = renderChapterImages(`<img data-web-bubble-scale="${scale}" src="dp:2">`, proxy)
  assert.doesNotMatch(invalid, /style=/)
 }
})
test('arbitrary image actions are never executed as script', () => {
 assert.equal(parseReviewSource('dp:1,{"click":"deleteEverything()"}').paragraphId, null)
})
test('fixed paragraph actions accept Android whitespace but reject trailing script', () => {
 for (const click of [' showBrowser ( 7 ) ; ', '\nshowBrowser(\'7\')\t', 'showBrowser ( "-10" )']) {
  const src = `dp:7,${JSON.stringify({ click })}`
  assert.equal(parseReviewSource(src).paragraphId, click.includes('-10') ? '-10' : '7')
  assert.match(renderChapterImages(`<img src='${src.replaceAll("'", '&#39;')}'>`, proxy), /data-review-source=/)
 }
 for (const click of ['showBrowser(7); deleteEverything()', 'showBrowser(7 + 1)', 'xshowBrowser(7)']) {
  assert.equal(parseReviewSource(`dp:7,${JSON.stringify({ click })}`).paragraphId, null)
 }
})
test('source-less images and source CSS cannot become controlled image content', () => {
 const html = renderChapterImages('<img onerror="evil()">', proxy)
 assert.equal(html, '')
 const image = renderChapterImages('<img src="dp:1" style="position:fixed;inset:0" onload="evil()">', proxy)
 assert.doesNotMatch(image, /onload|position:fixed/)
})
test('source-provided review metadata is removed before fixed actions are generated', () => {
 const image = renderChapterImages('<img src="https://example.org/x" data-review-source="dp:8" role="button" tabindex="0">', proxy)
 assert.doesNotMatch(image, /data-review-source|role=|tabindex=/)
})
test('native cards render as SVG rather than requesting native scheme', () => {
 const card = Buffer.from(JSON.stringify({v:1,kind:'godReview',text:'完整神评',paragraphId:'12'})).toString('base64')
 const html = renderChapterImages(`<img src='native://review,{"style":"full","click":"showBrowser(12)","nativeCard":"${card}"}'>`, x => x)
 assert.match(html, /data:image\/svg\+xml/)
 assert.doesNotMatch(html, /src="native:/)
})
