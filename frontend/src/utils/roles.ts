import type { CurrentUser, Role } from '../types/auth'

const builtInNames: Record<string, string> = {
  SUPER_ADMIN: '超级管理员',
  ADMIN: '管理员',
  USER: '普通用户',
}

export function roleName(user: CurrentUser, code: string) {
  return user.roleNames?.[code] ?? builtInNames[code] ?? code
}

export function canAssignRole(actor: CurrentUser | null, role: Role) {
  if (!actor || role.code === 'SUPER_ADMIN') return false
  return actor.superAdmin ||
    role.permissions.every(permission => actor.permissions.includes(permission.code))
}

export function canManageUser(actor: CurrentUser | null, target: CurrentUser) {
  if (!actor?.permissions.includes('users:write') || target.superAdmin || target.roles.includes('SUPER_ADMIN'))
    return false
  if (actor.superAdmin) return true
  return target.permissions.every(code => actor.permissions.includes(code))
}
