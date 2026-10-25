import { http } from './http'
import type { CurrentUser, Page, Permission, Role } from '../types/auth'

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
  updateRolePermissions: (id: number, permissionIds: number[]) =>
    http.put<Role>(`/admin/roles/${id}/permissions`, { permissionIds }),
}
