export interface CurrentUser {
  id: number
  username: string
  email: string | null
  displayName: string
  enabled: boolean
  createdAt: string
  roles: string[]
  roleNames?: Record<string, string>
  permissions: string[]
  directPermissions: string[]
  superAdmin: boolean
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
}

export interface RoleInput {
  name: string
  permissionIds: number[]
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
}
