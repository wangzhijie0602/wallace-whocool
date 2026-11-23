export interface AccountOwner {
  id: number
  username: string
}

export interface CurrentUser extends AccountOwner {
  enabled: boolean
  createdAt: string
  roles: string[]
  roleNames?: Record<string, string>
  permissions: string[]
  permissionNames?: Record<string, string>
  directPermissions: string[]
  superAdmin: boolean
  owner?: AccountOwner
}

export interface Permission {
  id: number
  code: string
  name: string
}

export interface Role {
  id: number
  code: string
  name: string
  permissions: Permission[]
  assignableRoleIds: number[]
  protectedRole: boolean
  memberCount: number
  membersWithoutOtherManagementRoles: number
  delegatingRoleIds: number[]
}

export interface RoleInput {
  name: string
  permissionIds: number[]
  assignableRoleIds: number[]
}

export interface Page<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export interface LoginCredentials {
  account: string
  password: string
  /** 登录成功后在当前浏览器保留会话 30 天，默认关闭。 */
  rememberMe?: boolean
}
