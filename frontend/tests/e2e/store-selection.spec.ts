import { expect, test, type Page } from '@playwright/test'

import { storeSelector as selector, storeMenu, selectStore } from './helpers/store-selection'
import { accountAction } from './helpers/account-menu'
import { navigateFromHeader } from './helpers/main-navigation'
const storageKey = (id: number) => `wallace-whocool:store:${id}`

async function setup(page: Page) {
  let userId: number | null = 3
  const stores = new Map([[3, [11, 22]], [4, [33, 44]]])
  const calls: { module: string; account: number }[] = []
  let listings = 0
  const user = () => ({ id: userId, username: `member${userId}`,
    roles: ['USER'], permissions: ['inventory:access', 'demand:access', 'sales:access', 'scrap:access', 'marinade:access', 'work-hours:access', 'schedules:access'], directPermissions: [], enabled: true, superAdmin: false })
  await page.context().route(/^https?:\/\/[^/]+\/api\//, async route => {
    const url = new URL(route.request().url()), path = url.pathname.replace('/api', '')
    if (path === '/auth/me') return route.fulfill(userId ? { json: user() } : { status: 401 })
    if (path === '/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === '/auth/logout') { userId = null; return route.fulfill({ status: 204 }) }
    if (path === '/auth/login') {
      userId = Number(route.request().postDataJSON().account)
      return route.fulfill({ json: user() })
    }
    if (path === '/manyibao-accounts') {
      listings++
      const items = (stores.get(userId!) || []).map(id => ({ id, username: `store-${id}`, remark: `门店${id}`, createdAt: '', updatedAt: '' }))
      return route.fulfill({ json: { items, total: items.length } })
    }
    const query = path.match(/^\/manyibao-accounts\/(\d+)\/(inventory\/ledgers|demand\/(?:records|query)|scrap\/(?:records|query)|sales)$/)
    if (query) {
      calls.push({ module: query[2]!, account: Number(query[1]) })
      return route.fulfill({ json: { items: [], total: 0, page: 1, size: query[2] === 'demand/query' ? 30 : 10 } })
    }
    return route.fulfill({ status: 404 })
  })
  return { stores, calls, listings: () => listings }
}

async function login(page: Page, userId: number) {
  await accountAction(page, '退出登录')
  await page.getByLabel('用户名', { exact: true }).fill(String(userId))
  await page.getByLabel('密码', { exact: true }).fill('test-password')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(selector(page)).toBeEnabled()
}

test('顶部选择在各页面共用，刷新和新标签页恢复同一门店', async ({ page }, testInfo) => {
  // 此用例包含四次模块切换、刷新、新标签页和两种视口截图，需要独立的总时限。
  test.setTimeout(60_000)
  const fixture = await setup(page)
  await page.goto('/inventory')
  await expect(selector(page)).toHaveAttribute('data-store-id', '11')
  await selectStore(page, '22')
  await test.step('各模块沿用当前门店', async () => {
    for (const [name, module] of [['要货', 'demand/records'], ['报废', 'scrap/records'], ['销售', 'sales'], ['盘点', 'inventory/ledgers']]) {
      await navigateFromHeader(page, '店铺运营', name)
      await expect(selector(page)).toHaveAttribute('data-store-id', '22')
      await expect.poll(() => fixture.calls.at(-1)).toEqual({ module, account: 22 })
      await expect(page.locator('main select')).toHaveCount(0)
      if (module === 'scrap/records') {
        await page.getByRole('tab', { name: '报废', exact: true }).click()
        await page.getByRole('button', { name: '高级模式', exact: true }).click()
        await expect.poll(() => fixture.calls.at(-1)).toEqual({ module: 'scrap/query', account: 22 })
      }
    }
    expect(fixture.listings()).toBe(1)
    await expect(page.getByRole('menuitem', { name: '请选择门店', exact: true })).toHaveCount(0)
  })
  await test.step('刷新和新标签页恢复已选门店', async () => {
    await page.reload()
    await expect(selector(page)).toHaveAttribute('data-store-id', '22')
    const other = await page.context().newPage()
    try {
      await other.goto('/demand')
      await expect(selector(other)).toHaveAttribute('data-store-id', '22')
    } finally {
      await other.close()
    }
  })
  await page.screenshot({ path: testInfo.outputPath('shared-store-desktop.png'), fullPage: true })
  await selector(page).click()
  await expect(storeMenu(page).locator('[aria-current="true"]')).toHaveAttribute('data-store-id', '22')
  await expect(page.locator('.header-store-popper:visible')).toHaveCSS('opacity', '1')
  await page.screenshot({ path: testInfo.outputPath('store-menu-desktop.png'), fullPage: true })
  await page.keyboard.press('Escape')
  await page.setViewportSize({ width: 390, height: 844 })
  const storeBox = await selector(page).boundingBox(), avatarBox = await page.locator('.account-avatar').boundingBox()
  expect(storeBox!.x + storeBox!.width).toBeLessThan(avatarBox!.x)
  expect(Math.abs(storeBox!.y - avatarBox!.y)).toBeLessThan(3)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.screenshot({ path: testInfo.outputPath('shared-store-mobile.png'), fullPage: true })
  await selector(page).click()
  await expect(storeMenu(page)).toBeVisible()
  await expect(page.locator('.header-store-popper:visible')).toHaveCSS('opacity', '1')
  await page.screenshot({ path: testInfo.outputPath('store-menu-mobile.png'), fullPage: true })
  await page.keyboard.press('Escape')
  await selectStore(page, 'manage')
  await expect(page.getByRole('dialog', { name: '管理满意堡账号', exact: true })).toBeVisible()
  await expect(selector(page)).toHaveAttribute('data-store-id', '22')
})

test('退出再登录按网站账号分别记住选择', async ({ page }) => {
  await setup(page)
  await page.goto('/')
  await expect(selector(page)).toHaveAttribute('data-store-id', '11')
  await selectStore(page, '22')
  await login(page, 4)
  await expect(selector(page)).toHaveAttribute('data-store-id', '33')
  await selectStore(page, '44')
  await login(page, 3)
  await expect(selector(page)).toHaveAttribute('data-store-id', '22')
  expect(await page.evaluate(() => [localStorage.getItem('wallace-whocool:store:3'), localStorage.getItem('wallace-whocool:store:4')])).toEqual(['22', '44'])
})

test('记住的门店失效时回退到可用门店，清空列表后不发送业务查询', async ({ page }) => {
  const fixture = await setup(page)
  await page.goto('/')
  await selectStore(page, '22')
  fixture.stores.set(3, [11])
  await page.goto('/demand')
  await expect(selector(page)).toHaveAttribute('data-store-id', '11')
  await expect.poll(() => fixture.calls.at(-1)).toEqual({ module: 'demand/records', account: 11 })
  expect(await page.evaluate(key => localStorage.getItem(key), storageKey(3))).toBe('11')
  const count = fixture.calls.length
  fixture.stores.set(3, [])
  await page.goto('/scrap')
  await expect(selector(page)).toHaveAttribute('data-store-id', '')
  await expect(selector(page)).toContainText('暂无门店')
  expect(fixture.calls).toHaveLength(count)
  expect(await page.evaluate(key => localStorage.getItem(key), storageKey(3))).toBeNull()
})

test('禁用本地存储仍可跨页面共享门店', async ({ page }) => {
  await setup(page)
  await page.addInitScript(() => {
    // 仅阻止业务偏好存储，避免干扰 Vite 开发客户端自己的存储访问。
    for (const method of ['getItem', 'setItem', 'removeItem'] as const) {
      const original = Storage.prototype[method]
      Storage.prototype[method] = function (key: string, ...values: string[]) {
        if (key.startsWith('wallace-whocool:store:')) throw new DOMException('disabled', 'SecurityError')
        return Reflect.apply(original, this, [key, ...values])
      }
    }
  })
  await page.goto('/inventory')
  await expect(selector(page)).toHaveAttribute('data-store-id', '11')
  await selectStore(page, '22')
  await navigateFromHeader(page, '店铺运营', '要货')
  await expect(selector(page)).toHaveAttribute('data-store-id', '22')
})

test('换账号时取消旧账号的门店列表请求', async ({ page }) => {
  await setup(page)
  let release = () => {}, requested = false
  const gate = new Promise<void>(resolve => { release = resolve })
  await page.route('**/api/manyibao-accounts?*', async route => {
    if (requested) return route.fallback()
    requested = true
    await gate
    await route.fulfill({ json: { items: [{ id: 11, username: 'old-store', remark: '旧账号门店', createdAt: '', updatedAt: '' }], total: 1 } }).catch(() => {})
  })
  try {
    const firstRequest = page.waitForRequest(/\/api\/manyibao-accounts\?/)
    await page.goto('/')
    const request = await firstRequest
    const cancelled = page.waitForEvent('requestfailed', { predicate: failed => failed === request })
    await login(page, 4)
    await expect(selector(page)).toHaveAttribute('data-store-id', '33')
    await cancelled
    release()
    await selector(page).click()
    await expect(storeMenu(page).getByRole('menuitem', { name: /旧账号门店/ })).toHaveCount(0)
    await page.keyboard.press('Escape')
    await selectStore(page, '44')
    expect(await page.evaluate(() => localStorage.getItem('wallace-whocool:store:3'))).toBeNull()
    expect(await page.evaluate(() => localStorage.getItem('wallace-whocool:store:4'))).toBe('44')
  } finally { release() }
})

test('刷新不存在的显式门店链接时不发送其他门店的业务查询', async ({ page }) => {
  const fixture = await setup(page)
  const unavailable = page.getByText('该满意堡账号不存在或无权访问，请重新选择。', { exact: true }).first()
  await page.goto('/demand?accountId=99')
  await expect(unavailable).toBeVisible()
  await expect(selector(page)).toHaveAttribute('data-store-id', '')
  expect(fixture.calls).toHaveLength(0)

  await page.getByRole('button', { name: '重新加载门店', exact: true }).click()
  await expect(unavailable).toBeVisible()
  await expect(selector(page)).toHaveAttribute('data-store-id', '')
  expect(fixture.calls).toHaveLength(0)

  await selectStore(page, '22')
  await expect.poll(() => fixture.calls.at(-1)).toEqual({ module: 'demand/records', account: 22 })
})

test('门店列表加载失败可重试，不误提示需要添加账号', async ({ page }) => {
  const fixture = await setup(page)
  let failed = false
  await page.route('**/api/manyibao-accounts?*', route => {
    if (failed) return route.fallback()
    failed = true
    return route.fulfill({ status: 503, json: { message: '门店列表暂时不可用' } })
  })
  await page.goto('/demand')
  await expect(page.getByText('门店列表暂时不可用', { exact: true })).toBeVisible()
  await expect(page.getByText('请先添加满意堡账号，再获取货单。')).toHaveCount(0)
  expect(fixture.calls).toHaveLength(0)
  await page.getByRole('button', { name: '重新加载门店', exact: true }).click()
  await expect(selector(page)).toHaveAttribute('data-store-id', '11')
  await expect.poll(() => fixture.calls.at(-1)).toEqual({ module: 'demand/records', account: 11 })
  await expect(page.getByText('门店列表暂时不可用', { exact: true })).toHaveCount(0)
})
