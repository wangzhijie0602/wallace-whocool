import { expect, test, type Page } from '@playwright/test'
import type { CurrentUser } from '../../src/types/auth'
import { accountAction, accountMenuTrigger } from './helpers/account-menu'

const codes = ['users:read', 'users:write', 'roles:read', 'roles:write']
const permissions = codes.map((code, index) => ({
  id: index + 1,
  code,
  name: ['查看用户', '管理用户状态和角色', '查看角色和权限', '调整角色权限'][
    index
  ],
}))
const roles = [
  { id: 1, code: 'ADMIN', name: '管理员', permissions },
  { id: 2, code: 'USER', name: '普通用户', permissions: [] },
  { id: 3, code: 'SUPER_ADMIN', name: '超级管理员', permissions },
]
const base = {
  enabled: true,
  createdAt: '2026-10-26T00:00:00Z',
  directPermissions: [],
}
const owner: CurrentUser = {
  ...base,
  id: 1,
  username: 'admin',
  email: null,
  displayName: '超级管理员',
  roles: ['SUPER_ADMIN'],
  permissions: codes,
  superAdmin: true,
}
const manager: CurrentUser = {
  ...base,
  id: 2,
  username: 'manager@example.com',
  email: 'manager@example.com',
  displayName: '其他管理员',
  roles: ['ADMIN'],
  permissions: codes,
  superAdmin: false,
}
const member: CurrentUser = {
  ...base,
  id: 3,
  username: 'member@example.com',
  email: 'member@example.com',
  displayName: '普通成员',
  roles: ['USER'],
  permissions: [],
  superAdmin: false,
}

async function setup(page: Page, currentUser = owner) {
  let loggedIn = true
  let current = { ...currentUser }
  let users = [{ ...owner }, { ...manager }, { ...member }]
  const mutations: { path: string; body: Record<string, unknown> }[] = []
  await page.route(/^https?:\/\/[^/]+\/api\//, async (route) => {
    const path = new URL(route.request().url()).pathname.replace('/api', '')
    const method = route.request().method()
    const body =
      method === 'GET' || method === 'DELETE'
        ? {}
        : (route.request().postDataJSON() as Record<string, unknown>)
    if (!['GET', 'HEAD'].includes(method)) mutations.push({ path, body })
    if (path === '/auth/csrf')
      return route.fulfill({
        json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' },
      })
    if (path === '/auth/me')
      return route.fulfill(
        loggedIn
          ? { json: current }
          : { status: 401, json: { message: '请先登录' } },
      )
    if (path === '/manyibao-accounts') return route.fulfill({ json: { items: [], total: 0 } })
    if (path === '/admin/roles') return route.fulfill({ json: roles })
    if (path === '/admin/permissions')
      return route.fulfill({ json: permissions })
    if (path === '/account/profile' || path === '/account/password') {
      if (body.currentPassword !== 'Current-password-42!')
        return route.fulfill({
          status: 400,
          json: { code: 'CURRENT_PASSWORD_INVALID', message: '当前密码不正确' },
        })
      loggedIn = false
      return route.fulfill({ status: 204 })
    }
    if (path === '/admin/users' && method === 'GET')
      return route.fulfill({
        json: { items: users, total: users.length, page: 1, size: 20 },
      })
    if (path === '/admin/users' && method === 'POST') {
      const created: CurrentUser = {
        ...member,
        id: 4,
        username: body.email as string,
        email: body.email as string,
        displayName: body.displayName as string,
      }
      users.push(created)
      return route.fulfill({ status: 201, json: created })
    }
    const target = path.match(
      /^\/admin\/users\/(\d+)(?:\/(roles|permissions|status|password))?$/,
    )
    if (target) {
      const user = users.find((user) => user.id === Number(target[1]))!
      if (method === 'DELETE') {
        users = users.filter((item) => item.id !== user.id)
        return route.fulfill({ status: 204 })
      }
      if (target[2] === 'password') return route.fulfill({ status: 204 })
      if (target[2] === 'status') user.enabled = body.enabled as boolean
      if (target[2] === 'roles')
        user.roles = roles
          .filter((role) => (body.roleIds as number[]).includes(role.id))
          .map((role) => role.code)
      if (target[2] === 'permissions') {
        user.directPermissions = permissions
          .filter((permission) =>
            (body.permissionIds as number[]).includes(permission.id),
          )
          .map((permission) => permission.code)
        user.permissions = [...user.directPermissions]
      }
      if (user.id === current.id) current = { ...user }
      return route.fulfill({ json: user })
    }
    return route.fulfill({ status: 404, json: { message: '测试接口不存在' } })
  })
  return mutations
}

test('右上角进入个人主页，普通用户可维护账号但不能自行提升权限', async ({
  page,
}, info) => {
  const mutations = await setup(page, member)
  await page.goto('/')
  await accountAction(page, '个人主页')
  await expect(page).toHaveURL('/profile')
  await expect(
    page.getByRole('heading', { name: '个人主页', exact: true }),
  ).toBeVisible()
  await expect(
    page
      .getByRole('form', { name: '个人资料' })
      .getByLabel('邮箱', { exact: true }),
  ).toHaveValue(member.email!)
  await expect(
    page.getByText('角色与权限由具有用户管理权限的人员维护'),
  ).toBeVisible()
  await expect(
    page.getByRole('button', { name: '保存角色', exact: true }),
  ).toHaveCount(0)
  await expect(
    page.getByRole('button', { name: '保存个人权限', exact: true }),
  ).toHaveCount(0)
  await page.screenshot({
    path: info.outputPath('profile-desktop.png'),
    fullPage: true,
    animations: 'disabled',
  })
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(
    accountMenuTrigger(page),
  ).toBeVisible()
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true)
  await page.screenshot({
    path: info.outputPath('profile-mobile.png'),
    fullPage: true,
    animations: 'disabled',
  })
  expect(mutations).toHaveLength(0)
})

test('个人资料先提示当前密码错误，成功修改后退出并要求重新登录', async ({
  page,
}) => {
  const mutations = await setup(page, member)
  await page.goto('/profile')
  const form = page.getByRole('form', { name: '个人资料', exact: true })
  await form.getByLabel('邮箱', { exact: true }).fill('new@example.com')
  await form.getByLabel('显示名称').fill('新的姓名')
  await form.getByLabel('当前密码').fill('wrong')
  await form.getByRole('button', { name: '保存资料' }).click()
  await expect(page.getByRole('alert')).toContainText('当前密码不正确')
  await expect(page).toHaveURL('/profile')
  await form.getByLabel('当前密码').fill('Current-password-42!')
  await form.getByRole('button', { name: '保存资料' }).click()
  await expect(page).toHaveURL('/login')
  expect(mutations.at(-1)?.body.email).toBe('new@example.com')
  expect(mutations.at(-1)?.body).not.toHaveProperty('username')
})

test('修改密码阻止不一致的确认，保存成功后退出会话', async ({ page }) => {
  const mutations = await setup(page, member)
  await page.goto('/')
  await accountAction(page, '修改密码')
  const dialog = page.getByRole('dialog', { name: '修改密码', exact: true })
  const form = dialog.getByRole('form', { name: '修改密码', exact: true })
  await form
    .getByLabel('当前密码', { exact: true })
    .fill('Current-password-42!')
  await form.getByLabel('新密码', { exact: true }).fill('New-password-84!')
  await form
    .getByLabel('确认新密码', { exact: true })
    .fill('Different-password-42!')
  await form.getByRole('button', { name: '更新密码' }).click()
  await expect(dialog.getByRole('alert')).toContainText('两次输入的新密码不一致')
  expect(mutations).toHaveLength(0)
  await form.getByLabel('确认新密码', { exact: true }).fill('New-password-84!')
  await form.getByRole('button', { name: '更新密码' }).click()
  await expect(page).toHaveURL('/login')
  expect(mutations[0]?.body.newPassword).toBe('New-password-84!')
  expect(mutations[0]?.path).toBe('/account/password')
  expect(mutations[0]?.body).not.toHaveProperty('confirmation')
})

test('顶栏同一行展示，头像菜单只有三个入口，个人主页移除改密表单', async ({ page }, info) => {
  await setup(page)
  await page.setViewportSize({ width: 1441, height: 1000 })
  await page.goto('/profile')
  const centers = await page.locator('.app-header > .main-nav, .app-header > .header-account').evaluateAll(elements => elements.map(element => {
    const box = element.getBoundingClientRect(); return box.y + box.height / 2
  }))
  expect(Math.max(...centers) - Math.min(...centers)).toBeLessThan(2)
  const heights = await page.locator('.main-nav, .header-store-select, .account-avatar').evaluateAll(elements => elements.map(element => element.getBoundingClientRect().height))
  expect(Math.max(...heights) - Math.min(...heights)).toBeLessThan(1)
  await expect(page.locator('main').getByRole('form', { name: '修改密码', exact: true })).toHaveCount(0)
  await expect(page.locator('.header-account')).not.toContainText('个人主页')
  await expect(page.getByRole('button', { name: '退出登录', exact: true })).toHaveCount(0)
  await accountMenuTrigger(page).click()
  const menu = page.locator('.header-profile-menu:visible')
  await expect(menu.getByRole('menuitem')).toHaveText(['个人主页', '修改密码', '退出登录'])
  await expect(page.locator('.header-profile-popper:visible')).toHaveCSS('opacity', '1')
  await page.screenshot({ path: info.outputPath('account-menu-desktop.png') })
  await accountMenuTrigger(page).press('Escape')
  await expect(menu).toBeHidden()
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  const mobileCenters = await page.locator('.app-header > .main-nav, .app-header > .header-account').evaluateAll(elements => elements.map(element => {
    const box = element.getBoundingClientRect(); return box.y + box.height / 2
  }))
  expect(Math.max(...mobileCenters) - Math.min(...mobileCenters)).toBeLessThan(2)
  await page.screenshot({ path: info.outputPath('header-mobile.png') })
})

test('修改密码弹窗可取消并清空输入，当前密码错误时保留表单供重试', async ({ page }, info) => {
  const mutations = await setup(page, member)
  await page.goto('/profile')
  await accountAction(page, '修改密码')
  const dialog = page.getByRole('dialog', { name: '修改密码', exact: true })
  await dialog.getByLabel('当前密码', { exact: true }).fill('wrong-password')
  await dialog.getByLabel('新密码', { exact: true }).fill('New-password-84!')
  await dialog.getByLabel('确认新密码', { exact: true }).fill('New-password-84!')
  await dialog.getByRole('button', { name: '更新密码', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('当前密码不正确')
  await expect(page).toHaveURL('/profile')
  expect(mutations).toHaveLength(1)
  await dialog.getByRole('button', { name: '取消', exact: true }).click()
  await expect(dialog).toBeHidden()
  await accountAction(page, '修改密码')
  for (const label of ['当前密码', '新密码', '确认新密码']) await expect(dialog.getByLabel(label, { exact: true })).toHaveValue('')
  await expect(dialog.getByRole('alert')).toHaveCount(0)
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(dialog).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await expect(dialog).toHaveCSS('opacity', '1')
  await page.screenshot({ path: info.outputPath('change-password-mobile.png') })
})

test('超级管理员能创建用户、重置密码、封禁和删除，内置账号没有危险操作', async ({
  page,
}, info) => {
  const mutations = await setup(page)
  await page.goto('/users')
  const protectedRow = page
    .getByRole('row')
    .filter({ hasText: '内置账号，受保护' })
  await expect(protectedRow.getByRole('button')).toHaveCount(0)
  await page.getByRole('button', { name: '创建用户', exact: true }).click()
  let dialog = page.getByRole('dialog')
  await expect(
    dialog.getByRole('checkbox', { name: '超级管理员', exact: true }),
  ).toHaveCount(0)
  await expect(
    dialog.getByRole('checkbox', { name: '管理员', exact: true }),
  ).toBeVisible()
  await dialog.getByLabel('显示名称').fill('新建成员')
  await dialog
    .getByLabel('邮箱', { exact: true })
    .fill('new-member@example.com')
  await dialog.getByLabel('初始密码').fill('Initial-password-42!')
  await dialog.getByLabel('确认密码').fill('Initial-password-42!')
  await dialog.getByRole('button', { name: '确认创建' }).click()
  await expect(
    page.getByRole('row').filter({ hasText: '新建成员' }),
  ).toBeVisible()
  const row = page.getByRole('row').filter({ hasText: '新建成员' })
  await row.getByRole('button', { name: '重置密码', exact: true }).click()
  dialog = page.getByRole('dialog')
  await dialog.getByLabel('新密码', { exact: true }).fill('Reset-password-42!')
  await dialog.getByLabel('确认密码').fill('Reset-password-42!')
  await dialog.getByRole('button', { name: '确认重置' }).click()
  await expect(dialog).toHaveCount(0)
  await row.getByRole('button', { name: '封禁', exact: true }).click()
  await page.getByRole('button', { name: '确定', exact: true }).click()
  await expect(row).toContainText('已封禁')
  await expect(page.getByRole('dialog')).toBeHidden()
  await page.screenshot({
    path: info.outputPath('users-desktop.png'),
    fullPage: true,
    animations: 'disabled',
  })
  await row.getByRole('button', { name: '删除', exact: true }).click()
  await page.getByRole('button', { name: '确认删除', exact: true }).click()
  await expect(row).toHaveCount(0)
  expect(mutations.map((item) => item.path)).toEqual([
    '/admin/users',
    '/admin/users/4/password',
    '/admin/users/4/status',
    '/admin/users/4',
  ])
})

test('管理员可以管理同权限用户并分配管理员角色', async ({
  page,
}) => {
  await setup(page, manager)
  await page.goto('/users')
  await expect(
    page.getByRole('row').filter({ hasText: '其他管理员' }).getByRole('button', { name: '重置密码' }),
  ).toBeVisible()
  await expect(
    page
      .getByRole('row')
      .filter({ hasText: '普通成员' })
      .getByRole('button', { name: '重置密码' }),
  ).toBeVisible()
  await page.getByRole('button', { name: '创建用户', exact: true }).click()
  await expect(
    page
      .getByRole('dialog')
      .getByRole('checkbox', { name: '管理员', exact: true }),
  ).toBeVisible()
  await expect(page.getByRole('dialog').getByRole('checkbox', { name: '超级管理员', exact: true })).toHaveCount(0)
  await expect(
    page
      .getByRole('dialog')
      .getByRole('checkbox', { name: '普通用户', exact: true }),
  ).toBeChecked()
})

test('单用户授权可以分别修改角色与额外权限并展示有效权限', async ({ page }) => {
  const mutations = await setup(page)
  await page.goto('/users')
  await page
    .getByRole('row')
    .filter({ hasText: '普通成员' })
    .getByRole('button', { name: '角色与权限', exact: true })
    .click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('checkbox', { name: '管理员', exact: true }).check()
  await dialog.getByRole('button', { name: '保存角色', exact: true }).click()
  await expect.poll(() => mutations.length).toBe(1)
  await dialog.getByRole('checkbox', { name: '查看用户', exact: true }).check()
  await dialog
    .getByRole('button', { name: '保存个人权限', exact: true })
    .click()
  await expect.poll(() => mutations.length).toBe(2)
  expect(mutations[0]?.body.roleIds).toEqual([2, 1])
  expect(mutations[1]?.body.permissionIds).toEqual([1])
  await expect(dialog.getByText('查看用户', { exact: true })).toHaveCount(2)
})

test('超级管理员可在个人主页修改用户名并重新登录', async ({ page }) => {
  const mutations = await setup(page)
  await page.goto('/profile')
  await expect(page.getByText('超级管理员始终拥有全部权限')).toBeVisible()
  await expect(
    page.getByRole('button', { name: '保存角色', exact: true }),
  ).toHaveCount(0)
  const form = page.getByRole('form', { name: '个人资料' })
  const username = form.getByLabel('登录用户名', { exact: true })
  await expect(username).toHaveValue('admin')
  await username.fill('renamed-owner')
  await form.getByLabel('当前密码', { exact: true }).fill('Current-password-42!')
  await form.getByRole('button', { name: '保存资料' }).click()
  await expect(page).toHaveURL('/login')
  expect(mutations[0]?.body).toMatchObject({ username: 'renamed-owner', email: '' })
})
