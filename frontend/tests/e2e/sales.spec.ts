import { test, expect, type Page } from '@playwright/test'
import type { SalesRecord, SalesReport } from '../../src/types/sales'

async function setup(page: Page, options: { empty?: boolean; fail?: boolean; delay?: boolean; noAccounts?: boolean; initial?: number; detailDelay?: boolean } = {}) {
  const calls: { accountId: string; startDate: string; endDate: string }[] = [], reads: string[] = []
  let release = () => {}
  const gate = new Promise<void>(resolve => { release = resolve })
  const records = new Map<string, SalesRecord[]>(), reports = new Map<string, SalesReport>()
  function detail(record: SalesRecord): SalesReport {
    const rows = options.empty ? [] : [{ code: '001', name: '鸡腿堡', quantity: '2.5' }]
    return { record, rows, rawResponseJson: JSON.stringify({ status: 0, opaque: 'original-value', data: { rows: rows.map(row => ({ item_num: row.code, item_name: row.name, item_count: row.quantity })) } }),
      usage: { materials: options.empty ? [] : [{ code: 'M001', name: '鸡腿肉', unit: '克', quantity: '0.30864195' }],
        details: options.empty ? [] : [{ productCode: '001', productName: '鸡腿堡', salesQuantity: '2.5', materialCode: 'M001', materialName: '鸡腿肉', unit: '克', recipeQuantity: '0.12345678', quantity: '0.30864195' }], issues: [] } }
  }
  for (const account of ['11', '22']) {
    const list = Array.from({ length: options.initial || 0 }, (_, index) => ({ id: `${account}-saved-${index}`, startDate: '2026-10-01', endDate: '2026-10-19', fetchedAt: '2026-10-30T10:00:00+08:00', lineCount: 1 }))
    records.set(account, list); list.forEach(record => reports.set(record.id, detail(record)))
  }
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const url = new URL(route.request().url()), path = url.pathname.replace('/api', '')
    if (path === '/auth/me') return route.fulfill({ json: { id: 3, username: 'member', displayName: '测试用户', roles: ['USER'], permissions: [], directPermissions: [], enabled: true } })
    if (path === '/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === '/manyibao-accounts') return route.fulfill({ json: { items: options.noAccounts ? [] : [11, 22].map(id => ({ id, username: `store${id}`, remark: `门店${id}`, createdAt: '', updatedAt: '' })), total: options.noAccounts ? 0 : 2 } })
    const listing = path.match(/^\/manyibao-accounts\/(\d+)\/sales$/)
    if (listing) {
      const all = records.get(listing[1]!) || [], current = Number(url.searchParams.get('page') || 1)
      return route.fulfill({ json: { items: all.slice((current - 1) * 10, current * 10), total: all.length, page: current, size: 10 } })
    }
    const query = path.match(/^\/manyibao-accounts\/(\d+)\/sales\/query$/)
    if (query) {
      expect(route.request().method()).toBe('POST'); expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      const dates = route.request().postDataJSON(); calls.push({ accountId: query[1]!, ...dates })
      if (options.delay) await gate
      if (options.fail) return route.fulfill({ status: 502, json: { message: '销售报表请求未完成，请稍后重试' } })
      const record = { id: `${query[1]}-new-${calls.length}`, ...dates, fetchedAt: '2026-10-30T10:00:00+08:00', lineCount: options.empty ? 0 : 1 } as SalesRecord
      records.get(query[1]!)!.unshift(record); const report = detail(record); reports.set(record.id, report)
      return route.fulfill({ json: report })
    }
    const saved = path.match(/^\/manyibao-accounts\/(\d+)\/sales\/([^/]+)$/)
    if (saved) {
      reads.push(saved[2]!); if (options.detailDelay) await gate
      const report = reports.get(saved[2]!)
      return report ? route.fulfill({ json: report }) : route.fulfill({ status: 404, json: { message: '销售记录不存在' } })
    }
    return route.fulfill({ status: 404, json: { message: path } })
  })
  return { calls, reads, release, reports, records }
}
async function setRange(page: Page, start: string, end: string) {
  await page.getByPlaceholder('开始日期').fill(start); await page.getByPlaceholder('结束日期').fill(end)
  await page.getByPlaceholder('结束日期').press('Enter'); await page.getByRole('heading', { name: '销售', exact: true }).click()
}
async function close(page: Page) { await page.getByRole('button', { name: '关闭', exact: true }).click(); await expect(page.getByRole('dialog')).toBeHidden() }

test('获取后保存记录并自动弹出耗用，原始销售与JSON完整保留，刷新后可重新打开', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/sales?accountId=11'); await expect(page.getByLabel('门店', { exact: true })).toHaveValue('11')
  await setRange(page, '2026年10月01日', '2026年10月19日')
  await page.getByRole('button', { name: '获取销售', exact: true }).click()
  await expect(page.getByRole('dialog', { name: '销售与原材料耗用' })).toBeVisible()
  await expect(page.getByRole('table', { name: '原材料耗用', exact: true })).toContainText('0.30864195')
  expect(state.calls).toEqual([{ accountId: '11', startDate: '2026-10-01', endDate: '2026-10-19' }])
  await page.screenshot({ path: '../tmp/sales-summary.png', fullPage: true, animations: 'disabled' })
  await page.getByRole('tab', { name: '耗用明细', exact: true }).click()
  await expect(page.getByRole('table', { name: '耗用明细', exact: true })).toContainText('0.12345678')
  await page.getByRole('tab', { name: '原始数据', exact: true }).click()
  await expect(page.getByRole('table', { name: '原始销售数据' })).toContainText('001')
  await page.getByRole('tab', { name: '原始 JSON', exact: true }).click()
  await expect(page.getByLabel('原始销售JSON')).toContainText('original-value')
  const download = page.waitForEvent('download'); await page.getByRole('button', { name: '下载原始 JSON' }).click()
  expect((await download).suggestedFilename()).toContain('2026-10-01_2026-10-19')
  await close(page); await expect(page.getByRole('table', { name: '我的销售', exact: true }).getByRole('row')).toHaveCount(2)
  await page.reload(); await expect(page.getByRole('button', { name: '查看销售 11-new-1', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '查看销售 11-new-1', exact: true }).click()
  await expect(page.getByRole('table', { name: '原材料耗用', exact: true })).toBeVisible()
  expect(state.calls).toHaveLength(1); expect(state.reads).toEqual(['11-new-1'])
})

test('重复获取同一范围保留两份记录，更改日期不删除记录且允许同日查询', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/sales?accountId=11'); await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByRole('dialog')).toBeVisible(); await close(page)
  await setRange(page, '2026年10月19日', '2026年10月19日')
  await expect(page.getByRole('button', { name: '查看销售 11-new-1', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '获取销售' }).click(); await expect(page.getByRole('dialog')).toBeVisible(); await close(page)
  await expect(page.getByRole('table', { name: '我的销售', exact: true }).getByRole('row')).toHaveCount(3)
  expect(state.calls[1]).toEqual({ accountId: '11', startDate: '2026-10-19', endDate: '2026-10-19' })
})

test('无账号无法获取，空销售也保存记录并显示空状态', async ({ page }) => {
  await setup(page, { noAccounts: true }); await page.goto('/sales')
  await expect(page.getByRole('button', { name: '获取销售' })).toBeDisabled()
  await page.unrouteAll(); await setup(page, { empty: true }); await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByText('所选日期范围内暂无销售数据。')).toBeVisible(); await close(page)
  await expect(page.getByRole('table', { name: '我的销售', exact: true })).toContainText('0 条')
})

test('获取失败保留已有销售记录', async ({ page }) => {
  await setup(page, { fail: true, initial: 1 }); await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByText('销售报表请求未完成，请稍后重试')).toBeVisible()
  await expect(page.getByRole('button', { name: '查看销售 11-saved-0' })).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)
})

test('切换账号时丢弃迟到查询，不弹出旧账号销售', async ({ page }) => {
  const state = await setup(page, { delay: true }); await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '获取销售' }).click(); await expect.poll(() => state.calls.length).toBe(1)
  await page.getByLabel('门店', { exact: true }).selectOption('22'); state.release()
  await expect(page.getByText('暂无销售记录，选择日期后点击“获取销售”。')).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)
})

test('关闭弹窗后迟到的记录响应不能重新显示内容', async ({ page }) => {
  const state = await setup(page, { initial: 1, detailDelay: true }); await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '查看销售 11-saved-0' }).click()
  await expect(page.getByRole('dialog')).toBeVisible(); await close(page); state.release()
  await expect(page.getByRole('dialog')).toBeHidden()
})

test('我的销售分页读取历史记录，不请求满意堡', async ({ page }) => {
  const state = await setup(page, { initial: 11 }); await page.goto('/sales?accountId=11')
  await expect(page.getByRole('table', { name: '我的销售', exact: true }).getByRole('row')).toHaveCount(11)
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByRole('table', { name: '我的销售', exact: true }).getByRole('row')).toHaveCount(2)
  expect(state.calls).toHaveLength(0)
})

test('窄屏的记录列表与耗用弹窗不撑宽页面', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 }); await setup(page, { initial: 1 }); await page.goto('/sales?accountId=11')
  await expect(page.getByRole('table', { name: '我的销售', exact: true })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.screenshot({ path: '../tmp/sales-records-mobile.png', fullPage: true, animations: 'disabled' })
  await page.getByRole('button', { name: '查看销售 11-saved-0' }).click()
  await expect(page.getByRole('table', { name: '原材料耗用', exact: true })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.screenshot({ path: '../tmp/sales-summary-mobile.png', fullPage: true, animations: 'disabled' })
})
