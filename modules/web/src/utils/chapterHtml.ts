import DOMPurify from 'dompurify'
import { renderChapterImages } from './paragraphReview.js'

/** 清理源内容中的可执行行为，段评入口由图片渲染逻辑生成。 */
export function renderChapterHtml(content: string, proxy: (source: string, full: boolean) => string): string {
  const container = document.createElement('div')
  if (!DOMPurify.isSupported) {
    container.textContent = content
    return container.innerHTML
  }
  const fragment = DOMPurify.sanitize(renderChapterImages(content, proxy), {
    ALLOWED_TAGS: ['b', 'strong', 'i', 'em', 'u', 's', 'del', 'small', 'sub', 'sup', 'br', 'p', 'div', 'span', 'blockquote', 'ul', 'ol', 'li', 'ruby', 'rt', 'rp', 'img'],
    ALLOWED_ATTR: ['src', 'alt', 'title', 'width', 'height', 'loading', 'class', 'role', 'tabindex', 'aria-label', 'data-review-source', 'data-web-bubble-scale'],
    ALLOW_DATA_ATTR: false,
    ADD_URI_SAFE_ATTR: ['data-review-source'],
    ALLOW_ARIA_ATTR: false,
    FORBID_ATTR: ['style'],
    RETURN_DOM_FRAGMENT: true,
  })
  // 禁止源内容自带 CSS，仅按 Android 端提供的比例恢复限定范围内的气泡高度（em）。
  for (const image of fragment.querySelectorAll<HTMLImageElement>('img[data-web-bubble-scale]')) {
    const scale = Number(image.getAttribute('data-web-bubble-scale'))
    if (Number.isFinite(scale) && scale >= 0.5 && scale <= 1.5) image.style.height = `${scale}em`
  }
  container.append(fragment)
  return container.innerHTML
}
