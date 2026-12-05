import DOMPurify from 'dompurify'
import { renderChapterImages } from './paragraphReview.js'

/** 清理源内容中的可执行行为，段评入口由图片渲染逻辑生成。 */
export function renderChapterHtml(content: string, proxy: (source: string, full: boolean) => string, fontFamily = '', fontScope?: symbol): string {
  const container = document.createElement('div')
  if (!DOMPurify.isSupported) {
    container.textContent = content
    return container.innerHTML
  }
  const fragment = DOMPurify.sanitize(renderChapterImages(content, proxy, fontFamily, fontScope), {
    ALLOWED_TAGS: ['b', 'strong', 'i', 'em', 'u', 's', 'del', 'small', 'sub', 'sup', 'br', 'p', 'div', 'span', 'blockquote', 'ul', 'ol', 'li', 'ruby', 'rt', 'rp', 'img', 'video', 'source'],
    ALLOWED_ATTR: ['src', 'poster', 'type', 'alt', 'title', 'width', 'height', 'loading', 'class', 'role', 'tabindex', 'aria-label', 'data-review-source', 'data-web-bubble-scale'],
    ALLOW_DATA_ATTR: false,
    ADD_URI_SAFE_ATTR: ['data-review-source'],
    ALLOW_ARIA_ATTR: false,
    FORBID_ATTR: ['style'],
    RETURN_DOM_FRAGMENT: true,
  })
  // 书源不能自动播放或注入样式；播放入口及响应式尺寸由阅读器固定提供。
  for (const media of fragment.querySelectorAll<HTMLVideoElement | HTMLSourceElement>('video, source')) {
    for (const attribute of ['src', 'poster']) {
      const value = media.getAttribute(attribute)
      if (!value) continue
      try {
        const url = new URL(value, document.baseURI)
        if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) media.removeAttribute(attribute)
      } catch { media.removeAttribute(attribute) }
    }
    if (media instanceof HTMLVideoElement) {
      media.controls = true
      media.preload = 'none'
      media.setAttribute('playsinline', '')
      media.style.width = '100%'
      media.style.maxWidth = '100%'
      media.style.height = 'auto'
    }
  }
  // 只恢复经过校验的气泡比例；视频尺寸由上方固定规则管理。
  for (const image of fragment.querySelectorAll<HTMLImageElement>('img[data-web-bubble-scale]')) {
    const scale = Number(image.getAttribute('data-web-bubble-scale'))
    if (Number.isFinite(scale) && scale >= 0.5 && scale <= 1.5) image.style.height = `${scale}em`
  }
  container.append(fragment)
  return container.innerHTML
}
