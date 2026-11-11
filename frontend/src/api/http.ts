import axios from 'axios'

export const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 10000,
  withCredentials: true,
})

http.interceptors.request.use(async (request) => {
  const method = request.method?.toUpperCase() || 'GET'
  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
    // 登录和退出会轮换令牌，因此每次写请求前重新获取，避免复用过期令牌。
    const { data } = await http.get<{ headerName: string; token: string }>(
      '/auth/csrf',
    )
    request.headers.set(data.headerName, data.token)
  }
  return request
})

http.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    if (
      axios.isAxiosError(error) &&
      error.response?.status === 401 &&
      !['/auth/login', '/auth/me'].includes(error.config?.url || '')
    ) {
      // /auth/me 的未登录响应由路由守卫处理，此处再发事件会重复启动同一次导航。
      window.dispatchEvent(new Event('auth:expired'))
    }
    if (axios.isAxiosError(error) && error.response?.status === 403 && error.response.data?.code === 'FORBIDDEN') {
      window.dispatchEvent(new Event('auth:forbidden'))
    }
    return Promise.reject(error)
  },
)
