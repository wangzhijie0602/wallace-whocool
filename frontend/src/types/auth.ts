export interface CurrentUser {
  id: number
  username: string
  email: string | null
  displayName: string
  enabled: boolean
  createdAt: string
  roles: string[]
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

export interface Registration {
  email: string
  password: string
  displayName: string
}
