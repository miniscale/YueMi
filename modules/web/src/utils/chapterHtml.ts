import DOMPurify from 'dompurify'
import { renderChapterImages } from './paragraphReview.js'

/** Keep source formatting inert; only the image renderer may create review actions. */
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
  // Source CSS is forbidden. Restore only the Android-owned, bounded font-relative bubble size.
  for (const image of fragment.querySelectorAll<HTMLImageElement>('img[data-web-bubble-scale]')) {
    const scale = Number(image.getAttribute('data-web-bubble-scale'))
    if (Number.isFinite(scale) && scale >= 0.5 && scale <= 1.5) image.style.height = `${scale}em`
  }
  container.append(fragment)
  return container.innerHTML
}
