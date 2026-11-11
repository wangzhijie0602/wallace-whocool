import { http } from './http'
import type { CurrentUser, Page, Permission, Role, RoleInput } from '../types/auth'

export const administrationApi = {
  users: (page: number, query: string) =>
    http.get<Page<CurrentUser>>('/admin/users', {
      params: { page, size: 20, query },
    }),
  roles: () => http.get<Role[]>('/admin/roles'),
  permissions: () => http.get<Permission[]>('/admin/permissions'),
  updateUserRoles: (id: number, roleIds: number[]) =>
    http.put<CurrentUser>(`/admin/users/${id}/roles`, { roleIds }),
  updateUserStatus: (id: number, enabled: boolean) =>
    http.patch<CurrentUser>(`/admin/users/${id}/status`, { enabled }),
  createUser: (user: {
    email: string
    displayName: string
    password: string
    roleIds: number[]
  }) => http.post<CurrentUser>('/admin/users', user),
  resetPassword: (id: number, newPassword: string) =>
    http.put<void>(`/admin/users/${id}/password`, { newPassword }),
  deleteUser: (id: number) => http.delete<void>(`/admin/users/${id}`),
  updateUserPermissions: (id: number, permissionIds: number[]) =>
    http.put<CurrentUser>(`/admin/users/${id}/permissions`, { permissionIds }),
  createRole: (role: RoleInput) => http.post<Role>('/admin/roles', role),
  updateRole: (id: number, role: RoleInput) => http.put<Role>(`/admin/roles/${id}`, role),
  deleteRole: (id: number) => http.delete<void>(`/admin/roles/${id}`),
}
