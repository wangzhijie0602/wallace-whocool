import { expect, test, type Page } from '@playwright/test'
import { navigationGroup } from './helpers/main-navigation'

const currentUser = {
  id: 31,
  username: 'member@example.com',
  roles: ['USER'],
  permissions: [],
  directPermissions: [],
  superAdmin: false,
  enabled: true,
  createdAt: '2026-10-26T00:00:00Z',
}
type Entry = {
  id: number
  username: string
  password: string
  remark: string
  provinceCode?: string
  cityCode?: string
  createdAt: string
  updatedAt: string
}
const stamp = '2026-10-26T02:00:00Z'

async function setup(
  page: Page,
  options: { count?: number; failList?: boolean; delaySecret?: boolean } = {},
) {
  let entries: Entry[] = Array.from({ length: options.count ?? 0 }, (_, i) => ({
    id: i + 1,
    username: `门店-${i + 1}`,
    password: 'Store-password-42!',
    remark: `第${i + 1}家门店`,
    provinceCode: '13', cityCode: '130900',
    createdAt: stamp,
    updatedAt: stamp,
  }))
  // 顶部门店与管理列表各自加载，模拟两处初次查询均失败。
  let failedLists = options.failList ? 2 : 0
  let releaseSecret: (() => void) | undefined
  const secretGate = new Promise<void>((resolve) => {
    releaseSecret = resolve
  })
  const publicEntry = ({ password: _, ...entry }: Entry) => entry
  await page.route(/^https?:\/\/[^/]+\/api\//, async (route) => {
    const url = new URL(route.request().url())
    const path = url.pathname.replace('/api', '')
    const method = route.request().method()
    if (path === '/auth/me') return route.fulfill({ json: currentUser })
    if (path === '/background-tasks') return route.fulfill({ json: [] })
    if (path === '/auth/csrf')
      return route.fulfill({
        json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' },
      })
    if (path === '/manyibao-accounts' && method === 'GET') {
      if (failedLists > 0) {
        failedLists--
        return route.fulfill({
          status: 503,
          json: { message: '服务暂时不可用' },
        })
      }
      const query = url.searchParams.get('query') || ''
      const filtered = entries.filter(
        (entry) =>
          entry.username.includes(query) || entry.remark.includes(query),
      )
      const offset = (Number(url.searchParams.get('page') || '1') - 1) * 20
      return route.fulfill({
        json: {
          items: filtered.slice(offset, offset + 20).map(publicEntry),
          total: filtered.length,
        },
      })
    }
    const match = path.match(/^\/manyibao-accounts(?:\/(\d+)(\/password)?)?$/)
    if (!match) return route.fulfill({ status: 404 })
    const id = Number(match[1])
    const entry = entries.find((value) => value.id === id)
    if (match[2]) {
      if (options.delaySecret) await secretGate
      return route.fulfill({ json: { password: entry?.password } }).catch(error => {
        if (!options.delaySecret) throw error
      })
    }
    if (method === 'DELETE') {
      entries = entries.filter((value) => value.id !== id)
      return route.fulfill({ status: 204 })
    }
    const body = route.request().postDataJSON() as {
      username: string
      password: string
      remark: string
      provinceCode?: string
      cityCode?: string
    }
    if (
      entries.some(
        (value) => value.username === body.username && value.id !== id,
      )
    )
      return route.fulfill({
        status: 409,
        json: { message: '你已添加过这个满意堡账号' },
      })
    if (method === 'POST') {
      const added = {
        ...body,
        id: Date.now(),
        createdAt: stamp,
        updatedAt: stamp,
      }
      entries.unshift(added)
      return route.fulfill({ status: 201, json: publicEntry(added) })
    }
    if (entry) {
      entry.username = body.username
      entry.remark = body.remark
      entry.provinceCode = body.provinceCode
      entry.cityCode = body.cityCode
      if (body.password) entry.password = body.password
      return route.fulfill({ json: publicEntry(entry) })
    }
    return route.fulfill({ status: 404 })
  })
  return { releaseSecret: () => releaseSecret?.() }
}

async function openAccountManager(page: Page) {
  await page.goto('/')
  await page.getByRole('button', { name: '满意堡账号', exact: true }).click()
  await expect(page.getByRole('dialog', { name: '管理满意堡账号', exact: true })).toBeVisible()
  await expect(page).toHaveURL(url => url.pathname === '/')
}

test('普通用户可从首页进入，添加多个账号、保留或更新密码并删除', async ({
  page,
}) => {
  await setup(page)
  await openAccountManager(page)
  await expect(
    navigationGroup(page, '网站管理'),
  ).toHaveCount(0)
  for (const name of ['第一门店', '第二门店']) {
    await page
      .getByRole('button', { name: '添加满意堡账号', exact: true })
      .click()
    const dialog = page.getByRole('dialog', { name: '添加满意堡账号' })
    await dialog.getByLabel('满意堡账号', { exact: true }).fill(name)
    await dialog.getByLabel('密码', { exact: true }).fill('Original-secret!')
    await dialog.getByLabel('备注', { exact: true }).fill('门店备注')
    await dialog.getByRole('combobox', { name: '地区', exact: true }).fill('沧州')
    await page.getByRole('option', { name: '沧州市', exact: true }).click()
    await dialog.getByRole('button', { name: '保存账号' }).click()
    await expect(dialog).not.toBeVisible()
  }
  await expect(page.getByRole('row')).toHaveCount(3)
  let row = page.getByRole('row').filter({ hasText: '第一门店' })
  await row.getByRole('button', { name: '编辑', exact: true }).click()
  const editor = page.getByRole('dialog', { name: '编辑满意堡账号' })
  await expect(editor.getByLabel('新密码（留空保留原密码）')).toHaveValue('')
  await editor.getByLabel('满意堡账号', { exact: true }).fill('门店新名称')
  await editor.getByLabel('备注', { exact: true }).fill('修改备注')
  await editor.getByRole('button', { name: '保存账号' }).click()
  await expect(editor).not.toBeVisible()
  row = page.getByRole('row').filter({ hasText: '门店新名称' })
  await expect(row).toContainText('修改备注')
  await expect(page.locator('body')).not.toContainText('Original-secret!')
  await row.getByRole('button', { name: '查看密码' }).click()
  const secret = page.getByRole('dialog', { name: '查看满意堡密码' })
  await expect(secret.getByLabel('保存的密码')).toHaveValue('Original-secret!')
  await secret.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(secret).not.toBeVisible()
  await row.getByRole('button', { name: '编辑', exact: true }).click()
  await editor
    .getByLabel('新密码（留空保留原密码）')
    .fill('Replacement-secret!')
  await editor.getByRole('button', { name: '保存账号' }).click()
  await expect(editor).not.toBeVisible()
  await row.getByRole('button', { name: '查看密码' }).click()
  await expect(secret.getByLabel('保存的密码')).toHaveValue(
    'Replacement-secret!',
  )
  await secret.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(secret).not.toBeVisible()
  await row.getByRole('button', { name: '删除', exact: true }).click()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await expect(row).toBeVisible()
  await row.getByRole('button', { name: '删除', exact: true }).click()
  await page.getByRole('button', { name: '确认删除', exact: true }).click()
  await expect(row).toHaveCount(0)
  await expect(page.getByRole('row')).toHaveCount(2)
})

test('重复账号保留表单并显示错误，取消后清空密码', async ({ page }) => {
  await setup(page, { count: 1 })
  await openAccountManager(page)
  await page
    .getByRole('button', { name: '添加满意堡账号', exact: true })
    .click()
  const dialog = page.getByRole('dialog', { name: '添加满意堡账号' })
  await dialog.getByLabel('满意堡账号', { exact: true }).fill('门店-1')
  await dialog.getByLabel('密码', { exact: true }).fill('duplicate-secret')
  await dialog.getByRole('combobox', { name: '地区', exact: true }).fill('沧州')
  await page.getByRole('option', { name: '沧州市', exact: true }).click()
  await dialog.getByRole('button', { name: '保存账号' }).click()
  await expect(dialog).toContainText('你已添加过这个满意堡账号')
  await dialog.getByRole('button', { name: '取消', exact: true }).click()
  await expect(dialog).not.toBeVisible()
  await page
    .getByRole('button', { name: '添加满意堡账号', exact: true })
    .click()
  await expect(dialog.getByLabel('密码', { exact: true })).toHaveValue('')
})

test('支持备注搜索、分页及加载失败重试', async ({ page }) => {
  await setup(page, { count: 21, failList: true })
  await openAccountManager(page)
  await expect(page.getByText('账号列表加载失败，请重试。')).toBeVisible()
  await page.getByRole('button', { name: '重新加载', exact: true }).click()
  await expect(page.getByRole('row')).toHaveCount(21)
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByRole('row')).toHaveCount(2)
  await expect(
    page.getByRole('row').filter({ hasText: '门店-21' }),
  ).toBeVisible()
  await page.getByRole('textbox', { name: '搜索账号或备注' }).fill('第3家')
  await page.getByRole('button', { name: '搜索', exact: true }).click()
  await expect(page.getByRole('row')).toHaveCount(2)
  await expect(
    page.getByRole('row').filter({ hasText: '门店-3' }),
  ).toBeVisible()
})

test('关闭密码弹窗会取消请求并清除显示状态', async ({ page }) => {
  const fixture = await setup(page, { count: 1, delaySecret: true })
  await openAccountManager(page)
  const pending = page.waitForRequest('**/api/manyibao-accounts/1/password')
  await page.getByRole('button', { name: '查看密码' }).click()
  const request = await pending
  const cancelled = page.waitForEvent('requestfailed', { predicate: failed => failed === request })
  const secret = page.getByRole('dialog', { name: '查看满意堡密码' })
  try {
    await expect(secret.getByRole('status')).toContainText('正在读取密码')
    await secret.getByRole('button', { name: '关闭', exact: true }).click()
    await cancelled
  } finally {
    fixture.releaseSecret()
  }
  await expect(secret).not.toBeVisible()
  await expect(page.getByLabel('保存的密码')).toBeHidden()
})

test('密码在30秒后自动隐藏', async ({ page }) => {
  await page.clock.install()
  await setup(page, { count: 1 })
  await openAccountManager(page)
  await page.getByRole('button', { name: '查看密码' }).click()
  const secret = page.getByRole('dialog', { name: '查看满意堡密码' })
  await expect(secret.getByLabel('保存的密码')).toHaveValue(
    'Store-password-42!',
  )
  await page.clock.fastForward(31000)
  await expect(secret).not.toBeVisible()
})

test('桌面及手机列表与编辑表单无页面横向溢出', async ({ page }, testInfo) => {
  await setup(page, { count: 2 })
  await openAccountManager(page)
  await expect(page.getByRole('row')).toHaveCount(3)
  await page.screenshot({
    path: testInfo.outputPath('manyibao-desktop.png'),
    fullPage: true,
  })
  await page.setViewportSize({ width: 390, height: 844 })
  await expect
    .poll(() =>
      page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    )
    .toBe(true)
  await page.screenshot({
    path: testInfo.outputPath('manyibao-mobile.png'),
    fullPage: true,
  })
  await page
    .getByRole('button', { name: '添加满意堡账号', exact: true })
    .click()
  await expect(
    page
      .getByRole('dialog', { name: '添加满意堡账号' })
      .getByRole('button', { name: '保存账号' }),
  ).toBeInViewport()
  await expect
    .poll(() =>
      page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    )
    .toBe(true)
  await page.screenshot({
    path: testInfo.outputPath('manyibao-mobile-form.png'),
    fullPage: true,
    animations: 'disabled',
  })
})


test('地区必填且平铺搜索，城市保存回显并支持省份和直辖市', async ({ page }) => {
  await setup(page)
  await openAccountManager(page)
  await page.getByRole('button', { name: '添加满意堡账号', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: '添加满意堡账号' })
  await dialog.getByRole('button', { name: '保存账号' }).click()
  const accountBubble = page.getByRole('tooltip').filter({ hasText: '请填写满意堡账号' })
  await expect(accountBubble).toBeVisible()
  await expect(accountBubble).toHaveCSS('background-color', 'rgb(181, 77, 64)')
  await expect(dialog.getByLabel('满意堡账号', { exact: true })).toBeFocused()
  await dialog.getByLabel('满意堡账号', { exact: true }).fill('地区门店')
  await expect(accountBubble).not.toBeVisible()
  await dialog.getByRole('button', { name: '保存账号' }).click()
  const passwordBubble = page.getByRole('tooltip').filter({ hasText: '请填写密码' })
  await expect(passwordBubble).toBeVisible()
  await dialog.getByLabel('密码', { exact: true }).fill('test-region-secret')
  await dialog.getByRole('button', { name: '保存账号' }).click()
  await expect(passwordBubble).not.toBeVisible()
  const regionBubble = page.getByRole('tooltip').filter({ hasText: '请选择地区' })
  await expect(regionBubble).toBeVisible()
  await expect(regionBubble).toHaveCSS('background-color', 'rgb(181, 77, 64)')
  await expect(dialog.getByRole('alert')).toHaveCount(0)
  let region = dialog.getByRole('combobox', { name: '地区', exact: true })
  await region.fill('沧州')
  await page.getByRole('option', { name: '沧州市', exact: true }).click()
  await expect(regionBubble).not.toBeVisible()
  await dialog.getByRole('button', { name: '保存账号' }).click()
  await expect(dialog).not.toBeVisible()
  const row = page.getByRole('row').filter({ hasText: '地区门店' })
  await row.getByRole('button', { name: '编辑', exact: true }).click()
  const editor = page.getByRole('dialog', { name: '编辑满意堡账号' })
  await expect(editor).toContainText('沧州市')
  region = editor.getByRole('combobox', { name: '地区', exact: true })
  await region.fill('北京')
  await page.getByRole('option', { name: '北京市', exact: true }).click()
  await editor.getByRole('button', { name: '保存账号' }).click()
  await expect(editor).not.toBeVisible()
  await row.getByRole('button', { name: '编辑', exact: true }).click()
  await expect(editor).toContainText('北京市')
  await region.fill('河北省')
  await page.getByRole('option', { name: '河北省', exact: true }).click()
  await editor.getByRole('button', { name: '保存账号' }).click()
  await expect(editor).not.toBeVisible()
  await row.getByRole('button', { name: '编辑', exact: true }).click()
  await expect(editor).toContainText('河北省')
})
