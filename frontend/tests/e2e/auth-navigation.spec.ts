import { expect, test, type Page } from '@playwright/test'
import { accountAction } from './helpers/account-menu'
import { navigateFromHeader, navigationGroup, openNavigationMenu } from './helpers/main-navigation'

const permissions = ['users:manage']
const admin = {
  id: 1,
  username: 'admin',
  enabled: true,
  createdAt: '2026-10-25T00:00:00Z',
  roles: ['SUPER_ADMIN'],
  superAdmin: true,
  permissions,
}
const availablePermissions = permissions.map((code, index) => ({
  id: index + 1,
  code,
  name: code,
}))
const roles = [
  { id: 1, code: 'ADMIN', name: '管理员', permissions: availablePermissions, protectedRole: true },
  { id: 2, code: 'USER', name: '普通用户', permissions: [], protectedRole: false },
  { id: 4, code: 'STOCK', name: '库存专员', permissions: [], protectedRole: false },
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

test('登录页默认关闭 30 天免登录，勾选后随登录请求提交', async ({ page }) => {
  await page.route('**/api/auth/me', route => route.fulfill({ status: 401 }))
  await page.route('**/api/auth/login', route => route.fulfill({ json: admin }))
  await page.goto('/login')

  const rememberMe = page.getByRole('checkbox', { name: '30 天免登录' })
  await expect(rememberMe).not.toBeChecked()
  await rememberMe.check()
  await page.getByLabel('用户名', { exact: true }).fill('admin')
  await page.getByLabel('密码', { exact: true }).fill('test-password')
  const submitted = page.waitForRequest('**/api/auth/login')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  const login = await submitted
  expect(login.postDataJSON()).toMatchObject({ account: 'admin', rememberMe: true })
})

test('角色列表可新建、编辑并删除角色，权限按菜单分组', async ({ page }) => {
  const options = [
    { id: 20, code: 'inventory:access', name: '店铺运营 · 盘点' },
    { id: 1, code: 'users:manage', name: '网站管理 · 用户管理' },
    { id: 22, code: 'catalog:manage', name: '网站管理 · 货物资料' },
    { id: 23, code: 'sales:access', name: '店铺运营 · 销售' },
    { id: 24, code: 'schedules:access', name: '日常运营 · 排班' },
  ]
  const configuredRoles = [
    ...roles.map(role => role.code === 'ADMIN' ? { ...role, permissions: options.slice(0, 4) } : role),
    { id: 5, code: 'SUPER_ADMIN', name: '超级管理员', permissions: options, protectedRole: true },
  ]
  const current = { ...admin, permissions: options.map(option => option.code) }
  let custom: ((typeof roles)[number] & { assignableRoleIds: number[] }) | null = null
  const changes: { name: string; permissionIds: number[]; assignableRoleIds: number[] }[] = []
  await page.route('**/api/auth/me', route => route.fulfill({ json: current }))
  await page.route('**/api/admin/permissions', route =>
    route.fulfill({ json: options }))
  await page.route(/\/api\/admin\/roles(?:\/3)?$/, async route => {
    const method = route.request().method()
    if (method === 'GET') return route.fulfill({ json: custom ? [...configuredRoles, custom] : configuredRoles })
    if (method === 'DELETE') {
      custom = null
      return route.fulfill({ status: 204 })
    }
    const payload = route.request().postDataJSON()
    changes.push(payload)
    custom = { id: 3, code: 'CUSTOM_STOCK', name: payload.name,
      assignableRoleIds: payload.assignableRoleIds, protectedRole: payload.permissionIds.includes(1),
      permissions: options.filter(option => payload.permissionIds.includes(option.id)) }
    return route.fulfill({ status: method === 'POST' ? 201 : 200, json: custom })
  })
  await page.goto('/roles')
  const table = page.getByRole('table', { name: '角色列表' })
  await expect(page.getByRole('heading', { name: /权限管理|角色管理/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '刷新', exact: true })).toHaveCount(0)
  await expect(table.getByRole('button', { name: '查看', exact: true })).toHaveCount(0)
  const managerPermissions = table.getByRole('group', { name: '管理员的权限', exact: true })
  await expect(managerPermissions).toContainText('共 4 项')
  await managerPermissions.hover()
  const tooltip = page.getByRole('tooltip')
  const storePermissions = tooltip.getByRole('group', { name: '店铺运营' })
  const websitePermissions = tooltip.getByRole('group', { name: '网站管理' })
  await expect(storePermissions.getByText('盘点', { exact: true })).toBeVisible()
  await expect(storePermissions.getByText('销售', { exact: true })).toBeVisible()
  await expect(websitePermissions.getByText('用户管理', { exact: true })).toBeVisible()
  await expect(websitePermissions.getByText('货物资料', { exact: true })).toBeVisible()
  await expect(tooltip.getByRole('group', { name: '日常运营' })).toHaveCount(0)
  const superRow = table.getByRole('row').filter({ has: page.getByRole('cell', { name: '超级管理员', exact: true }) })
  await expect(superRow.getByRole('button')).toHaveCount(0)
  const superPermissions = superRow.getByRole('group', { name: '超级管理员的权限' })
  await expect(superPermissions).toContainText('共 5 项')
  await superPermissions.hover()
  await expect(tooltip.getByRole('group', { name: '日常运营' }).getByText('排班', { exact: true })).toBeVisible()
  await expect(tooltip.locator('.el-tag--small.el-tag--plain')).toHaveCount(5)
  await expect(tooltip.getByRole('checkbox')).toHaveCount(0)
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
  await expect(row.getByText('盘点', { exact: true })).toBeVisible()
  await row.getByRole('button', { name: '编辑' }).click()
  await dialog.getByLabel('角色名称').fill('值班主管')
  const administration = dialog.getByRole('group', { name: '网站管理' })
  await expect(administration.getByRole('checkbox')).toHaveCount(2)
  await administration.getByRole('checkbox', { name: '用户管理' }).check()
  await expect(administration.getByRole('checkbox', { name: '货物资料' })).not.toBeChecked()
  const delegation = dialog.getByRole('combobox', { name: '可分配角色' })
  await expect(delegation).toBeEnabled()
  await dialog.getByText('选择可分配的角色', { exact: true }).click()
  await page.getByRole('option', { name: '普通用户', exact: true }).click()
  await page.getByRole('option', { name: '库存专员', exact: true }).click()
  await dialog.getByRole('heading', { name: '编辑角色' }).click()
  await dialog.getByRole('button', { name: '保存角色' }).click()
  await page.getByRole('button', { name: '保存变更' }).click()
  const updated = table.getByRole('row').filter({ hasText: '值班主管' })
  await expect(updated).toContainText('用户管理')
  await updated.getByRole('button', { name: '编辑' }).click()
  const savedDelegation = dialog.getByRole('group', { name: '可分配角色' })
  await expect(savedDelegation.getByText('普通用户', { exact: true })).toBeVisible()
  await expect(savedDelegation.getByText('库存专员', { exact: true })).toBeVisible()
  await dialog.getByRole('button', { name: '取消', exact: true }).click()
  await updated.getByRole('button', { name: '删除' }).click()
  await page.getByRole('button', { name: '确认删除' }).click()
  await expect(updated).toHaveCount(0)
  await page.setViewportSize({ width: 320, height: 780 })
  const mobileManager = table.getByRole('row').filter({ has: page.getByRole('cell', { name: '管理员', exact: true }) })
  await mobileManager.getByText('权限 · 4 项', { exact: true }).click()
  await expect(mobileManager.getByRole('group', { name: '网站管理' }).getByText('货物资料', { exact: true })).toBeVisible()
  expect(await table.evaluate(element => element.scrollWidth <= element.parentElement!.clientWidth)).toBe(true)
  await mobileManager.getByRole('button', { name: '编辑', exact: true }).click()
  await expect(dialog.getByRole('button', { name: '保存角色' })).toBeInViewport()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await dialog.getByRole('button', { name: '取消', exact: true }).click()
  expect(changes).toEqual([
    { name: '盘点员', permissionIds: [20], assignableRoleIds: [] },
    { name: '值班主管', permissionIds: [20, 1], assignableRoleIds: [2, 4] },
  ])
})

test('只显示有权限的业务入口，直接访问未授权的详情会回到首页', async ({ page }) => {
  await page.route('**/api/auth/me', route => route.fulfill({
    json: { ...admin, roles: ['USER'], superAdmin: false, permissions: ['inventory:access'] },
  }))
  await page.goto('/work-hours/fd8f5772-5859-4b78-b969-2dd05a294966')
  await expect(page).toHaveURL('/')
  await expect(page.getByText('你没有访问「工时」的权限，已返回首页。')).toBeVisible()
  await expect(page.getByRole('link', { name: '盘点与台账', exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: '工时计算', exact: true })).toHaveCount(0)
  await expect(navigationGroup(page, '日常运营')).toHaveCount(0)
  await expect(navigationGroup(page, '网站管理')).toHaveCount(0)
  const trigger = navigationGroup(page, '店铺运营')
  await trigger.hover()
  const menuId = await trigger.getAttribute('aria-controls')
  const operations = page.locator(`[id="${menuId}"]`)
  const inventory = operations.getByRole('menuitem', { name: '盘点', exact: true })
  await expect(inventory).toBeVisible()
  await inventory.hover()
  await expect(trigger).toHaveAttribute('aria-expanded', 'true')
  await page.getByRole('navigation', { name: '主导航' }).getByRole('link', { name: '首页' }).hover()
  await expect(inventory).toBeHidden()
  await trigger.press('ArrowDown')
  await expect(inventory).toBeVisible()
})

test.describe('触屏主导航', () => {
  test.use({ hasTouch: true, isMobile: true, viewport: { width: 390, height: 844 } })

  test('点按运营菜单展开可用功能', async ({ page }) => {
    await page.route('**/api/auth/me', route => route.fulfill({
      json: { ...admin, roles: ['USER'], superAdmin: false, permissions: ['inventory:access'] },
    }))
    await page.goto('/')
    const trigger = navigationGroup(page, '店铺运营')
    await expect(trigger).toHaveAttribute('aria-expanded', 'false')
    await trigger.tap()
    const menuId = await trigger.getAttribute('aria-controls')
    await expect(page.locator(`[id="${menuId}"]`).getByRole('menuitem', { name: '盘点', exact: true })).toBeVisible()
  })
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
    await expect(page.getByRole('heading', { name: '门店工作台', exact: true })).toBeVisible()
    const administration = await openNavigationMenu(page, '网站管理')
    // 此处模拟超级管理员，网站管理还应显示仅该角色可见的 AI 调用设置。
    await expect(administration.getByRole('menuitem')).toHaveText(['用户管理', '角色管理', 'AI 调用设置'])
    await administration.getByRole('menuitem', { name: '用户管理', exact: true }).press('Enter')
    await expect(page).toHaveURL('/users', { timeout: 1500 })
    await expect(
      page.getByRole('region', { name: '用户管理', exact: true }),
    ).toBeVisible()
    await navigateFromHeader(page, '网站管理', '角色管理')
    await expect(page).toHaveURL('/roles', { timeout: 1500 })
    await expect(
      page.getByRole('region', { name: '角色管理', exact: true }),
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
  await navigateFromHeader(page, '网站管理', '角色管理')
  await expect(page).toHaveURL('/roles')
})

test('权限撤销后移除管理菜单并离开不再允许访问的页面', async ({ page }) => {
  let queries = 0
  await page.route('**/api/auth/me', async (route) => {
    queries += 1
    await route.fulfill({
      json:
        queries === 1 ? admin : { ...admin, roles: ['USER'], superAdmin: false, permissions: [] },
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
  await navigateFromHeader(page, '网站管理', '角色管理')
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
