import { http } from './http'
import type { CurrentUser, LoginCredentials } from '../types/auth'

export const authApi = {
  me: () => http.get<CurrentUser>('/auth/me'),
  login: (credentials: LoginCredentials) =>
    http.post<CurrentUser>('/auth/login', credentials),
  logout: () => http.post<void>('/auth/logout'),
  updateProfile: (profile: {
    email: string
    displayName: string
    currentPassword: string
    username?: string
  }) => http.put<void>('/account/profile', profile),
  changePassword: (password: {
    currentPassword: string
    newPassword: string
  }) => http.put<void>('/account/password', password),
}
