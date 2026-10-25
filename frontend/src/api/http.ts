import axios from 'axios'

export const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 10000,
  withCredentials: true,
})

http.interceptors.request.use(async (request) => {
  const method = request.method?.toUpperCase() || 'GET'
  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
    // Login and logout rotate the token. Fetch a current token instead of caching a stale one.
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
      // /auth/me is handled by the route guard; emitting here would restart its own navigation.
      window.dispatchEvent(new Event('auth:expired'))
    }
    return Promise.reject(error)
  },
)
