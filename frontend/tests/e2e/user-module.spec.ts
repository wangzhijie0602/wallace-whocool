import { expect, test, type Page } from '@playwright/test'
import type { CurrentUser } from '../../src/types/auth'
import { accountAction, accountMenuTrigger } from './helpers/account-menu'

const codes = ['users:manage']
const permissions = [{ id: 1, code: 'users:manage', name: '网站管理 · 用户管理' }]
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
  roles: ['SUPER_ADMIN'],
  permissions: [...codes, 'roles:create'],
  permissionNames: { 'users:manage': '网站管理 · 用户管理', 'roles:create': '创建角色' },
  superAdmin: true,
}
const manager: CurrentUser = {
  ...base,
  id: 2,
  username: 'manager',
  roles: ['ADMIN'],
  permissions: codes,
  superAdmin: false,
}
const member: CurrentUser = {
  ...base,
  id: 3,
  username: 'member',
  roles: ['USER'],
  permissions: [],
  superAdmin: false,
}

async function setup(page: Page, currentUser = owner) {
  let loggedIn = true
  let current = { ...currentUser }
  let users = [{ ...owner }, { ...manager }, { ...member }]
  const owners = new Map([[member.id, manager.id]])
  const ownerSummary = ({ id, username }: CurrentUser) => ({ id, username })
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
    if (path === '/admin/roles') return route.fulfill({ json: current.superAdmin ? roles : roles.filter(role => role.code === 'USER') })
    if (path === '/admin/permissions')
      return route.fulfill({ json: permissions })
    if (path === '/admin/users/eligible-owners')
      return route.fulfill({ json: [owner, manager].map(ownerSummary) })
    if (path === '/account/profile' || path === '/account/password') {
      if (body.currentPassword !== 'Current-password-42!')
        return route.fulfill({
          status: 400,
          json: { code: 'CURRENT_PASSWORD_INVALID', message: '当前密码不正确' },
        })
      loggedIn = false
      return route.fulfill({ status: 204 })
    }
    if (path === '/admin/users' && method === 'GET') {
      const visible = current.superAdmin ? users : users.filter(user =>
        owners.get(user.id) === current.id && !user.superAdmin && !user.permissions.includes('users:manage'))
      const items = visible.map(user => {
        const accountOwner = current.superAdmin && users.find(candidate => candidate.id === owners.get(user.id))
        return accountOwner ? { ...user, owner: ownerSummary(accountOwner) } : user
      })
      return route.fulfill({
        json: { items, total: items.length, page: 1, size: 20 },
      })
    }
    if (path === '/admin/users' && method === 'POST') {
      const created: CurrentUser = {
        ...member,
        id: 4,
        username: (body.username as string).trim().toLowerCase(),
      }
      users.push(created)
      owners.set(created.id, current.id)
      return route.fulfill({ status: 201, json: created })
    }
    const target = path.match(
      /^\/admin\/users\/(\d+)(?:\/(roles|status|password|owner))?$/,
    )
    if (target) {
      const user = users.find((user) => user.id === Number(target[1]))!
      if (method === 'DELETE') {
        users = users.filter((item) => item.id !== user.id)
        return route.fulfill({ status: 204 })
      }
      if (target[2] === 'password') return route.fulfill({ status: 204 })
      if (target[2] === 'owner') {
        owners.set(user.id, body.ownerId as number)
        return route.fulfill({ status: 204 })
      }
      if (target[2] === 'status') user.enabled = body.enabled as boolean
      if (target[2] === 'roles') {
        user.roles = roles
          .filter((role) => (body.roleIds as number[]).includes(role.id))
          .map((role) => role.code)
        user.permissions = [...new Set(roles.filter(role => user.roles.includes(role.code))
          .flatMap(role => role.permissions.map(permission => permission.code)))]
        user.permissionNames = Object.fromEntries(permissions.filter(permission => user.permissions.includes(permission.code))
          .map(permission => [permission.code, permission.name]))
      }
      if (user.id === current.id) current = { ...user }
      return route.fulfill({ json: user })
    }
    return route.fulfill({ status: 404, json: { message: '测试接口不存在' } })
  })
  return mutations
}

test('较早的用户搜索被取消，页面保留较新的结果', async ({ page }) => {
  await setup(page)
  let releaseOldSearch!: () => void
  const oldSearchDelay = new Promise<void>(resolve => {
    releaseOldSearch = resolve
  })
  const matchesSearch = (url: URL) => url.pathname === '/api/admin/users' && !!url.searchParams.get('query')
  await page.route(matchesSearch, async route => {
    const search = new URL(route.request().url()).searchParams.get('query')
    if (search === 'old-search') await oldSearchDelay
    const username = search === 'old-search' ? 'outdated-member' : 'latest-member'
    await route.fulfill({ json: {
      items: [{ ...member, username }], total: 1, page: 1, size: 20,
    } }).catch(() => {
      // 浏览器可能在模拟响应返回前取消旧请求。
    })
  })

  await page.goto('/users')
  const search = page.getByRole('textbox', { name: '搜索用户名' })
  await expect(page.getByText(member.username, { exact: true }).first()).toBeVisible()
  const oldRequest = page.waitForRequest(request => request.url().includes('query=old-search'))
  await search.fill('old-search')
  await search.evaluate(input => (input as HTMLInputElement).form?.requestSubmit())
  const request = await oldRequest
  const cancelled = page.waitForEvent('requestfailed', { predicate: failed => failed === request })
  try {
    await search.fill('latest-search')
    await search.evaluate(input => (input as HTMLInputElement).form?.requestSubmit())
    await expect(page.getByText('latest-member', { exact: true }).first()).toBeVisible()
    await cancelled
  } finally {
    releaseOldSearch()
  }
  await expect(page.getByText('outdated-member', { exact: true })).toHaveCount(0)
})

test('右上角进入个人主页，普通用户可维护账号但不能自行提升权限', async ({
  page,
}, info) => {
  const mutations = await setup(page, {
    ...member,
    permissions: ['inventory:access'],
    permissionNames: { 'inventory:access': '店铺运营 · 盘点' },
  })
  await page.goto('/')
  await accountAction(page, '个人主页')
  await expect(page).toHaveURL('/profile')
  await expect(
    page.getByRole('heading', { name: '个人主页', exact: true }),
  ).toBeVisible()
  await expect(
    page
      .getByRole('form', { name: '个人资料' })
      .getByLabel('登录用户名', { exact: true }),
  ).toHaveValue(member.username)
  await expect(page.getByLabel('邮箱', { exact: true })).toHaveCount(0)
  await expect(page.getByLabel('显示名称', { exact: true })).toHaveCount(0)
  const access = page.locator('.access-editor')
  await expect(access.getByText('盘点', { exact: true })).toBeVisible()
  await expect(access.getByText('inventory:access', { exact: true })).toHaveCount(0)
  await expect(
    page.getByText('角色与权限由具有用户管理权限的人员维护'),
  ).toBeVisible()
  await expect(
    page.getByRole('button', { name: '保存', exact: true }),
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
  await form.getByLabel('登录用户名', { exact: true }).fill('renamed-member')
  await form.getByLabel('当前密码').fill('wrong')
  await form.getByRole('button', { name: '保存资料' }).click()
  await expect(page.getByRole('alert')).toContainText('当前密码不正确')
  await expect(page).toHaveURL('/profile')
  await form.getByLabel('当前密码').fill('Current-password-42!')
  await form.getByRole('button', { name: '保存资料' }).click()
  await expect(page).toHaveURL('/login')
  await expect(page.getByLabel('用户名', { exact: true })).toBeVisible()
  expect(mutations.at(-1)?.body).toEqual({ username: 'renamed-member', currentPassword: 'Current-password-42!' })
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

test('电脑顶栏单行展示，手机顶栏分行，头像菜单只有三个入口', async ({ page }, info) => {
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
  await expect(menu.getByText(owner.username, { exact: true })).toBeVisible()
  await expect(menu.getByRole('menuitem')).toHaveText(['个人主页', '修改密码', '退出登录'])
  await expect(page.locator('.header-profile-popper:visible')).toHaveCSS('opacity', '1')
  await page.screenshot({ path: info.outputPath('account-menu-desktop.png') })
  await accountMenuTrigger(page).press('Escape')
  await expect(menu).toBeHidden()
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  const mobileNav = page.getByRole('navigation', { name: '主导航' })
  const accountControls = page.locator('.header-account')
  const navBox = (await mobileNav.boundingBox())!
  const accountBox = (await accountControls.boundingBox())!
  expect(navBox.y).toBeGreaterThanOrEqual(accountBox.y + accountBox.height)
  expect(await mobileNav.evaluate(element => element.scrollWidth <= element.clientWidth)).toBe(true)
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
  await page.addInitScript(() => {
    let copied = ''
    Object.defineProperty(navigator, 'clipboard', {
      value: {
        async writeText(value: string) { copied = value },
        async readText() { return copied },
      },
    })
    document.execCommand = command => {
      const field = document.activeElement
      if (command !== 'copy' || !(field instanceof HTMLTextAreaElement)) return false
      copied = field.value
      return true
    }
  })
  await page.goto('/users')
  const protectedRow = page
    .getByRole('row')
    .filter({ has: page.getByRole('cell', { name: '超级管理员', exact: true }) })
  await expect(protectedRow.getByRole('cell', { name: '—', exact: true })).toHaveCount(2)
  await expect(page.getByRole('columnheader', { name: '创建时间', exact: true })).toHaveCount(0)
  await expect(page.getByRole('heading', { name: '用户管理', exact: true })).toHaveCount(0)
  await expect(page.getByRole('textbox', { name: '搜索用户名' })).toBeVisible()
  await expect(protectedRow.getByRole('button')).toHaveCount(0)
  const desktopViewport = page.viewportSize()!
  await page.setViewportSize({ width: 320, height: 780 })
  const users = page.getByRole('table', { name: '工作空间用户列表' })
  expect(await users.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await page.getByRole('button', { name: '创建用户', exact: true }).click()
  let dialog = page.getByRole('dialog')
  await expect(dialog.getByRole('button', { name: '确认创建', exact: true })).toBeInViewport()
  expect(await dialog.evaluate(element => element.scrollWidth <= element.clientWidth)).toBe(true)
  await dialog.getByLabel('用户名', { exact: true }).fill('New-Member')
  await dialog.getByRole('combobox', { name: '初始角色' }).press('ArrowDown')
  await expect(page.getByRole('option', { name: '超级管理员', exact: true })).toHaveCount(0)
  await page.getByRole('option', { name: '管理员', exact: true }).click()
  await page.getByRole('option', { name: '普通用户', exact: true }).click()
  await dialog.getByRole('button', { name: '随机密码', exact: true }).click()
  const initialPassword = await dialog.getByLabel('初始密码', { exact: true }).inputValue()
  expect(initialPassword).toMatch(/^[A-Za-z0-9_-]{20}$/)
  await expect(dialog.getByLabel('确认密码', { exact: true })).toHaveValue(initialPassword)
  await dialog.getByRole('button', { name: '确认创建' }).click()
  const createdResult = page.getByRole('dialog', { name: '用户已创建' })
  await expect(createdResult.getByRole('group', { name: '用户名', exact: true }).getByText('new-member', { exact: true })).toBeVisible()
  await expect(createdResult.getByRole('group', { name: '密码', exact: true }).getByText(initialPassword, { exact: true })).toBeVisible()
  await expect(createdResult.getByRole('textbox')).toHaveCount(0)
  await createdResult.getByRole('button', { name: '复制用户名', exact: true }).click()
  await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe('new-member')
  await createdResult.getByRole('button', { name: '复制密码', exact: true }).click()
  await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe(initialPassword)
  await createdResult.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(page.getByText(initialPassword, { exact: true })).toHaveCount(0)
  await expect(
    page.getByRole('row').filter({ hasText: 'new-member' }),
  ).toBeVisible()
  expect(mutations[0]?.body).toEqual({ username: 'New-Member', roleIds: [1, 2], password: initialPassword })
  const row = page.getByRole('row').filter({ hasText: 'new-member' })
  await row.getByRole('button', { name: '重置密码', exact: true }).click()
  dialog = page.getByRole('dialog')
  await expect(dialog.getByText('new-member', { exact: true })).toHaveCount(0)
  await expect(dialog.getByText(/所有已有登录都会失效/)).toHaveCount(0)
  await dialog.getByRole('button', { name: '随机密码', exact: true }).click()
  const generated = await dialog.getByLabel('新密码', { exact: true }).inputValue()
  expect(generated).toMatch(/^[A-Za-z0-9_-]{20}$/)
  await expect(dialog.getByLabel('确认密码')).toHaveValue(generated)
  await expect(dialog.getByRole('button', { name: /显示密码|隐藏密码/ })).toHaveCount(0)
  await expect(dialog.getByLabel('新密码', { exact: true })).toHaveAttribute('type', 'text')
  await dialog.getByRole('button', { name: '确认重置' }).click()
  const resetResult = page.getByRole('dialog', { name: '密码已重置' })
  await expect(resetResult.getByRole('group', { name: '用户名', exact: true }).getByText('new-member', { exact: true })).toBeVisible()
  await expect(resetResult.getByRole('group', { name: '密码', exact: true }).getByText(generated, { exact: true })).toBeVisible()
  await page.evaluate(() => Reflect.deleteProperty(navigator.clipboard, 'writeText'))
  await resetResult.getByRole('button', { name: '复制密码', exact: true }).click()
  await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe(generated)
  await resetResult.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(dialog).toHaveCount(0)
  expect(mutations.at(-1)?.body).toEqual({ newPassword: generated })
  await row.getByRole('button', { name: '封禁', exact: true }).click()
  const statusDialog = page.getByRole('dialog', { name: '调整账号状态' })
  await expect(statusDialog.getByText(/封禁会使该用户已有登录失效/)).toBeVisible()
  await page.getByRole('button', { name: '确定', exact: true }).click()
  await expect(row).toContainText('已封禁')
  await expect(page.getByRole('dialog')).toBeHidden()
  await page.setViewportSize(desktopViewport)
  await page.screenshot({
    path: info.outputPath('users-desktop.png'),
    fullPage: true,
    animations: 'disabled',
  })
  await row.getByRole('button', { name: '解封', exact: true }).click()
  await expect(statusDialog.getByText('确定解封「new-member」？', { exact: true })).toBeVisible()
  await statusDialog.getByRole('button', { name: '取消', exact: true }).click()
  await expect(statusDialog).toBeHidden()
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

test('超级管理员能把普通账号转给自己', async ({ page }) => {
  const mutations = await setup(page)
  await page.goto('/users')
  const account = page.getByRole('row', { name: /member/ })
  await expect(account.getByText(manager.username, { exact: true })).toBeVisible()
  const managerRow = page.getByRole('row').filter({
    has: page.getByRole('cell', { name: manager.username, exact: true }),
  }).first()
  await expect(managerRow.getByRole('button', { name: '修改归属' })).toHaveCount(0)
  await account.getByRole('button', { name: '修改归属' }).click()
  const dialog = page.getByRole('dialog', { name: '修改账号归属' })
  await expect(dialog.getByText(member.username, { exact: true })).toHaveCount(0)
  await expect(dialog.getByText('当前归属', { exact: false })).toHaveCount(0)
  await expect(dialog.getByText(manager.username, { exact: true })).toBeVisible()
  await dialog.getByRole('combobox', { name: '归属' }).click()
  await expect(page.getByRole('option', { name: '仅超管管理' })).toHaveCount(0)
  await page.getByRole('option', { name: owner.username, exact: true }).click()
  await dialog.getByRole('button', { name: '保存归属' }).click()
  await expect(account.getByText(owner.username, { exact: true })).toBeVisible()
  expect(mutations).toContainEqual({ path: '/admin/users/3/owner', body: { ownerId: owner.id } })
})

test('账号管理员只看到自己管理的普通用户和超管指定的可分配角色', async ({
  page,
}) => {
  await setup(page, manager)
  await page.goto('/users')
  await expect(page.getByRole('region', { name: '用户管理' })).toBeVisible()
  await expect(page.getByRole('columnheader', { name: '账号归属' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '修改归属' })).toHaveCount(0)
  await expect(
    page.getByRole('row').filter({ hasText: manager.username }),
  ).toHaveCount(0)
  await expect(
    page
      .getByRole('row')
      .filter({ hasText: member.username })
      .getByRole('button', { name: '重置密码' }),
  ).toBeVisible()
  await page.getByRole('button', { name: '创建用户', exact: true }).click()
  await page.getByRole('dialog').getByRole('combobox', { name: '初始角色' }).press('ArrowDown')
  await expect(page.getByRole('option')).toHaveText(['普通用户'])
})

test('单用户角色编辑展示角色带来的有效权限', async ({ page }) => {
  const mutations = await setup(page)
  await page.goto('/users')
  await page
    .getByRole('row')
    .filter({ hasText: member.username })
    .getByRole('button', { name: '角色与权限', exact: true })
    .click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByRole('heading', { level: 3 })).toHaveText(['当前权限', '所属角色'])
  await expect(dialog.getByText(member.username, { exact: true })).toHaveCount(0)
  await expect(dialog.getByText('普通用户', { exact: true })).toHaveCount(1)
  await dialog.getByRole('combobox', { name: '所属角色' }).press('ArrowDown')
  await page.getByRole('option', { name: '管理员', exact: true }).click()
  await dialog.getByRole('button', { name: '保存', exact: true }).click()
  await expect.poll(() => mutations.length).toBe(1)
  expect(mutations[0]?.body.roleIds).toEqual([2, 1])
  await expect(dialog.locator('.el-tag--small.el-tag--plain').getByText('用户管理', { exact: true })).toBeVisible()
})

test('超级管理员可在个人主页修改用户名并重新登录', async ({ page }) => {
  const mutations = await setup(page)
  await page.goto('/profile')
  await expect(page.locator('.profile-summary').getByText('超级管理员', { exact: true })).toBeVisible()
  await expect(page.getByText('创建角色', { exact: true })).toBeVisible()
  await expect(page.getByText('roles:create', { exact: true })).toHaveCount(0)
  await expect(page.getByText('超级管理员始终拥有全部权限。', { exact: true })).toHaveCount(0)
  await expect(page.getByText('修改用户名后，需要用新用户名重新登录。', { exact: true })).toHaveCount(0)
  await expect(
    page.getByRole('button', { name: '保存', exact: true }),
  ).toHaveCount(0)
  const form = page.getByRole('form', { name: '个人资料' })
  const username = form.getByLabel('登录用户名', { exact: true })
  await expect(username).toHaveValue('admin')
  await username.fill('renamed-owner')
  await form.getByLabel('当前密码', { exact: true }).fill('Current-password-42!')
  await form.getByRole('button', { name: '保存资料' }).click()
  await expect(page).toHaveURL('/login')
  expect(mutations[0]?.body).toEqual({ username: 'renamed-owner', currentPassword: 'Current-password-42!' })
})

for (const width of [1280, 320]) {
  test('超级管理员调整 AI 调用设置并处理并发编辑 ' + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 820 })
    await setup(page)
    let settings = { dailyLimit: 100, userConcurrency: 1, instanceConcurrency: 4, maxTokens: 900, resetMinute: 0, version: 0 }
    await page.route('**/api/admin/ai-settings', async route => {
      if (route.request().method() === 'PUT') {
        const input = route.request().postDataJSON()
        if (input.version !== settings.version)
          return route.fulfill({ status: 409, json: { message: '设置已在其他窗口修改，请重新加载后再保存。' } })
        settings = { ...input, version: settings.version + 1 }
      }
      await route.fulfill({ json: settings })
    })
    await page.goto('/')
    await page.locator('.home-directory').getByRole('link', { name: 'AI 调用设置' }).click()
    const save = page.getByRole('button', { name: '保存设置' })
    await expect(page.getByLabel('每人每日调用次数')).toHaveValue('100')
    await expect(save).toBeDisabled()
    await page.getByLabel('每人并发上限').fill('5')
    await expect(page.getByText('每人并发上限不能超过单实例并发上限。')).toBeVisible()
    await expect(save).toBeDisabled()
    await page.getByRole('button', { name: '放弃修改' }).click()
    await expect(page.getByLabel('每人并发上限')).toHaveValue('1')
    await page.getByLabel('每人每日调用次数').fill('60')
    await page.getByLabel('每日重置时间').fill('06:30')
    await page.getByLabel('每人并发上限').fill('2')
    await page.getByLabel('单实例并发上限').fill('6')
    await page.getByLabel('单次最大输出').fill('1200')
    await expect(page.getByText(/修改重置时间会立即/)).toBeVisible()
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width)
    await save.click()
    await expect(page.getByText(/设置已保存/)).toBeVisible()
    expect(settings).toEqual({ dailyLimit: 60, userConcurrency: 2, instanceConcurrency: 6, maxTokens: 1200, resetMinute: 390, version: 1 })
    await page.reload()
    await expect(page.getByLabel('每日重置时间')).toHaveValue('06:30')
    settings = { ...settings, version: 2, dailyLimit: 50 }
    await page.getByLabel('每人每日调用次数').fill('70')
    await save.click()
    await expect(page.getByText(/设置已在其他窗口修改/)).toBeVisible()
    await page.getByRole('button', { name: '重新加载' }).click()
    await expect(page.getByLabel('每人每日调用次数')).toHaveValue('50')
    await page.screenshot({ path: test.info().outputPath('ai-settings.png'), fullPage: true })
  })
}

test('普通管理员无法打开 AI 调用设置', async ({ page }) => {
  await setup(page, manager)
  let requested = false
  await page.route('**/api/admin/ai-settings', route => {
    requested = true
    return route.abort()
  })
  await page.goto('/ai-settings')
  await expect(page).toHaveURL('/')
  await expect(page.locator('.home-directory')).toBeVisible()
  await expect(page.getByRole('link', { name: 'AI 调用设置' })).toHaveCount(0)
  expect(requested).toBe(false)
})
