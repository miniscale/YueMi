import { authSession } from './axios'
import { useConnectionStore } from '@/store/connectionStore'

/** Surface fetch failures without retrying a potentially mutating request. */
export function reportServiceFailure(message = '请求失败，请检查阅读服务连接后重试') {
  const connection = useConnectionStore()
  connection.setConnectType('danger')
  connection.setConnectStatus(message)
}

export function requireAuthentication() {
  const connection = useConnectionStore()
  connection.authRequired = true
  connection.authSettingsVisible = true
  connection.setConnectType('danger')
  connection.setConnectStatus('认证失败，请检查连接与令牌')
}

export async function serviceFetch(url: string, base: string, init: RequestInit = {}) {
  if (!authSession.isServiceUrl(url, base)) throw new Error('请求不属于当前阅读服务')
  const headers = new Headers(init.headers)
  const authorization = authSession.authorizationHeaders(url, base).Authorization
  if (authorization) headers.set('Authorization', authorization)
  else headers.delete('Authorization')
  let response: Response
  try {
    response = await fetch(url, { ...init, headers, redirect: 'error' })
  } catch (error) {
    if ((error as { name?: string })?.name !== 'AbortError') {
      reportServiceFailure()
    }
    throw error
  }
  if (response.status === 401) {
    requireAuthentication()
    throw new Error('认证失败，请在连接与令牌中填写当前服务的令牌')
  }
  return response
}
