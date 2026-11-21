import { http } from './http'
import type { CurrentUser, LoginCredentials } from '../types/auth'

/** 同源会话 API。写入由 HTTP 客户端获取 CSRF 凭证，修改资料或密码会撤销原会话。 */
export const authApi = {
  me: () => http.get<CurrentUser>('/auth/me'),
  login: (credentials: LoginCredentials) =>
    http.post<CurrentUser>('/auth/login', credentials),
  logout: () => http.post<void>('/auth/logout'),
  updateProfile: (profile: {
    username: string
    currentPassword: string
  }) => http.put<void>('/account/profile', profile),
  changePassword: (password: {
    currentPassword: string
    newPassword: string
  }) => http.put<void>('/account/password', password),
}
