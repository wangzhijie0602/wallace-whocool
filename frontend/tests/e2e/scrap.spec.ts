import { selectStore } from './helpers/store-selection'
import { expect, test, type Page } from '@playwright/test'
import type { ScrapBill, ScrapLine } from '../../src/types/scrap'
import { scrapPricedTotal, scrapStatus } from '../../src/utils/scrap'
import { formatAmount } from '../../src/utils/demand-price'

test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-10-25T04:00:00Z'))
})

const accounts = [11, 22].map(id => ({ id, username: 'store-' + id, remark: '门店' + id, createdAt: '', updatedAt: '' }))
const pricedLine = (values: Partial<ScrapLine> = {}): ScrapLine => ({ id: '1', materialId: '110', code: '21003', name: '鸡米花', unit: '份', quantity: '1', price: '1', amount: null, ...values })

test('报废状态使用固定译名，未知状态保留文本', () => {
  expect(scrapStatus('reviewing')).toBe('督导审批中')
  expect(scrapStatus('constructor')).toBe('constructor')
  expect(scrapStatus('')).toBe('未标注')
})

test('有单价合计精确累加，保留原始金额，排除缺价并区分真实零金额', () => {
  const total = scrapPricedTotal([
    pricedLine({ price: '0.005' }), pricedLine({ price: '0.005' }),
    pricedLine({ price: '0.33333333', quantity: '3' }),
    pricedLine({ price: '3', quantity: '2', amount: '5.95' }),
    pricedLine({ price: null, amount: '999' }), pricedLine({ price: '0', quantity: '20', amount: '0' }),
  ])
  expect(total).toBe('6.95999999')
  expect(formatAmount(total!)).toBe('6.96')
  expect(scrapPricedTotal([pricedLine({ price: null, amount: '999' })])).toBeNull()
  expect(scrapPricedTotal([])).toBeNull()
  expect(formatAmount(scrapPricedTotal([pricedLine({ price: '0.00' })])!)).toBe('0.00')
  expect(formatAmount(scrapPricedTotal([pricedLine({ quantity: '-2', price: '1.5' })])!)).toBe('-3.00')
})

function bill(index: number, account = 11): ScrapBill {
  return { id: String(9000 + index), storeId: String(account), storeName: '门店' + account, billNo: 'BF' + index,
    billDate: index === 0 ? '2026-10-29' : '2026-09-28', status: 'approved', reason: '过期', amount: '1.005' }
}
async function setup(page: Page, options: { dates?: string[]; total?: number; failPage?: number; duplicate?: boolean; delayPage?: number; summaryFail?: boolean; emptyAccounts?: boolean; pending?: boolean; zero?: boolean; reference?: boolean; lines?: ScrapLine[]; hidePrices?: boolean } = {}) {
  const calls: { account: number; page: number }[] = [], summaries: { account: number; ids: string[] }[] = []
  let release = () => {}, failed = false, summaryFailed = false
  const gate = new Promise<void>(resolve => { release = resolve })
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const url = new URL(route.request().url()), path = url.pathname.replace('/api', '')
    if (path === '/auth/me') return route.fulfill({ json: { id: 3, username: 'member', roles: ['USER'], permissions: options.hidePrices ? ['scrap:access'] : ['scrap:access', 'goods:price:view'], directPermissions: [], enabled: true } })
    if (path === '/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === '/manyibao-accounts') return route.fulfill({ json: { items: options.emptyAccounts ? [] : accounts, total: options.emptyAccounts ? 0 : 2 } })
    const query = path.match(/^\/manyibao-accounts\/(\d+)\/scrap\/query$/)
    if (query) {
      const account = Number(query[1]), current = Number(url.searchParams.get('page'))
      expect(route.request().method()).toBe('POST')
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      calls.push({ account, page: current })
      if (account === 11 && current === options.delayPage) await gate
      if (current === options.failPage && !failed) { failed = true; return route.fulfill({ status: 429, json: { message: '满意堡要求暂停请求，请稍后重试' } }) }
      const all = Array.from({ length: account === 11 ? options.total ?? 31 : 1 }, (_, index) => ({ ...bill(index, account), ...(options.dates?.[index] ? { billDate: options.dates[index]! } : {}),
        ...(options.pending ? { status: 'approving', amount: '0.0000' } : options.zero ? { amount: '0.0000' } : {}) }))
      const items = all.slice((current - 1) * 10, current * 10)
      if (options.duplicate && current === 2) items[0] = bill(0, account)
      return route.fulfill({ json: { items, total: all.length, page: current, size: 10 } })
    }
    const summary = path.match(/^\/manyibao-accounts\/(\d+)\/scrap\/summary$/)
    if (summary) {
      const account = Number(summary[1]), ids = route.request().postDataJSON().billIds as string[]
      summaries.push({ account, ids })
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      if (options.summaryFail && !summaryFailed) { summaryFailed = true; return route.fulfill({ status: 502, json: { message: '报废明细获取失败' } }) }
      return route.fulfill({ json: { billCount: ids.length, lineCount: ids.length, cachedCount: 0, fetchedCount: ids.length,
        goods: [{ materialId: '110', code: '21003', name: '鸡米花', unit: '份', quantity: String(ids.length), amount: options.reference ? '24.00' : options.zero ? '0.00' : null, missingAmountLines: options.zero || options.reference ? 0 : 1 }],
        sources: ids.map(id => ({ info: { ...bill(Number(id) - 9000, account), ...(options.pending ? { status: 'approving' } : {}) }, fetchedAt: '2026-10-29T10:00:00+08:00', previouslyCached: false,
          lines: options.lines ?? [{ id: '99', materialId: '110', code: '21003', name: '鸡米花', unit: '份', quantity: options.reference ? '2' : '1', price: options.reference ? '12.00' : options.pending ? null : options.zero ? '0.00' : '0.0417', amount: options.reference ? '24.00' : options.pending ? null : options.zero ? '0.00' : null }] })) } })
    }
    return route.fulfill({ status: 404, json: { message: path } })
  })
  return { calls, summaries, release }
}

test('首批跨月后停止，筛选后手动续页，月份和搜索只筛选已获取记录', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/scrap?accountId=11')
  await expect(page.getByText('已获取 10 / 31 张报废单；当前显示 10 张。')).toBeVisible()
  expect(state.calls.map(call => call.page)).toEqual([1])
  for (const text of ['BF0', '2026-10-29', '督导审批通过', '1.01'])
    await expect(page.getByRole('table', { name: '报废单据' }).getByRole('row').nth(1)).toContainText(text)
  await page.getByLabel('搜索报废单', { exact: true }).fill('BF10')
  await expect(page.getByText('没有符合筛选条件的报废单。可重置筛选或继续加载。')).toBeVisible()
  await page.getByRole('button', { name: '加载下一页', exact: true }).click()
  await expect(page.getByText('已获取 20 / 31 张报废单；当前显示 1 张。')).toBeVisible()
  await page.getByRole('button', { name: '重置筛选' }).click()
  const month = page.getByLabel('报废月份', { exact: true })
  await month.fill('2026年10月'); await month.press('Enter'); await month.press('Tab')
  await expect(page.getByText('已获取 20 / 31 张报废单；当前显示 1 张。')).toBeVisible()
  expect(state.calls.map(call => call.page)).toEqual([1, 2])
  await page.reload()
  await expect(page.getByText('已获取 10 / 31 张报废单；当前显示 10 张。')).toBeVisible()
  expect(state.calls.map(call => call.page)).toEqual([1, 2, 1])
})

for (const [label, now, dates, total, count] of [
  ['月内超过三页继续加载直到跨月', '2026-10-01T04:00:00Z', Array.from({ length: 51 }, (_, i) => i === 35 ? '2026-09-30' : '2026-10-01'), 51, 40],
  ['本月记录到末页就停止', '2026-10-21T04:00:00Z', Array.from({ length: 21 }, () => '2026-10-01'), 21, 21],
  ['没有本月记录只取一页', '2026-10-15T04:00:00Z', Array.from({ length: 31 }, () => '2026-09-30'), 31, 10],
  ['上海时区跨年', '2026-12-31T16:30:00Z', Array.from({ length: 31 }, (_, i) => i < 10 ? '2027-01-01' : '2026-12-31'), 31, 20],
  ['空列表停止', '2026-10-15T04:00:00Z', [], 0, 0],
] as const) {
  test(`首次按月加载：${label}`, async ({ page }) => {
    await page.clock.setFixedTime(new Date(now))
    const { calls } = await setup(page, { dates: [...dates], total })
    await page.goto('/scrap?accountId=11')
    await expect(page.getByText(`已获取 ${count} / ${total} 张报废单；当前显示 ${count} 张。`)).toBeVisible()
    await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
    expect(calls.map(call => call.page)).toEqual(Array.from({ length: Math.max(1, Math.ceil(count / 10)) }, (_, i) => i + 1))
  })
}

test('本月未加载完也最多自动加载五页，之后需在底部重新下滑', async ({ page }) => {
  const { calls } = await setup(page, { total: 81, dates: Array.from({ length: 81 }, () => '2026-10-01') })
  await page.goto('/scrap?accountId=11')
  await expect(page.getByText('已获取 50 / 81 张报废单；当前显示 50 张。')).toBeVisible()
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
  expect(calls.map(call => call.page)).toEqual([1, 2, 3, 4, 5])
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))))
  expect(calls.map(call => call.page)).toEqual([1, 2, 3, 4, 5])
  await page.mouse.wheel(0, 100)
  await expect(page.getByText('已获取 60 / 81 张报废单；当前显示 60 张。')).toBeVisible()
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
  expect(calls.map(call => call.page)).toEqual([1, 2, 3, 4, 5, 6])
  await page.reload()
  await expect(page.getByText('已获取 50 / 81 张报废单；当前显示 50 张。')).toBeVisible()
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
  expect(calls.slice(-5).map(call => call.page)).toEqual([1, 2, 3, 4, 5])
  expect(calls).toHaveLength(11)
})

test('月内连续加载时切换账号会停止旧账号后续请求', async ({ page }) => {
  const { calls, release } = await setup(page, { total: 51, dates: Array.from({ length: 51 }, () => '2026-10-01'), delayPage: 2 })
  await page.goto('/scrap?accountId=11')
  await expect.poll(() => calls.length).toBe(2)
  await selectStore(page, '22')
  await expect(page.getByText('已获取 1 / 1 张报废单；当前显示 1 张。')).toBeVisible()
  release()
  await expect(page.getByRole('table', { name: '报废单据' })).not.toContainText('门店11')
  expect(calls).toEqual([{ account: 11, page: 1 }, { account: 11, page: 2 }, { account: 22, page: 1 }])
})

test('跨筛选保留所选单据，明细支持重试并明确显示缺失金额', async ({ page }) => {
  const state = await setup(page, { total: 2, summaryFail: true })
  await page.setViewportSize({ width: 360, height: 800 })
  await page.goto('/scrap?accountId=11')
  const records = page.getByRole('table', { name: '报废单据' })
  await expect(records.getByRole('checkbox', { name: '选择报废单 BF0 9000', exact: true })).toBeVisible()
  expect(await records.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await page.getByRole('checkbox', { name: '选择报废单 BF0 9000', exact: true }).check()
  await page.getByLabel('搜索报废单', { exact: true }).fill('BF1')
  await expect(page.getByText('（1 张在当前筛选外）')).toBeVisible()
  await page.getByRole('checkbox', { name: '选择报废单 BF1 9001', exact: true }).check()
  await page.getByRole('button', { name: '汇总所选报废单' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByText('报废明细获取失败')).toBeVisible()
  await dialog.getByRole('button', { name: '重试获取' }).click()
  await expect(dialog.getByRole('table', { name: '报废品类汇总' }).getByRole('row').nth(1).getByRole('cell').nth(5)).toContainText('-')
  expect(state.summaries.map(call => call.ids)).toEqual([['9000', '9001'], ['9000', '9001']])
  await dialog.getByRole('tab', { name: '报废明细' }).click()
  await expect(dialog.getByRole('table', { name: '报废来源明细' })).toContainText('0.04170')
  await dialog.getByRole('button', { name: '关闭', exact: true }).click()
  await selectStore(page, '22')
  await expect(page.getByText('已获取 1 / 1 张报废单；当前显示 1 张。')).toBeVisible()
  await expect(page.getByRole('button', { name: '汇总所选报废单' })).toBeDisabled()
})

test('切换门店丢弃迟到分页，新账号只获取一页', async ({ page }) => {
  const state = await setup(page, { delayPage: 2 })
  await page.goto('/scrap?accountId=11')
  await expect(page.getByText('已获取 10 / 31 张报废单；当前显示 10 张。')).toBeVisible()
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  await expect.poll(() => state.calls.length).toBe(2)
  await selectStore(page, '22')
  await expect(page.getByText('已获取 1 / 1 张报废单；当前显示 1 张。')).toBeVisible()
  state.release()
  await expect(page.getByRole('table', { name: '报废单据' })).not.toContainText('门店11')
  expect(state.calls).toEqual([{ account: 11, page: 1 }, { account: 11, page: 2 }, { account: 22, page: 1 }])
})

test('分页限流保留列表，手动重试后继续', async ({ page }) => {
  const state = await setup(page, { failPage: 2 })
  await page.goto('/scrap?accountId=11')
  await expect(page.getByText('已获取 10 / 31 张报废单；当前显示 10 张。')).toBeVisible()
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  await expect(page.getByText('满意堡要求暂停请求，请稍后重试')).toBeVisible()
  await expect(page.getByText('已获取 10 / 31 张报废单；当前显示 10 张。')).toBeVisible()
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  expect(state.calls).toHaveLength(2)
  await page.getByRole('button', { name: '重试加载' }).click()
  await expect(page.getByText('已获取 20 / 31 张报废单；当前显示 20 张。')).toBeVisible()
})

test('重复分页不追加，提供重新获取入口', async ({ page }) => {
  await setup(page, { duplicate: true })
  await page.goto('/scrap?accountId=11')
  await expect(page.getByText('已获取 10 / 31 张报废单；当前显示 10 张。')).toBeVisible()
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  await expect(page.getByText('报废单列表发生变化或分页不完整，请刷新后重新选择。')).toBeVisible()
  await expect(page.getByText('已获取 10 / 31 张报废单；当前显示 10 张。')).toBeVisible()
  await expect(page.getByRole('button', { name: '重新获取报废单' })).toBeVisible()
})

test('未授权账号不会发送查询，可重新选择自己的账号', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/scrap?accountId=99')
  await expect(page.getByText('该满意堡账号不存在或无权访问，请重新选择。')).toBeVisible()
  expect(state.calls).toHaveLength(0)
  await selectStore(page, '22')
  await expect(page.getByText('已获取 1 / 1 张报废单；当前显示 1 张。')).toBeVisible()
})

test('无筛选时到底后重新下滑才继续获取', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/scrap?accountId=11')
  await expect(page.getByText('已获取 10 / 31 张报废单；当前显示 10 张。')).toBeVisible()
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))))
  expect(state.calls.map(call => call.page)).toEqual([1])
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  await expect(page.getByText('已获取 20 / 31 张报废单；当前显示 20 张。')).toBeVisible()
  expect(state.calls.map(call => call.page)).toEqual([1, 2])
})

test('没有满意堡账号时显示添加入口', async ({ page }) => {
  await setup(page, { emptyAccounts: true })
  await page.goto('/scrap')
  await expect(page.getByText('请先添加满意堡账号，再获取报废单。')).toBeVisible()
  await expect(page.getByRole('button', { name: '添加账号 →' })).toBeVisible()
})

test('首屏错误可重新获取', async ({ page }) => {
  await setup(page, { failPage: 1, total: 1 })
  await page.goto('/scrap?accountId=11')
  await page.getByRole('button', { name: '重新获取报废单' }).click()
  await expect(page.getByText('已获取 1 / 1 张报废单；当前显示 1 张。')).toBeVisible()
})

test('审核中单据列表和明细中的占位零金额及单价显示横线', async ({ page }) => {
  await setup(page, { pending: true, total: 1 })
  await page.goto('/scrap?accountId=11')
  const row = page.getByRole('table', { name: '报废单据' }).getByRole('row').nth(1)
  await expect(row.getByRole('cell').nth(4)).toHaveText('审核中')
  await expect(row.getByRole('cell').nth(6)).toHaveText('-')
  await page.getByRole('button', { name: '查看明细 BF0 9000', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByLabel('报废金额合计', { exact: true })).toHaveText('合计（元）：-')
  await expect(dialog.getByRole('table', { name: '报废品类汇总' }).getByRole('row').nth(1).getByRole('cell').nth(5)).toContainText('-')
  await dialog.getByRole('tab', { name: '报废明细' }).click()
  const detail = dialog.getByRole('table', { name: '报废来源明细' }).getByRole('row').nth(1)
  await expect(detail.getByRole('cell').nth(7)).toHaveText('-')
  await expect(detail.getByRole('cell').nth(8)).toHaveText('-')
})

test('无查看单价权限时，报废列表、汇总和明细都隐藏价格', async ({ page }) => {
  await setup(page, { reference: true, total: 1, hidePrices: true })
  await page.goto('/scrap?accountId=11')
  const list = page.getByRole('table', { name: '报废单据' })
  await expect(list.getByRole('columnheader', { name: '报废金额（元）' })).toHaveCount(0)
  await page.getByRole('button', { name: '查看明细 BF0 9000', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByRole('columnheader', { name: '报废数量' })).toBeVisible()
  await expect(dialog.getByRole('columnheader', { name: '报废金额（元）' })).toHaveCount(0)
  await expect(dialog.getByLabel('报废金额合计', { exact: true })).toHaveCount(0)
  await dialog.getByRole('tab', { name: '报废明细' }).click()
  await expect(dialog.getByRole('columnheader', { name: '数量', exact: true })).toBeVisible()
  await expect(dialog.getByRole('columnheader', { name: /单价|金额/ })).toHaveCount(0)
})

test('已审核单据真实零金额仍显示0.00', async ({ page }) => {
  await setup(page, { zero: true, total: 1 })
  await page.goto('/scrap?accountId=11')
  await expect(page.getByRole('table', { name: '报废单据' }).getByRole('row').nth(1).getByRole('cell').nth(6)).toHaveText('0.00')
  await page.getByRole('button', { name: '查看明细 BF0 9000', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByLabel('报废金额合计', { exact: true })).toHaveText('合计（元）：0.00')
  await expect(dialog.getByRole('table', { name: '报废品类汇总' }).getByRole('row').nth(1).getByRole('cell').nth(5)).toHaveText('0.00')
  await dialog.getByRole('tab', { name: '报废明细' }).click()
  await expect(dialog.getByRole('table', { name: '报废来源明细' }).getByRole('row').nth(1).getByRole('cell').nth(8)).toHaveText('0.00')
})

test('报废缺价时显示物料参考单价和估算金额', async ({ page }) => {
  await setup(page, { pending: true, reference: true, total: 1 })
  await page.goto('/scrap?accountId=11')
  await page.getByRole('button', { name: '查看明细 BF0 9000', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByLabel('报废金额合计', { exact: true })).toHaveText('合计（元）：24.00')
  await expect(dialog.getByRole('table', { name: '报废品类汇总' }).getByRole('row').nth(1).getByRole('cell').nth(5)).toHaveText('24.00')
  await dialog.getByRole('tab', { name: '报废明细' }).click()
  const row = dialog.getByRole('table', { name: '报废来源明细' }).getByRole('row').nth(1)
  await expect(row.getByRole('cell').nth(7)).toHaveText('12.00')
  await expect(row.getByRole('cell').nth(8)).toHaveText('24.00')
})

test('审核中报废显示全部有价明细合计，搜索与切换页签不改变合计，重新打开按本次单据计算', async ({ page }) => {
  await setup(page, { pending: true, total: 2, lines: [
    pricedLine({ id: '1', name: '补算物料', price: '1.005', quantity: '2' }),
    pricedLine({ id: '2', name: '原价物料', price: '8', amount: '7.99' }),
    pricedLine({ id: '3', name: '缺价物料', price: null, quantity: '5', amount: '999' }),
    pricedLine({ id: '4', name: '零价物料', price: '0', quantity: '10', amount: '0' }),
  ] })
  await page.goto('/scrap?accountId=11')
  await page.getByRole('checkbox', { name: '选择报废单 BF0 9000', exact: true }).check()
  await page.getByRole('checkbox', { name: '选择报废单 BF1 9001', exact: true }).check()
  await page.getByRole('button', { name: '汇总所选报废单', exact: true }).click()
  const dialog = page.getByRole('dialog'), total = dialog.getByLabel('报废金额合计', { exact: true })
  await expect(total).toHaveText('合计（元）：20.00')
  await dialog.getByRole('tab', { name: '报废明细', exact: true }).click()
  await dialog.getByLabel('搜索报废物料', { exact: true }).fill('补算物料')
  await expect(dialog.getByRole('table', { name: '报废来源明细' }).getByRole('row')).toHaveCount(3)
  await expect(total).toHaveText('合计（元）：20.00')
  await dialog.getByRole('tab', { name: '品类汇总', exact: true }).click()
  await expect(total).toHaveText('合计（元）：20.00')
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(total).toBeVisible()
  await expect(dialog.getByRole('button', { name: '关闭', exact: true })).toBeVisible()
  await dialog.getByRole('button', { name: '关闭', exact: true }).click()
  await page.getByRole('button', { name: '查看明细 BF1 9001', exact: true }).click()
  await expect(total).toHaveText('合计（元）：10.00')
})
