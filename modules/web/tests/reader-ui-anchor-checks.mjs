import { nextTick } from 'vue'
const flush = async () => { await nextTick(); await new Promise(resolve => setTimeout(resolve, 180)) }
const rectAt = (node, offset) => { const range = document.createRange(); range.setStart(node, offset); range.setEnd(node, offset + 1); return range.getBoundingClientRect() }
let tracked
window.measureTextAnchor = () => ({ offset: tracked.offset, sample: tracked.node.textContent.slice(tracked.offset, tracked.offset + 32), top: rectAt(tracked.node, tracked.offset).top, windowY: scrollY, paneY: document.querySelector('.chapter-wrapper').scrollTop, width: innerWidth })
window.setupTextAnchor = async () => {
  document.querySelector('.review-panel button[aria-label="关闭段评"]')?.click()
  window.store.config.readWidth = 960
  await flush()
  const paragraph = document.querySelector('.chapter [data-chapterpos] p')
  paragraph.textContent = Array.from({ length: 300 }, (_, i) => `第${String(i).padStart(3, '0')}句唯一定位：长段落中的这行文字必须在分区重排之后保留阅读坐标。`).join('')
  await flush()
  const node = paragraph.firstChild
  window.scrollBy(0, rectAt(node, Math.floor(node.length * .45)).top - 4)
  await flush()
  let low = 0, high = node.length
  while (low < high) { const middle = (low + high) >>> 1; if (rectAt(node, middle).bottom > 0) high = middle; else low = middle + 1 }
  tracked = { node, offset: low }
  document.getElementById('controls').style.visibility = 'hidden'
  return window.measureTextAnchor()
}
window.openAnchorReview = async () => { document.querySelector('[data-review-source]').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })); await flush(); return window.measureTextAnchor() }
window.closeAnchorReview = async () => { document.querySelector('.review-panel button[aria-label="关闭段评"]')?.click(); await flush(); return window.measureTextAnchor() }
// 独立量取手动滚动后可见字符，不沿用产品内部保存的锚点。
window.moveAndCaptureTextAnchor = async delta => {
  const viewport = document.querySelector('.chapter-wrapper')
  viewport.scrollTop += delta
  await flush()
  const paragraph = [...document.querySelectorAll('.chapter [data-chapterpos] p')].find(p => p.getBoundingClientRect().bottom > 0)
  const node = document.createTreeWalker(paragraph, NodeFilter.SHOW_TEXT).nextNode()
  let low = 0, high = node.length
  while (low < high) { const middle = (low + high) >>> 1; if (rectAt(node, middle).bottom > 0) high = middle; else low = middle + 1 }
  tracked = { node, offset: low }
  return window.measureTextAnchor()
}
window.anchorReady = true
