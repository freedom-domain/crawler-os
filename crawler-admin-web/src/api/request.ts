import axios, { type InternalAxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import router from '@/router'

declare module 'axios' {
  interface InternalAxiosRequestConfig {
    _retriedWithoutAuth?: boolean
  }
}

const request = axios.create({
  baseURL: '/api',
  timeout: 15000
})

const isPublicSearchPage = () => router.currentRoute.value.path === '/public/search'

const isLoginRequest = (config: InternalAxiosRequestConfig) =>
  config.url?.includes('/user/login') ?? false

const retryPublicRequestAsGuest = (config: InternalAxiosRequestConfig) => {
  if (!isPublicSearchPage() || isLoginRequest(config) || config._retriedWithoutAuth) {
    return null
  }

  useUserStore().logout()
  config._retriedWithoutAuth = true
  config.headers.delete('Authorization')
  return request(config)
}

request.interceptors.request.use((config) => {
  const userStore = useUserStore()
  if (userStore.token) {
    config.headers.Authorization = `Bearer ${userStore.token}`
  }
  return config
})

request.interceptors.response.use(
  (response) => {
    // 后端每次访问重新签发 token（滑动过期），用响应头更新本地 token 刷新过期时间
    const newToken = response.headers['new-access-token']
    if (typeof newToken === 'string' && newToken) {
      useUserStore().updateToken(newToken)
    }
    if (response.config.responseType === 'blob') {
      return response.data
    }
    const res = response.data
    // 后端以 HTTP 200 + body code=401 表示未登录/登录过期，需在此处理跳转
    if (res.code === 401) {
      if (isLoginRequest(response.config)) {
        return Promise.reject(new Error(res.msg || '登录失败'))
      }
      const guestRetry = retryPublicRequestAsGuest(response.config)
      if (guestRetry) {
        return guestRetry
      }
      if (isPublicSearchPage()) {
        return Promise.reject(new Error(res.msg || '登录状态已过期'))
      }
      const userStore = useUserStore()
      userStore.logout()
      if (router.currentRoute.value.path !== '/login') {
        const redirect = router.currentRoute.value.fullPath
        ElMessage.error(res.msg || '登录已过期，请重新登录')
        router.push({ path: '/login', query: { redirect } })
      }
      // 已处理跳转，不再 reject，避免调用方出现未捕获的 promise 错误
      return Promise.resolve(null)
    }
    if (res.code !== 200) {
      ElMessage.error(res.msg || '请求失败')
      return Promise.reject(new Error(res.msg))
    }
    return res
  },
  (error) => {
    if (error.response?.status === 401) {
      const config = error.config as InternalAxiosRequestConfig | undefined
      if (config && isLoginRequest(config)) {
        ElMessage.error(error.response?.data?.msg || '登录失败')
        return Promise.reject(error)
      }
      if (config) {
        const guestRetry = retryPublicRequestAsGuest(config)
        if (guestRetry) {
          return guestRetry
        }
      }
      if (isPublicSearchPage()) {
        return Promise.reject(error)
      }
      const userStore = useUserStore()
      userStore.logout()
      // 避免并发请求同时触发多次跳转，且已在登录页时不再重复跳转
      if (router.currentRoute.value.path !== '/login') {
        const redirect = router.currentRoute.value.fullPath
        ElMessage.error('登录已过期，请重新登录')
        router.push({ path: '/login', query: { redirect } })
      }
      // 已处理跳转，不再 reject，避免调用方出现未捕获的 promise 错误
      return Promise.resolve(null)
    } else {
      ElMessage.error(error.response?.data?.msg || error.message || '网络错误')
    }
    return Promise.reject(error)
  }
)

export default request
