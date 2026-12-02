import axios from 'axios'
import { createAuthSession } from '@/utils/authSession'

/** @type {string} localStorage保存自定义阅读http服务接口的键值 */
export const baseURL_localStorage_key = 'remoteUrl'
const SECOND = 1000

export const authSession = createAuthSession(sessionStorage)

const ajax = axios.create({
  baseURL:
    localStorage.getItem(baseURL_localStorage_key) ||
    import.meta.env.VITE_API ||
    location.origin,
  timeout: 120 * SECOND,
})

ajax.interceptors.request.use(config => {
  const base = String(config.baseURL || ajax.defaults.baseURL || location.origin)
  const url = new URL(config.url || '', base)
  const authorization = authSession.isServiceUrl(url.toString(), base)
    ? config.headers.has('Authorization')
      ? config.headers.get('Authorization')
      : authSession.authorizationHeaders(url.toString(), base).Authorization
    : undefined
  if (authorization) config.headers.set('Authorization', authorization)
  else config.headers.delete('Authorization')
  return config
})

export default ajax
