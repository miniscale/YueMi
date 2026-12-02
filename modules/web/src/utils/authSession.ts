type SessionStorage = Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>

/** Normalize a service boundary, never accepting credentials or URL-carried tokens. */
export function normalizeServiceUrl(value: string) {
  const url = new URL(value)
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.search || url.hash) {
    throw new Error('服务地址只能包含 HTTP(S) 主机、端口和路径')
  }
  url.pathname = url.pathname.replace(/\/+$/, '') + '/'
  return url.toString()
}

/** Tokens are scoped to both origin and base path and live only in this tab's session. */
export function createAuthSession(storage: SessionStorage) {
  const key = (base: string) => 'legado.web.auth:' + normalizeServiceUrl(base)
  const documentTokens = new Map<string, string>()
  const getToken = (base: string): string => {
    try { return documentTokens.get(key(base)) ?? storage.getItem(key(base)) ?? '' } catch { return '' }
  }
  const isServiceUrl = (value: string, base: string): boolean => {
    try {
      const service = new URL(normalizeServiceUrl(base))
      const url = new URL(value, service)
      return !url.username && !url.password && url.origin === service.origin &&
        (url.pathname === service.pathname.slice(0, -1) || url.pathname.startsWith(service.pathname))
    } catch { return false }
  }
  const authorizationHeaders = (value: string, base: string): Record<string, string> => {
    const token = isServiceUrl(value, base) ? getToken(base) : ''
    return token ? { Authorization: `Bearer ${token}` } : {}
  }
  const withHttpToken = (value: string, base: string): string => {
    if (!isServiceUrl(value, base)) return value
    const url = new URL(value, normalizeServiceUrl(base))
    url.searchParams.delete('token')
    const token = getToken(base)
    if (token) url.searchParams.set('token', token)
    return url.toString()
  }
  return {
    normalizeServiceUrl,
    getToken,
    setToken(base: string, token: string) {
      if (token) storage.setItem(key(base), token)
      else storage.removeItem(key(base))
      documentTokens.delete(key(base))
    },
    /** Persist for the next document; unload requests must keep the old credentials. */
    persistToken(base: string, token: string) {
      const tokenKey = key(base)
      const previous = getToken(base)
      const persisted = storage.getItem(tokenKey)
      const pinned = documentTokens.get(tokenKey)
      const rollback = () => {
        let restored = false
        try {
          if (storage.getItem(tokenKey) !== persisted) {
            if (persisted === null) storage.removeItem(tokenKey)
            else storage.setItem(tokenKey, persisted)
          }
          restored = true
        } finally {
          if (pinned === undefined && restored) documentTokens.delete(tokenKey)
          else documentTokens.set(tokenKey, pinned ?? previous)
        }
      }
      if (token) storage.setItem(tokenKey, token)
      else storage.removeItem(tokenKey)
      documentTokens.set(tokenKey, previous)
      return rollback
    },
    clearToken(base: string) {
      storage.removeItem(key(base))
      documentTokens.delete(key(base))
    },
    isServiceUrl,
    authorizationHeaders,
    withHttpToken,
    withWebSocketToken(value: string, base: string): string {
      const service = new URL(normalizeServiceUrl(base))
      const socket = new URL(value)
      const expectedPort = String(Number(service.port || (service.protocol === 'https:' ? 443 : 80)) + 1)
      if (socket.protocol !== (service.protocol === 'https:' ? 'wss:' : 'ws:') ||
          socket.hostname !== service.hostname || socket.port !== expectedPort || socket.username || socket.password ||
          !socket.pathname.startsWith(service.pathname)) return value
      socket.searchParams.delete('token')
      const token = getToken(base)
      if (token) socket.searchParams.set('token', token)
      return socket.toString()
    },
  }
}
