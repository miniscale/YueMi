import { MAX_CARD_FONT_BYTES } from './readingFontSubsetCore.js'

const queue = []
let active
const pump = () => {
  if (!active && queue.length) { active = queue.shift(); active.start() }
}

/** 串行生成有限子集；期限包含排队时间，字体替换时中止旧代次。 */
export function requestFontSubset(bytes, text, signal) {
  if (typeof Worker !== 'function' || typeof WebAssembly !== 'object') return Promise.reject(new Error('浏览器不支持字体子集'))
  if (queue.length >= 31) return Promise.reject(new Error('字体子集队列已满'))
  return new Promise((resolve, reject) => {
    let worker, timer, settled = false
    const finish = (error, value) => {
      if (settled) return
      settled = true
      clearTimeout(timer)
      worker?.terminate()
      signal.removeEventListener('abort', cancel)
      const index = queue.indexOf(job)
      if (index !== -1) queue.splice(index, 1)
      if (active === job) active = undefined
      error ? reject(error) : resolve(value)
      pump()
    }
    const cancel = () => finish(new Error('字体子集已取消'))
    const job = { start() {
      if (signal.aborted) { cancel(); return }
      try {
        worker = new Worker(new URL('./readingFontSubset.worker.js', import.meta.url), { type: 'module' })
        worker.onmessage = ({ data }) => {
          if (data?.error) { finish(new Error(data.error)); return }
          if (!(data?.bytes instanceof ArrayBuffer) || !data.bytes.byteLength || data.bytes.byteLength > MAX_CARD_FONT_BYTES) {
            finish(new Error('卡片字体子集大小无效')); return
          }
          finish(null, new Uint8Array(data.bytes))
        }
        worker.onerror = () => finish(new Error('字体子集组件执行失败'))
        worker.onmessageerror = () => finish(new Error('字体子集结果无效'))
        // 只复制正在执行的一份原字节；排队任务不提前复制整字体。
        const copy = bytes.slice()
        worker.postMessage({ bytes: copy.buffer, text }, [copy.buffer])
      } catch (error) { finish(error) }
    } }
    if (signal.aborted) { cancel(); return }
    signal.addEventListener('abort', cancel, { once: true })
    timer = setTimeout(() => finish(new Error('字体子集生成超时')), 5000)
    queue.push(job)
    pump()
  })
}
