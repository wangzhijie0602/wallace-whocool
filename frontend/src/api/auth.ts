import { http } from './http'
import type { CurrentUser, LoginCredentials, Registration } from '../types/auth'

export const authApi = {
  me: () => http.get<CurrentUser>('/auth/me'),
  login: (credentials: LoginCredentials) =>
    http.post<CurrentUser>('/auth/login', credentials),
  register: (registration: Registration) =>
    http.post<CurrentUser>('/auth/register', registration),
  logout: () => http.post<void>('/auth/logout'),
}
