import axios from 'axios'

/** 同源 API 客户端。写请求共享其取消信号与前置 CSRF 请求。 */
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
      { signal: request.signal },
    )
    request.headers.set(data.headerName, data.token)
  }
  return request
})

http.interceptors.response.use(
  (response) => response,
  async (error: unknown) => {
    if (!axios.isAxiosError<{ code?: unknown }>(error)) return Promise.reject(error)

    // 流式接口在建立连接前仍返回普通 JSON 错误，先解析才能复用撤权刷新与错误提示。
    if (error.response && error.config?.responseType === 'stream' && error.response.data instanceof ReadableStream) {
      error.response.data = await new Response(error.response.data).json().catch(() => ({}))
    }
    const status = error.response?.status
    const requestUrl = error.config?.url ?? ''
    if (status === 401 && !['/auth/login', '/auth/me'].includes(requestUrl)) {
      // 登录失败和会话检查由各自的调用方处理，避免重复跳转。
      window.dispatchEvent(new Event('auth:expired'))
    } else if (status === 403 && error.response?.data?.code === 'FORBIDDEN') {
      window.dispatchEvent(new Event('auth:forbidden'))
    }
    return Promise.reject(error)
  },
)
