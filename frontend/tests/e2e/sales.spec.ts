import { test, expect, type Page } from '@playwright/test'

async function setup(page: Page, options: { empty?: boolean; fail?: boolean; delay?: boolean; noAccounts?: boolean } = {}) {
  const calls: { accountId: string; startDate: string; endDate: string }[] = []
  let release = () => {}
  const gate = new Promise<void>(resolve => { release = resolve })
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const path = new URL(route.request().url()).pathname.replace('/api', '')
    if (path === '/auth/me') return route.fulfill({ json: { id: 3, username: 'member', displayName: '测试用户', roles: ['USER'], permissions: [], directPermissions: [], enabled: true } })
    if (path === '/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === '/manyibao-accounts') return route.fulfill({ json: { items: options.noAccounts ? [] : [11, 22].map(id => ({ id, username: `store${id}`, remark: `门店${id}`, createdAt: '', updatedAt: '' })), total: options.noAccounts ? 0 : 2 } })
    const query = path.match(/^\/manyibao-accounts\/(\d+)\/sales\/query$/)
    if (query) {
      expect(route.request().method()).toBe('POST')
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      const dates = route.request().postDataJSON()
      calls.push({ accountId: query[1]!, ...dates })
      if (options.delay) await gate
      if (options.fail) return route.fulfill({ status: 502, json: { message: '销售报表请求未完成，请稍后重试' } })
      return route.fulfill({ json: { ...dates, fetchedAt: '2026-10-30T10:00:00+08:00', rows: options.empty ? [] : [{ code: '001', name: '鸡腿堡', quantity: '0.123456789123456789' }] } })
    }
    return route.fulfill({ status: 404, json: { message: path } })
  })
  return { calls, release }
}
async function setRange(page: Page, start: string, end: string) {
  await page.getByPlaceholder('开始日期').fill(start)
  await page.getByPlaceholder('结束日期').fill(end)
  await page.getByPlaceholder('结束日期').press('Enter')
  await page.getByRole('heading', { name: '销售', exact: true }).click()
}

test('选择日期范围后实时查询，重复点击重新获取并保留编码和销量精度', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/sales?accountId=11')
  await expect(page.getByLabel('门店', { exact: true })).toHaveValue('11')
  expect(state.calls).toHaveLength(0)
  await setRange(page, '2026年10月01日', '2026年10月19日')
  await page.getByRole('button', { name: '获取销售', exact: true }).click()
  await expect(page.getByRole('table', { name: '销售明细' })).toBeVisible()
  expect(state.calls).toEqual([{ accountId: '11', startDate: '2026-10-01', endDate: '2026-10-19' }])
  await expect(page.getByRole('cell', { name: '001', exact: true })).toBeVisible()
  await page.screenshot({ path: '../tmp/sales-page.png', fullPage: true })
  await expect(page.getByRole('cell', { name: '0.123456789123456789', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '获取销售', exact: true }).click()
  await expect.poll(() => state.calls.length).toBe(2)
  await expect(page.getByRole('table', { name: '销售明细' })).toBeVisible()
  await page.reload()
  await expect(page.getByText('选择日期后，点击“获取销售”查看明细。')).toBeVisible()
  expect(state.calls).toHaveLength(2)
})

test('无门店时不能获取销售', async ({ page }) => {
  const state = await setup(page, { noAccounts: true })
  await page.goto('/sales')
  await expect(page.getByText('请先添加满意堡账号，再获取销售。')).toBeVisible()
  await expect(page.getByRole('button', { name: '获取销售' })).toBeDisabled()
  expect(state.calls).toHaveLength(0)
})

test('空销售和接口失败分别显示', async ({ page }) => {
  await setup(page, { empty: true })
  await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByText('所选日期范围内暂无销售数据。')).toBeVisible()
  await page.unrouteAll()
  await setup(page, { fail: true })
  await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByText('销售报表请求未完成，请稍后重试')).toBeVisible()
  await expect(page.getByText('所选日期范围内暂无销售数据。')).toHaveCount(0)
})

test('切换门店取消旧请求并清除旧结果', async ({ page }) => {
  const state = await setup(page, { delay: true })
  await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '获取销售' }).click()
  await expect.poll(() => state.calls.length).toBe(1)
  await page.getByLabel('门店', { exact: true }).selectOption('22')
  state.release()
  await expect(page.getByText('选择日期后，点击“获取销售”查看明细。')).toBeVisible()
  await expect(page.getByRole('table', { name: '销售明细' })).toHaveCount(0)
  await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByRole('table', { name: '销售明细' })).toBeVisible()
  expect(state.calls[1]?.accountId).toBe('22')
})

test('更改日期清除旧结果，同日范围可以查询', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByRole('table', { name: '销售明细' })).toBeVisible()
  await setRange(page, '2026年10月19日', '2026年10月19日')
  await expect(page.getByRole('table', { name: '销售明细' })).toHaveCount(0)
  await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByRole('table', { name: '销售明细' })).toBeVisible()
  expect(state.calls[1]).toEqual({ accountId: '11', startDate: '2026-10-19', endDate: '2026-10-19' })
})


test('窄屏显示日期选择与获取按钮，表格在容器内滚动', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await setup(page)
  await page.goto('/sales?accountId=11')
  await expect(page.getByPlaceholder('开始日期')).toBeVisible()
  await expect(page.getByRole('button', { name: '获取销售' })).toBeVisible()
  await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByRole('table', { name: '销售明细' })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.screenshot({ path: '../tmp/sales-mobile.png', fullPage: true })
})
