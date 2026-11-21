import type { CurrentUser, Role } from '../types/auth'

const builtInNames: Record<string, string> = {
  SUPER_ADMIN: '超级管理员',
  ADMIN: '管理员',
  USER: '普通用户',
}

export function roleName(user: CurrentUser, code: string) {
  return user.roleNames?.[code] ?? builtInNames[code] ?? code
}

export function permissionLabel(name: string) {
  const separator = ' · '
  const index = name.indexOf(separator)
  return index < 0 ? name : name.slice(index + separator.length)
}

export const viewUnitPricePermission = 'goods:price:view'
export const userManagementPermission = 'users:manage'

/** 判断能否在界面选择服务端返回的角色。实际授权范围由后端校验。 */
export function canAssignRole(actor: CurrentUser | null, role: Role) {
  return !!actor?.permissions.includes(userManagementPermission) && role.code !== 'SUPER_ADMIN'
}

/** 管理界面只对当前列表内可维护的账号展示操作。账号归属以服务端校验为准。 */
export function canManageUser(actor: CurrentUser | null, target: CurrentUser) {
  return !!actor && !target.superAdmin && (actor.superAdmin ||
    (actor.id !== target.id && !target.permissions.includes(userManagementPermission)))
}
