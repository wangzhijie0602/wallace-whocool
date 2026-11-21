import { http } from './http'
import type { AccountOwner, CurrentUser, Page, Permission, Role, RoleInput } from '../types/auth'

/** 用户与角色管理 API。可管理的账号和可分配角色以服务端结果为准。 */
export const administrationApi = {
  users: (page: number, query: string, signal?: AbortSignal) =>
    http.get<Page<CurrentUser>>('/admin/users', {
      params: { page, size: 20, query },
      signal,
    }),
  roles: (signal?: AbortSignal) => http.get<Role[]>('/admin/roles', { signal }),
  permissions: () => http.get<Permission[]>('/admin/permissions'),
  eligibleOwners: () => http.get<AccountOwner[]>('/admin/users/eligible-owners'),
  updateUserOwner: (id: number, ownerId: number) =>
    http.put<void>(`/admin/users/${id}/owner`, { ownerId }),
  updateUserRoles: (id: number, roleIds: number[]) =>
    http.put<CurrentUser>(`/admin/users/${id}/roles`, { roleIds }),
  updateUserStatus: (id: number, enabled: boolean) =>
    http.patch<CurrentUser>(`/admin/users/${id}/status`, { enabled }),
  createUser: (user: {
    username: string
    password: string
    roleIds: number[]
  }) => http.post<CurrentUser>('/admin/users', user),
  resetPassword: (id: number, newPassword: string) =>
    http.put<void>(`/admin/users/${id}/password`, { newPassword }),
  deleteUser: (id: number) => http.delete<void>(`/admin/users/${id}`),
  createRole: (role: RoleInput) => http.post<Role>('/admin/roles', role),
  updateRole: (id: number, role: RoleInput) => http.put<Role>(`/admin/roles/${id}`, role),
  deleteRole: (id: number) => http.delete<void>(`/admin/roles/${id}`),
}
