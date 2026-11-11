import { expect, test, type Page } from '@playwright/test'
import { accountAction } from './helpers/account-menu'
import { navigateFromHeader, navigationGroup, openNavigationMenu } from './helpers/main-navigation'

const permissions = ['users:read', 'users:write', 'roles:read', 'roles:write']
const admin = {
  id: 1,
  username: 'admin',
  email: null,
  displayName: '测试管理员',
  enabled: true,
  createdAt: '2026-10-25T00:00:00Z',
  roles: ['ADMIN'],
  permissions,
}
const availablePermissions = permissions.map((code, index) => ({
  id: index + 1,
  code,
  name: code,
}))
const roles = [
  { id: 1, code: 'ADMIN', name: '管理员', permissions: availablePermissions },
  { id: 2, code: 'USER', name: '普通用户', permissions: [] },
]

function deferred() {
  let resolve!: () => void
  const promise = new Promise<void>((complete) => {
    resolve = complete
  })
  return { promise, resolve }
}

async function mockAdministration(page: Page) {
  await page.route(/^https?:\/\/[^/]+\/api\//, async (route) => {
    const path = new URL(route.request().url()).pathname
    const responses: Record<string, unknown> = {
      '/api/manyibao-accounts': { items: [], total: 0 },
      '/api/admin/users': { items: [admin], total: 1, page: 1, size: 20 },
      '/api/admin/roles': roles,
      '/api/admin/permissions': availablePermissions,
      '/api/auth/csrf': {
        headerName: 'X-CSRF-TOKEN',
        token: 'test-csrf-token',
      },
    }
    if (path === '/api/auth/logout') {
      await route.fulfill({ status: 204 })
      return
    }
    if (path in responses) {
      await route.fulfill({ json: responses[path] })
      return
    }
    await route.fulfill({
      status: 404,
      json: { code: 'NOT_FOUND', message: '测试接口不存在' },
    })
  })
}

test.beforeEach(async ({ page }) => {
  await mockAdministration(page)
})

test('角色列表可新建、编辑并删除角色，权限按菜单分组', async ({ page }) => {
  const options = [
    { id: 20, code: 'inventory:access', name: '店铺运营 · 盘点' },
    { id: 21, code: 'roles:create', name: '创建角色' },
    { id: 22, code: 'roles:delete', name: '删除角色' },
  ]
  const current = { ...admin, permissions: [...permissions, ...options.map(option => option.code)] }
  let custom: (typeof roles)[number] | null = null
  const changes: { name: string; permissionIds: number[] }[] = []
  await page.route('**/api/auth/me', route => route.fulfill({ json: current }))
  await page.route('**/api/admin/permissions', route =>
    route.fulfill({ json: [...availablePermissions, ...options] }))
  await page.route(/\/api\/admin\/roles(?:\/3)?$/, async route => {
    const method = route.request().method()
    if (method === 'GET') return route.fulfill({ json: custom ? [...roles, custom] : roles })
    if (method === 'DELETE') {
      custom = null
      return route.fulfill({ status: 204 })
    }
    const payload = route.request().postDataJSON()
    changes.push(payload)
    custom = { id: 3, code: 'CUSTOM_STOCK', name: payload.name,
      permissions: options.filter(option => payload.permissionIds.includes(option.id)) }
    return route.fulfill({ status: method === 'POST' ? 201 : 200, json: custom })
  })
  await page.goto('/roles')
  const table = page.getByRole('table', { name: '角色列表' })
  for (const roleName of ['管理员', '普通用户']) {
    const row = table.getByRole('row').filter({ has: page.getByRole('cell', { name: roleName, exact: true }) })
    await expect(row.getByRole('button', { name: '删除', exact: true })).toBeVisible()
  }
  await page.getByRole('button', { name: '新建角色' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('角色名称').fill('盘点员')
  await dialog.getByRole('group', { name: '店铺运营' }).getByRole('checkbox', { name: '盘点' }).check()
  await dialog.getByRole('button', { name: '保存角色' }).click()
  const row = table.getByRole('row').filter({ hasText: '盘点员' })
  await expect(row).toContainText('店铺运营 · 盘点')
  await row.getByRole('button', { name: '编辑' }).click()
  await dialog.getByLabel('角色名称').fill('值班主管')
  await dialog.getByRole('group', { name: '网站管理' }).getByRole('checkbox', { name: '创建角色' }).check()
  await dialog.getByRole('button', { name: '保存角色' }).click()
  const updated = table.getByRole('row').filter({ hasText: '值班主管' })
  await expect(updated).toContainText('创建角色')
  await updated.getByRole('button', { name: '删除' }).click()
  await page.getByRole('button', { name: '确认删除' }).click()
  await expect(updated).toHaveCount(0)
  expect(changes).toEqual([
    { name: '盘点员', permissionIds: [20] },
    { name: '值班主管', permissionIds: [20, 21] },
  ])
})

test('只显示有权限的业务入口，直接访问未授权的详情会回到首页', async ({ page }) => {
  await page.route('**/api/auth/me', route => route.fulfill({
    json: { ...admin, roles: ['USER'], permissions: ['inventory:access'] },
  }))
  await page.goto('/work-hours/fd8f5772-5859-4b78-b969-2dd05a294966')
  await expect(page).toHaveURL('/')
  await expect(page.getByText('你没有访问「工时」的权限，已返回首页。')).toBeVisible()
  await expect(page.getByRole('heading', { name: '盘点与台账' })).toBeVisible()
  await expect(page.getByRole('heading', { name: '工时计算' })).toHaveCount(0)
  await expect(navigationGroup(page, '日常运营')).toHaveCount(0)
  await expect(navigationGroup(page, '网站管理')).toHaveCount(0)
  const operations = await openNavigationMenu(page, '店铺运营')
  await expect(operations.getByRole('menuitem')).toHaveText(['盘点'])
})

test('会话查询缓慢时仍能切换两个管理页面，并合并重复查询', async ({ page }) => {
  const pending = deferred()
  let queries = 0
  await page.route('**/api/auth/me', async (route) => {
    queries += 1
    if (queries > 1) await pending.promise
    await route.fulfill({ json: admin })
  })
  try {
    await page.goto('/')
    await expect(
      page.getByRole('heading', { name: '你好，测试管理员。' }),
    ).toBeVisible()
    const administration = await openNavigationMenu(page, '网站管理')
    await expect(administration.getByRole('menuitem')).toHaveText(['用户管理', '权限管理'])
    await administration.getByRole('menuitem', { name: '用户管理', exact: true }).press('Enter')
    await expect(page).toHaveURL('/users', { timeout: 1500 })
    await expect(
      page.getByRole('heading', { name: '用户管理', exact: true }),
    ).toBeVisible()
    await navigateFromHeader(page, '网站管理', '权限管理')
    await expect(page).toHaveURL('/roles', { timeout: 1500 })
    await expect(
      page.getByRole('heading', { name: '权限管理', exact: true }),
    ).toBeVisible()
    await expect.poll(() => queries).toBe(2)
  } finally {
    pending.resolve()
  }
})

test('后台会话查询失败时保留已登录页面并显示可恢复错误', async ({ page }) => {
  let queries = 0
  await page.route('**/api/auth/me', async (route) => {
    queries += 1
    if (queries === 1) await route.fulfill({ json: admin })
    else
      await route.fulfill({
        status: 503,
        json: { message: '服务暂时不可用，请稍后重试' },
      })
  })
  await page.goto('/')
  await navigateFromHeader(page, '网站管理', '用户管理')
  await expect(page).toHaveURL('/users')
  await expect(page.getByRole('alert')).toContainText('服务暂时不可用')
  await navigateFromHeader(page, '网站管理', '权限管理')
  await expect(page).toHaveURL('/roles')
})

test('权限撤销后移除管理菜单并离开不再允许访问的页面', async ({ page }) => {
  let queries = 0
  await page.route('**/api/auth/me', async (route) => {
    queries += 1
    await route.fulfill({
      json:
        queries === 1 ? admin : { ...admin, roles: ['USER'], permissions: [] },
    })
  })
  await page.goto('/')
  await navigateFromHeader(page, '网站管理', '用户管理')
  await expect(page).toHaveURL('/')
  await expect(navigationGroup(page, '网站管理')).toHaveCount(0)
})

test('后台确认会话过期后进入登录页且不产生循环跳转', async ({ page }) => {
  let queries = 0
  await page.route('**/api/auth/me', async (route) => {
    queries += 1
    if (queries === 1) await route.fulfill({ json: admin })
    else
      await route.fulfill({
        status: 401,
        json: { code: 'UNAUTHENTICATED', message: '请先登录' },
      })
  })
  await page.goto('/')
  await navigateFromHeader(page, '网站管理', '权限管理')
  await expect(page).toHaveURL('/login')
  await expect(page.getByRole('heading', { name: '欢迎回来' })).toBeVisible()
  expect(queries).toBe(2)
})

test('未登录时直接访问管理地址仍会要求登录', async ({ page }) => {
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({
      status: 401,
      json: { code: 'UNAUTHENTICATED', message: '请先登录' },
    }),
  )
  await page.goto('/users')
  await expect(page).toHaveURL('/login')
  await expect(page.getByRole('navigation')).toHaveCount(0)
})

test('退出后的迟到会话响应不能恢复旧登录状态', async ({ page }) => {
  const pending = deferred()
  let queries = 0
  let delayedResponseCompleted = false
  await page.route('**/api/auth/me', async (route) => {
    queries += 1
    if (queries > 1) await pending.promise
    await route.fulfill({ json: admin })
    if (queries > 1) delayedResponseCompleted = true
  })
  try {
    await page.goto('/')
    await navigateFromHeader(page, '网站管理', '用户管理')
    await expect(page).toHaveURL('/users', { timeout: 1500 })
    await expect.poll(() => queries).toBe(2)
    await accountAction(page, '退出登录')
    await expect(page).toHaveURL('/login')
    pending.resolve()
    await expect.poll(() => delayedResponseCompleted).toBe(true)
    await expect(page.getByRole('heading', { name: '欢迎回来' })).toBeVisible()
    await expect(page.getByRole('navigation')).toHaveCount(0)
    await expect(page.getByRole('link', { name: '立即注册' })).toHaveCount(0)
    expect(queries).toBe(2)
  } finally {
    pending.resolve()
  }
})

test('公开注册关闭，旧注册地址回到登录且不发起注册请求', async ({ page }) => {
  let registrationRequests = 0
  await page.route('**/api/auth/me', route => route.fulfill({
    status: 401,
    json: { code: 'UNAUTHENTICATED', message: '请先登录' },
  }))
  page.on('request', request => {
    if (new URL(request.url()).pathname === '/api/auth/register') registrationRequests++
  })
  await page.goto('/login?registered=1')
  await expect(page.getByRole('link', { name: '立即注册' })).toHaveCount(0)
  await expect(page.getByText('注册成功，请使用新账号登录。')).toHaveCount(0)
  await expect(page.getByText('账号由管理员创建，如需使用请联系管理员。')).toBeVisible()
  await page.goto('/register')
  await expect(page).toHaveURL('/login')
  await expect(page.getByRole('heading', { name: '欢迎回来' })).toBeVisible()
  await expect(page.getByRole('button', { name: '创建账号', exact: true })).toHaveCount(0)
  expect(registrationRequests).toBe(0)
  await page.screenshot({ path: '../tmp/registration-disabled-login.png', fullPage: true, animations: 'disabled' })
})
