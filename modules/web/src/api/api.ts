/** https://github.com/gedoor/legado/tree/master/app/src/main/java/io/legado/app/api */
/** https://github.com/gedoor/legado/tree/master/app/src/main/java/io/legado/app/web */

import type { webReadConfig } from '@/web'
import ajax, { authSession } from './axios'
import { reportServiceFailure, serviceFetch } from './auth'
import type {
  BaseBook,
  Book,
  BookChapter,
  BookProgress,
  SeachBook,
} from '@/book'
import type { Source } from '@/source'

export type LeagdoApiResponse<T> = {
  isSuccess: boolean
  errorMsg: string
  data: T
}

export let legado_http_entry_point = ''
export let legado_webSocket_entry_point = ''

let wsOnError: typeof WebSocket.prototype.onerror = () => {}
let wsOnMessage: typeof WebSocket.prototype.onmessage = () => {}
export const setWebsocketOnMessage = (callback: typeof wsOnMessage) =>
  (wsOnMessage = callback)
export const setWebsocketOnError = (callback: typeof wsOnError) => {
  //WebSocket.prototype.onerror = callback
  wsOnError = callback
}

export const setApiEntryPoint = (
  http_entry_point: string,
  webSocket_entry_point: string,
) => {
  legado_http_entry_point = authSession.normalizeServiceUrl(http_entry_point)
  legado_webSocket_entry_point = new URL(webSocket_entry_point).toString()
  ajax.defaults.baseURL = legado_http_entry_point
}

// 书架API
// Http
const getReadConfig = async (
  http_url = legado_http_entry_point,
  token?: string,
) => {
  const { data } = await ajax.get<LeagdoApiResponse<string>>('getReadConfig', {
    baseURL: http_url.toString(),
    timeout: 3000,
    // 仅为本次校验请求指定候选令牌，不修改进行中请求使用的认证会话。
    ...(token !== undefined
      ? { headers: { Authorization: token ? `Bearer ${token}` : '' } }
      : {}),
  })
  if (data?.isSuccess === true) {
    try {
      if (typeof data.data !== 'string') throw new Error()
      const config: unknown = JSON.parse(data.data)
      if (!config || typeof config !== 'object' || Array.isArray(config))
        throw new Error()
      return config as webReadConfig
    } catch {
      throw new Error('阅读配置格式无效')
    }
  }
  // 只有服务端明确返回“没有配置”时，才允许使用默认阅读配置。
  if (data?.isSuccess === false && data.errorMsg === '没有配置')
    return undefined
  throw new Error(data?.errorMsg || '阅读配置读取失败')
}
const saveReadConfig = (config: webReadConfig) =>
  ajax.post<LeagdoApiResponse<string>>('saveReadConfig', config)

/** @deprecated: 改用 `API.saveBookProgressWithBeacon`，以便在页面关闭时尝试继续发送进度。 */
const saveBookProgress = (bookProgress: BookProgress) =>
  ajax.post('saveBookProgress', bookProgress)

/** 使用携带认证头的 keepalive 请求发送进度，提高页面关闭时的发送成功率。 */
const saveBookProgressWithBeacon = (bookProgress: BookProgress) => {
  if (!bookProgress) return
  const url = new URL('saveBookProgress', legado_http_entry_point).toString()
  // sendBeacon 无法附加 Authorization，改用 keepalive fetch 携带当前会话的认证头。
  return serviceFetch(url, legado_http_entry_point, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(bookProgress),
    keepalive: true,
  })
    .then(async response => {
      if (!response.ok) {
        reportServiceFailure('阅读进度保存失败，请稍后重试')
        return
      }
      try {
        const payload = await response.clone().json()
        if (payload?.isSuccess === false) {
          reportServiceFailure('阅读进度保存失败，请稍后重试')
        }
      } catch {
        // 页面关闭时响应读取可能中断；响应体无法解析为 JSON 时也忽略该异常。
      }
    })
    .catch(() => undefined)
}

export type BookshelfGroup = {
  groupId: string
  groupName: string
  order: number
  bookUrls: string[]
}
const getBookShelf = () => ajax.get<LeagdoApiResponse<Book[]>>('getBookshelf')
const getBookShelfGroups = () =>
  ajax.get<LeagdoApiResponse<BookshelfGroup[]>>('getBookshelfGroups')

const getChapterList = (/** @type {string} */ bookUrl: string) =>
  ajax.get<LeagdoApiResponse<BookChapter[]>>(
    'getChapterList?url=' + encodeURIComponent(bookUrl),
  )

const getBookContent = (
  /** @type {string} */ bookUrl: string,
  /** @type {number} */ chapterIndex: number,
  includeTitle = false,
) =>
  ajax.get<LeagdoApiResponse<string>>(
    'getBookContent?url=' +
      encodeURIComponent(bookUrl) +
      '&index=' +
      chapterIndex +
      (includeTitle ? '&includeTitle=true' : ''),
  )

const getParagraphReviews = (request: {
  bookUrl: string
  chapterIndex: number
  paragraphId: string
  page: number
  filter: string
  rootId?: string
  sessionId?: string
}) =>
  ajax.post<
    LeagdoApiResponse<import('@/types/paragraphReview').ParagraphReviewResult>
  >('getParagraphReviews', request)

// webSocket
const search = (
  searchKey: string,
  onReceive: (data: SeachBook[]) => void,
  onFinish: () => void,
) => {
  const socketUrl = authSession.withWebSocketToken(
    new URL('searchBook', legado_webSocket_entry_point).toString(),
    legado_http_entry_point,
  )
  const socket = new WebSocket(socketUrl)
  socket.onerror = wsOnError

  socket.onopen = () => {
    socket.send(JSON.stringify({ key: searchKey }))
  }
  socket.onmessage = event => {
    try {
      onReceive(JSON.parse(event.data))
      wsOnMessage?.call(socket, event)
    } catch {
      onFinish()
    }
  }

  socket.onclose = () => {
    onFinish()
  }
  return socket
}

const saveBook = (book: BaseBook) =>
  ajax.post<LeagdoApiResponse<string>>('saveBook', book)
const deleteBook = (book: BaseBook) =>
  ajax.post<LeagdoApiResponse<string>>('deleteBook', book)

const isBookSource = /bookSource/i.test(location.href)

// 源编辑API
// Http
const getSources = () =>
  isBookSource ? ajax.get('getBookSources') : ajax.get('getRssSources')

const saveSource = (data: Source) =>
  isBookSource
    ? ajax.post<LeagdoApiResponse<string>>('saveBookSource', data)
    : ajax.post<LeagdoApiResponse<string>>('saveRssSource', data)

const saveSources = (data: Source[]) =>
  isBookSource
    ? ajax.post<LeagdoApiResponse<Source[]>>('saveBookSources', data)
    : ajax.post<LeagdoApiResponse<Source[]>>('saveRssSources', data)

const deleteSource = (data: Source[]) =>
  isBookSource
    ? ajax.post<LeagdoApiResponse<string>>('deleteBookSources', data)
    : ajax.post<LeagdoApiResponse<string>>('deleteRssSources', data)

// webSocket
const debug = (
  /** @type {string} */ sourceUrl: string,
  /** @type {string} */ searchKey: string,
  /** @type {(data: string) => void} */ onReceive: (data: string) => void,
  /** @type {() => void} */ onFinish: () => void,
  onClosed: () => void = () => {},
) => {
  const url = new URL(
    `${isBookSource ? 'bookSource' : 'rssSource'}Debug`,
    legado_webSocket_entry_point,
  )

  const socket = new WebSocket(
    authSession.withWebSocketToken(url.toString(), legado_http_entry_point),
  )
  let finished = false
  let closed = false
  const finish = () => {
    if (finished) return
    finished = true
    onFinish()
  }
  socket.onerror = event => {
    if (finished) return
    try {
      wsOnError?.call(socket, event)
    } finally {
      try {
        finish()
      } finally {
        if (socket.readyState < WebSocket.CLOSING) socket.close()
      }
    }
  }
  socket.onopen = () => {
    if (finished || socket.readyState !== WebSocket.OPEN) return
    socket.send(JSON.stringify({ tag: sourceUrl, key: searchKey }))
  }
  socket.onmessage = event => {
    if (finished || socket.readyState !== WebSocket.OPEN) return
    onReceive(event.data)
    wsOnMessage?.call(socket, event)
  }

  socket.onclose = () => {
    if (closed) return
    closed = true
    try {
      finish()
    } finally {
      onClosed()
    }
  }
  return socket
}

/**
 * 保留 data/blob 封面地址，其余地址经阅读服务代理或复用服务地址后附加认证令牌。
 * @param {string} coverUrl
 */
const getProxyCoverUrl = (coverUrl: string) => {
  if (/^(?:data|blob):/i.test(coverUrl)) return coverUrl
  const url =
    /^https?:\/\//i.test(coverUrl) &&
    authSession.isServiceUrl(coverUrl, legado_http_entry_point)
      ? coverUrl
      : new URL(
          'cover?path=' + encodeURIComponent(coverUrl),
          legado_http_entry_point,
        ).toString()
  return authSession.withHttpToken(url, legado_http_entry_point)
}
/**
 * 保留 data/blob 图片地址，其余地址经阅读服务代理或复用服务地址后附加认证令牌。
 * @param {string} bookUrl
 * @param {string} src
 * @param {number|`${number}`} width
 */
const getProxyImageUrl = (
  bookUrl: string,
  src: string,
  width: number | `${number}`,
) => {
  if (/^(?:data|blob):/i.test(src)) return src
  const url =
    /^https?:\/\//i.test(src) &&
    authSession.isServiceUrl(src, legado_http_entry_point)
      ? src
      : new URL(
          'image?path=' +
            encodeURIComponent(src) +
            '&url=' +
            encodeURIComponent(bookUrl) +
            '&width=' +
            width,
          legado_http_entry_point,
        ).toString()
  return authSession.withHttpToken(url, legado_http_entry_point)
}

// 备份API
export interface BackupItemInfo {
  fileName: string
  displayName: string
  description: string
  count: number
  size: number
}

export interface BackupOverview {
  fileName: string
  totalSize: number
  createTime: number
  items: BackupItemInfo[]
}

const getBackupPreview = () =>
  ajax.get<LeagdoApiResponse<BackupOverview>>('backupPreview')

const getBackupUrl = () => new URL('backup', legado_http_entry_point).toString()
const downloadBackup = () => {
  const url = new URL('backup', legado_http_entry_point).toString()
  return serviceFetch(url, legado_http_entry_point)
}

export default {
  getReadConfig,
  saveReadConfig,
  saveBookProgress,
  saveBookProgressWithBeacon,
  getBookShelf,
  getBookShelfGroups,
  getChapterList,
  getBookContent,
  getParagraphReviews,
  search,
  saveBook,
  deleteBook,

  getSources,
  saveSources,
  saveSource,
  deleteSource,
  debug,

  getProxyCoverUrl,
  getProxyImageUrl,

  getBackupPreview,
  getBackupUrl,
  downloadBackup,
}
