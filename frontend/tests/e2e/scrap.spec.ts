import { selectStore } from './helpers/store-selection'
import { expect, test, type Page } from '@playwright/test'
import type { ScrapBill, ScrapLine, ScrapSavedRecord, ScrapSummary } from '../../src/types/scrap'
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
function scrapRows(page: Page) {
  return page.getByRole('table', { name: '报废单据' }).locator('tbody').getByRole('row')
}

async function setup(page: Page, options: { ai?: boolean; dates?: string[]; total?: number; failPage?: number; duplicate?: boolean; delayPage?: number; summaryFail?: boolean; emptyAccounts?: boolean; pending?: boolean; zero?: boolean; reference?: boolean; lines?: ScrapLine[]; hidePrices?: boolean; debug?: boolean } = {}) {
  if (options.debug) await page.addInitScript(() => localStorage.setItem('wallace-whocool:show-debug:3', 'true'))
  const calls: { account: number; page: number }[] = [], summaries: { account: number; ids: string[] }[] = []
  const dateQueries: string[] = []
  const records = new Map<number, { info: ScrapSavedRecord; summary: ScrapSummary }[]>()
  let release = () => {}, failed = false, summaryFailed = false
  const gate = new Promise<void>(resolve => { release = resolve })
  function fixtureBill(index: number, account: number) {
    const value = bill(index, account)
    return { ...value, billDate: options.dates?.[index] ?? value.billDate }
  }
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const url = new URL(route.request().url()), path = url.pathname.replace('/api', '')
    if (path === '/auth/me') return route.fulfill({ json: { id: 3, username: 'member', roles: [options.debug ? 'SUPER_ADMIN' : 'USER'], superAdmin: options.debug ?? false, permissions: ['scrap:access', ...(options.hidePrices ? [] : ['goods:price:view']),
      ...(options.ai ? ['ai:use', 'inventory:access', 'sales:access', 'marinade:access'] : [])], directPermissions: [], enabled: true } })
    if (path === '/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === '/manyibao-accounts') return route.fulfill({ json: { items: options.emptyAccounts ? [] : accounts, total: options.emptyAccounts ? 0 : 2 } })
    const query = path.match(/^\/manyibao-accounts\/(\d+)\/scrap\/query$/)
    if (query) {
      const account = Number(query[1]), current = Number(url.searchParams.get('page'))
      expect(route.request().method()).toBe('POST')
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      calls.push({ account, page: current })
      const month = url.searchParams.get('month'), start = url.searchParams.get('startDate'), end = url.searchParams.get('endDate')
      if (month || start || end) dateQueries.push(url.searchParams.toString())
      if (account === 11 && current === options.delayPage) await gate
      if (current === options.failPage && !failed) { failed = true; return route.fulfill({ status: 429, json: { message: '满意堡要求暂停请求，请稍后重试' } }) }
      const all = Array.from({ length: account === 11 ? options.total ?? 31 : 1 }, (_, index) => ({ ...fixtureBill(index, account),
        ...(options.pending ? { status: 'approving', amount: '0.0000' } : options.zero ? { amount: '0.0000' } : {}) }))
      const matches = all.filter(({ billDate }) => (!month || billDate.startsWith(month + '-'))
        && (!start || billDate >= start) && (!end || billDate <= end))
      const items = matches.slice((current - 1) * 10, current * 10)
      if (options.duplicate && current === 2) items[0] = bill(0, account)
      return route.fulfill({ json: { items, total: matches.length, page: current, size: 10 } })
    }
    if (path === '/manyibao-accounts/11/scrap/records/1/analysis/stream') {
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      expect(url.searchParams.get('version')).toBe('0')
      const result = {
        facts: { period: '2026-10-29 至 2026-10-29', topic: '报废分析',
          metrics: [{ label: '所选单据', value: 1 }, { label: '已通过单据', value: 1 }, { label: '状态物料组', value: 1 },
            { label: '同期销售记录', value: 1 }, { label: '异常高值组', value: 1 }],
          details: ['督导审批通过 · 鸡米花，报废 1份，同期耗用 0.5份，报废率 200%（异常高值）'] },
        amountReview: ['鸡米花（份）：0 元'],
        analysis: url.searchParams.has('conversationId') ? '请核对配方和报废单' : '所选报废量超过同期理论耗用',
        conversationId: 'scrap-session', retryable: false,
      }
      return route.fulfill({ contentType: 'text/event-stream', body: `event:done\ndata:${JSON.stringify(result)}\n\n` })
    }
    const recordRoute = path.match(/^\/manyibao-accounts\/(\d+)\/scrap\/records(?:\/(\d+)(?:\/name)?)?$/)
    if (recordRoute) {
      const account = Number(recordRoute[1]), list = records.get(account) ?? []
      if (!recordRoute[2]) {
        const current = Number(url.searchParams.get('page'))
        return route.fulfill({ json: { items: list.slice((current - 1) * 10, current * 10).map(entry => entry.info),
          total: list.length, page: current, size: 10 } })
      }
      const record = list.find(entry => entry.info.id === Number(recordRoute[2]))
      if (!record) return route.fulfill({ status: 404 })
      if (route.request().method() === 'PATCH') {
        const { name, version } = route.request().postDataJSON()
        expect(version).toBe(record.info.version)
        record.info = { ...record.info, name, version: version + 1 }
        return route.fulfill({ json: record.info })
      }
      if (route.request().method() === 'DELETE') {
        records.set(account, list.filter(entry => entry !== record))
        return route.fulfill({ status: 204 })
      }
      return route.fulfill({ json: record.summary })
    }
    const summary = path.match(/^\/manyibao-accounts\/(\d+)\/scrap\/summary$/)
    if (summary) {
      const account = Number(summary[1]), ids = route.request().postDataJSON().billIds as string[]
      summaries.push({ account, ids })
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      if (options.summaryFail && !summaryFailed) { summaryFailed = true; return route.fulfill({ status: 502, json: { message: '报废明细获取失败' } }) }
      const result: ScrapSummary = { billCount: ids.length, lineCount: ids.length, cachedCount: 0, fetchedCount: ids.length,
        goods: [{ materialId: '110', code: '21003', name: '鸡米花', unit: '份', quantity: String(ids.length), amount: options.reference ? '24.00' : options.zero ? '0.00' : null, missingAmountLines: options.zero || options.reference ? 0 : 1 }],
        sources: ids.map(id => ({ info: { ...fixtureBill(Number(id) - 9000, account), ...(options.pending ? { status: 'approving' } : {}) }, fetchedAt: '2026-10-29T10:00:00+08:00', previouslyCached: false,
          lines: options.lines ?? [{ id: '99', materialId: '110', code: '21003', name: '鸡米花', unit: '份', quantity: options.reference ? '2' : '1', price: options.reference ? '12.00' : options.pending ? null : options.zero ? '0.00' : '0.0417', amount: options.reference ? '24.00' : options.pending ? null : options.zero ? '0.00' : null }] })) }
      if (url.searchParams.get('save') === 'true' && !options.pending) {
        const list = records.get(account) ?? []
        const dates = [...new Set(result.sources.map(source => source.info.billDate))].sort()
        const startDate = dates[0]!, endDate = dates.at(-1)!
        const range = startDate === endDate ? startDate : startDate + ' 至 ' + endDate
        records.set(account, [{ info: { id: summaries.length, name: `门店${account} ${range} 报废`, version: 0,
          savedAt: '2026-10-30T12:00:00+08:00', startDate, endDate, orderCount: result.billCount, lineCount: result.lineCount,
          billDates: dates }, summary: result }, ...list])
      }
      return route.fulfill({ json: result })
    }
    return route.fulfill({ status: 404, json: { message: path } })
  })
  return { calls, summaries, release, dateQueries }
}

test('我的报废默认打开，可在手机和桌面查看、重命名和删除已保存记录', async ({ page }) => {
  const { calls, summaries } = await setup(page, { total: 1 })
  await page.goto('/scrap?accountId=11')
  const history = page.getByRole('tabpanel', { name: '我的报废' })
  await expect(history.getByText('当前门店暂无报废记录')).toBeVisible()
  expect(calls).toEqual([])
  await history.getByRole('button', { name: '前往报废' }).click()
  await page.getByRole('button', { name: '高级模式', exact: true }).click()
  await page.getByRole('button', { name: '查看明细 BF0 9000', exact: true }).click()
  const detail = page.getByRole('dialog', { name: 'BF0 · 报废明细' })
  await expect(detail.getByText('鸡米花')).toBeVisible()
  await expect(detail.getByRole('tab', { name: '报废明细', exact: true })).toHaveCount(0)
  await detail.getByRole('button', { name: '关闭', exact: true }).click()
  await page.getByRole('tab', { name: '我的报废', exact: true }).click()
  const table = history.getByRole('table', { name: '报废记录' })
  await expect(table.getByRole('row')).toHaveCount(2)
  await page.reload()
  const row = table.getByRole('row').nth(1)
  await expect(row).toContainText('2026-10-29')
  await page.setViewportSize({ width: 360, height: 800 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(360)
  await row.getByRole('button', { name: '查看记录' }).click()
  const saved = page.getByRole('dialog', { name: '门店11 2026-10-29 报废' })
  await expect(saved.getByText('鸡米花')).toBeVisible()
  await saved.getByRole('button', { name: '关闭', exact: true }).click()
  expect(summaries).toEqual([{ account: 11, ids: ['9000'] }])
  await row.getByRole('button', { name: /^重命名报废 / }).click()
  await row.getByRole('textbox', { name: '报废名称' }).fill('月末报废')
  await row.getByRole('button', { name: '保存名称' }).click()
  await expect(row).toContainText('月末报废')
  await selectStore(page, '22')
  await expect(history.getByText('当前门店暂无报废记录')).toBeVisible()
  await selectStore(page, '11')
  await expect(row).toContainText('月末报废')
  await row.getByRole('button', { name: '删除', exact: true }).click()
  await page.getByRole('dialog', { name: '删除报废记录' }).getByRole('button', { name: '删除', exact: true }).click()
  await expect(history.getByText('当前门店暂无报废记录')).toBeVisible()
})

for (const width of [1280, 360]) {
  test(`报废简单模式在 ${width}px 按日期汇总多页并写入我的报废`, async ({ page }) => {
    await page.setViewportSize({ width, height: 850 })
    const state = await setup(page, { total: 12, dates: Array<string>(12).fill('2026-10-28') })
    await page.goto('/scrap?accountId=11&view=fetch')
    const confirm = page.getByRole('button', { name: '确定', exact: true })
    const advanced = page.getByRole('button', { name: '高级模式', exact: true })
    await expect(confirm).toBeDisabled()
    await page.getByRole('button', { name: '选择报废日期，请选择日期' }).click()
    const picker = page.getByRole('dialog', { name: '报废日期选择器' })
    await picker.locator('.el-month-table td').nth(9).click()
    expect(state.calls).toEqual([])
    const confirmBox = (await confirm.boundingBox())!
    const advancedBox = (await advanced.boundingBox())!
    expect(advancedBox.y).toBeCloseTo(confirmBox.y, 0)
    expect(advancedBox.x).toBeGreaterThan(confirmBox.x + confirmBox.width)
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    await confirm.click()
    const result = page.getByRole('dialog', { name: '报废汇总', exact: true })
    await expect(result.getByRole('table', { name: '报废品类汇总' })).toBeVisible()
    expect(state.dateQueries).toEqual([1, 2].map(page => `page=${page}&startDate=2026-10-01&endDate=2026-10-31`))
    expect(state.summaries).toEqual([{ account: 11, ids: Array.from({ length: 12 }, (_, index) => String(9000 + index)) }])
    await result.getByRole('button', { name: '关闭', exact: true }).click()
    await page.getByRole('tab', { name: '我的报废', exact: true }).click()
    await expect(page.getByRole('table', { name: '报废记录' })).toContainText('2026-10-28')
    await page.getByRole('tab', { name: '报废', exact: true }).click()
    await advanced.click()
    const date = page.getByRole('button', { name: '选择报废日期，全部日期' })
    const back = page.getByRole('button', { name: '返回简单模式', exact: true })
    await expect(back).toBeVisible()
    const dateBox = (await date.boundingBox())!
    const backBox = (await back.boundingBox())!
    expect(backBox.y).toBeCloseTo(dateBox.y, 0)
    expect(backBox.x).toBeGreaterThan(dateBox.x + dateBox.width)
    await back.click()
    await expect(advanced).toBeVisible()
  })
}

test('按报废日期排列列，月份筛选重新分页，清除日期恢复全部', async ({ page }) => {
  await page.setViewportSize({ width: 1099, height: 901 })
  const state = await setup(page)
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await expect(scrapRows(page)).toHaveCount(10)
  expect(state.calls.map(call => call.page)).toEqual([1])
  for (const text of ['BF0', '2026-10-29', '督导审批通过', '1.01'])
    await expect(page.getByRole('table', { name: '报废单据' }).getByRole('row').nth(1)).toContainText(text)
  const table = page.getByRole('table', { name: '报废单据' })
  await expect(table.getByRole('columnheader')).toHaveText(['', '报废日期', '报废单号', '单据状态', '报废原因', '报废金额（元）', '物料明细'])
  await expect(scrapRows(page).first().getByRole('cell').nth(1)).toHaveText('2026-10-29')
  await expect(scrapRows(page).first().getByRole('cell').nth(2)).toHaveText('BF0')
  await expect(page.getByRole('searchbox', { name: '搜索报废单' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '重置筛选' })).toHaveCount(0)
  expect(await table.evaluate(element => element.scrollWidth <= element.parentElement!.clientWidth)).toBe(true)
  const dateTrigger = page.getByRole('button', { name: '选择报废日期，全部日期' })
  await page.getByRole('checkbox', { name: '选择报废单 BF0 9000', exact: true }).check()
  await dateTrigger.click()
  const picker = page.getByRole('dialog', { name: '报废日期选择器' })
  await expect(picker.getByRole('button', { name: '按月' })).toHaveAttribute('aria-pressed', 'true')
  await picker.locator('.el-month-table td').filter({ hasText: /^\s*(九月|Sep)\s*$/ }).click()
  await expect(page.getByRole('button', { name: '选择报废日期，2026年09月' })).toBeVisible()
  await expect(scrapRows(page)).toHaveCount(10)
  await expect(page.getByText('（1 张在当前筛选外）')).toBeVisible()
  await page.getByRole('button', { name: '汇总所选报废单' }).click()
  const summary = page.getByRole('dialog', { name: '报废汇总' })
  await expect(summary).toBeVisible()
  await expect.poll(() => state.summaries.map(call => call.ids)).toEqual([['9000']])
  await summary.getByRole('button', { name: '关闭', exact: true }).click()
  const loadState = page.getByTestId('scrap-load-state')
  await expect(loadState).toHaveText('向下滚动加载下一页')
  await loadState.scrollIntoViewIfNeeded()
  await page.mouse.wheel(0, 100)
  await expect(scrapRows(page)).toHaveCount(20)
  expect(state.dateQueries).toEqual(['page=1&month=2026-09', 'page=2&month=2026-09'])
  await page.getByRole('button', { name: '选择报废日期，2026年09月' }).click()
  await picker.getByRole('button', { name: '清除日期' }).click()
  await expect(scrapRows(page)).toHaveCount(10)
  expect(state.calls.map(call => call.page)).toEqual([1, 1, 2, 1])
})

test('手机可从日历选择报废日期范围并恢复无日期筛选', async ({ page }) => {
  const state = await setup(page, { total: 2 })
  await page.setViewportSize({ width: 360, height: 800 })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await expect(scrapRows(page)).toHaveCount(2)
  await page.getByRole('button', { name: '选择报废日期，全部日期' }).click()
  const picker = page.getByRole('dialog', { name: '报废日期选择器' })
  await picker.getByRole('button', { name: '按日' }).click()
  const calendar = picker.locator('.el-date-range-picker')
  await expect(calendar).toBeVisible()
  await expect.poll(async () => {
    const bounds = await calendar.boundingBox()
    return Boolean(bounds && bounds.x >= 0 && bounds.x + bounds.width <= 360)
  }).toBe(true)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(360)
  const days = calendar.locator('.is-left td.available')
  await days.getByText('28', { exact: true }).click()
  await days.getByText('29', { exact: true }).click()
  await expect(scrapRows(page)).toHaveCount(1)
  await expect(page.getByTestId('scrap-load-state')).toHaveText('已到底部')
  await expect(page.getByText(/已获取 \d+ \/ \d+ 张报废单/)).toHaveCount(0)
  const date = scrapRows(page).getByRole('cell').nth(1)
  const billNo = scrapRows(page).getByRole('cell').nth(2)
  await expect(date).toHaveText('2026-10-29')
  await expect(billNo).toHaveText('BF0')
  const dateBounds = (await date.boundingBox())!
  expect(dateBounds.y + dateBounds.height).toBeLessThanOrEqual((await billNo.boundingBox())!.y)
  await expect(scrapRows(page).locator('[data-label="门店"]')).toHaveCount(0)
  expect(state.dateQueries).toEqual(['page=1&startDate=2026-10-28&endDate=2026-10-29'])
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(360)
  await page.getByRole('button', { name: '选择报废日期，2026-10-28 至 2026-10-29' }).click()
  await picker.getByRole('button', { name: '清除日期' }).click()
  await expect(scrapRows(page)).toHaveCount(2)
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
    await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
    await expect(scrapRows(page)).toHaveCount(count)
    await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
    await expect(page.getByTestId('scrap-load-state')).toHaveText(count === total ? '已到底部' : '向下滚动加载下一页')
    await expect(page.getByText(/已获取 \d+ \/ \d+ 张报废单/)).toHaveCount(0)
    expect(calls.map(call => call.page)).toEqual(Array.from({ length: Math.max(1, Math.ceil(count / 10)) }, (_, i) => i + 1))
  })
}

test('本月未加载完也最多自动加载五页，之后需在底部重新下滑', async ({ page }) => {
  const { calls } = await setup(page, { total: 81, dates: Array.from({ length: 81 }, () => '2026-10-01') })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await expect(scrapRows(page)).toHaveCount(50)
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
  expect(calls.map(call => call.page)).toEqual([1, 2, 3, 4, 5])
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))))
  expect(calls.map(call => call.page)).toEqual([1, 2, 3, 4, 5])
  await page.mouse.wheel(0, 100)
  await expect(scrapRows(page)).toHaveCount(60)
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
  expect(calls.map(call => call.page)).toEqual([1, 2, 3, 4, 5, 6])
  await page.reload()
  await expect(scrapRows(page)).toHaveCount(50)
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
  expect(calls.slice(-5).map(call => call.page)).toEqual([1, 2, 3, 4, 5])
  expect(calls).toHaveLength(11)
})

test('月内连续加载时切换账号会停止旧账号后续请求', async ({ page }) => {
  const { calls, release } = await setup(page, { total: 51, dates: Array.from({ length: 51 }, () => '2026-10-01'), delayPage: 2 })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await expect.poll(() => calls.length).toBe(2)
  await selectStore(page, '22')
  await expect(scrapRows(page)).toHaveCount(1)
  release()
  await expect(page).toHaveURL(/accountId=22/)
  expect(calls).toEqual([{ account: 11, page: 1 }, { account: 11, page: 2 }, { account: 22, page: 1 }])
})

test('跨筛选保留所选单据，明细支持重试并明确显示缺失金额', async ({ page }) => {
  const state = await setup(page, { total: 2, summaryFail: true, debug: true })
  await page.setViewportSize({ width: 360, height: 800 })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  const records = page.getByRole('table', { name: '报废单据' })
  await expect(records.getByRole('checkbox', { name: '选择报废单 BF0 9000', exact: true })).toBeVisible()
  expect(await records.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await page.getByRole('checkbox', { name: '选择报废单 BF0 9000', exact: true }).check()
  await page.getByRole('button', { name: '选择报废日期，全部日期' }).click()
  const picker = page.getByRole('dialog', { name: '报废日期选择器' })
  await picker.locator('.el-month-table td').nth(8).click()
  await expect(picker).toBeHidden()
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
  await expect(scrapRows(page)).toHaveCount(1)
  await expect(page.getByRole('button', { name: '汇总所选报废单' })).toBeDisabled()
})

test('切换门店丢弃迟到分页，新账号只获取一页', async ({ page }) => {
  const state = await setup(page, { delayPage: 2 })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await expect(scrapRows(page)).toHaveCount(10)
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  await expect.poll(() => state.calls.length).toBe(2)
  await selectStore(page, '22')
  await expect(scrapRows(page)).toHaveCount(1)
  state.release()
  await expect(page).toHaveURL(/accountId=22/)
  expect(state.calls).toEqual([{ account: 11, page: 1 }, { account: 11, page: 2 }, { account: 22, page: 1 }])
})

test('分页限流保留列表，手动重试后继续', async ({ page }) => {
  const state = await setup(page, { failPage: 2 })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await expect(scrapRows(page)).toHaveCount(10)
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  await expect(page.getByText('满意堡要求暂停请求，请稍后重试')).toBeVisible()
  await expect(scrapRows(page)).toHaveCount(10)
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  expect(state.calls).toHaveLength(2)
  await page.getByRole('button', { name: '重试加载' }).click()
  await expect(scrapRows(page)).toHaveCount(20)
})

test('重复分页不追加，提供重新获取入口', async ({ page }) => {
  await setup(page, { duplicate: true })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await expect(scrapRows(page)).toHaveCount(10)
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  await expect(page.getByText('报废单列表发生变化或分页不完整，请刷新后重新选择。')).toBeVisible()
  await expect(scrapRows(page)).toHaveCount(10)
  await expect(page.getByRole('button', { name: '重新获取报废单' })).toBeVisible()
})

test('未授权账号不会发送查询，可重新选择自己的账号', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/scrap?accountId=99&view=fetch&mode=advanced')
  await expect(page.getByText('该满意堡账号不存在或无权访问，请重新选择。')).toBeVisible()
  expect(state.calls).toHaveLength(0)
  await selectStore(page, '22')
  await expect(scrapRows(page)).toHaveCount(1)
})

test('无筛选时到底后重新下滑才继续获取', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await expect(scrapRows(page)).toHaveCount(10)
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))))
  expect(state.calls.map(call => call.page)).toEqual([1])
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 10000)
  await expect(scrapRows(page)).toHaveCount(20)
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
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await page.getByRole('button', { name: '重新获取报废单' }).click()
  await expect(scrapRows(page)).toHaveCount(1)
})

test('审核中单据列表和明细中的占位零金额及单价显示横线', async ({ page }) => {
  await setup(page, { pending: true, total: 1, debug: true })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  const row = page.getByRole('table', { name: '报废单据' }).getByRole('row').nth(1)
  await expect(row.locator('[data-label="单据状态"]')).toHaveText('审核中')
  await expect(row.locator('[data-label="报废金额（元）"]')).toHaveText('-')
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
  await setup(page, { reference: true, total: 1, hidePrices: true, debug: true })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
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
  await setup(page, { zero: true, total: 1, debug: true })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
  await expect(scrapRows(page).first().locator('[data-label="报废金额（元）"]')).toHaveText('0.00')
  await page.getByRole('button', { name: '查看明细 BF0 9000', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByLabel('报废金额合计', { exact: true })).toHaveText('合计（元）：0.00')
  await expect(dialog.getByRole('table', { name: '报废品类汇总' }).getByRole('row').nth(1).getByRole('cell').nth(5)).toHaveText('0.00')
  await dialog.getByRole('tab', { name: '报废明细' }).click()
  await expect(dialog.getByRole('table', { name: '报废来源明细' }).getByRole('row').nth(1).getByRole('cell').nth(8)).toHaveText('0.00')
})

test('报废缺价时显示物料参考单价和估算金额', async ({ page }) => {
  await setup(page, { pending: true, reference: true, total: 1, debug: true })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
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
  await setup(page, { pending: true, total: 2, debug: true, lines: [
    pricedLine({ id: '1', name: '补算物料', price: '1.005', quantity: '2' }),
    pricedLine({ id: '2', name: '原价物料', price: '8', amount: '7.99' }),
    pricedLine({ id: '3', name: '缺价物料', price: null, quantity: '5', amount: '999' }),
    pricedLine({ id: '4', name: '零价物料', price: '0', quantity: '10', amount: '0' }),
  ] })
  await page.goto('/scrap?accountId=11&view=fetch&mode=advanced')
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

for (const width of [1280, 320]) {
  test(`已保存报废分析、金额权限和助手追问（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 800 })
    await setup(page, { total: 1, ai: true, zero: true, hidePrices: width === 320 })
    await page.goto('/scrap?accountId=11')
    await page.getByRole('button', { name: '前往报废' }).click()
    await page.getByRole('button', { name: '高级模式', exact: true }).click()
    await page.getByRole('button', { name: '查看明细 BF0 9000', exact: true }).click()
    const live = page.getByRole('dialog', { name: 'BF0 · 报废明细' })
    await expect(live.getByText('鸡米花')).toBeVisible()
    await expect(live.getByText('AI 分析')).toHaveCount(0)
    await live.getByRole('button', { name: '关闭', exact: true }).click()
    await page.getByRole('tab', { name: '我的报废', exact: true }).click()
    await page.getByRole('button', { name: '查看记录' }).click()
    const saved = page.getByRole('dialog', { name: '门店11 2026-10-29 报废' })
    await saved.getByRole('button', { name: 'AI 分析' }).click()
    const dialog = page.getByRole('dialog', { name: '报废分析', exact: true })
    await dialog.getByRole('button', { name: '开始分析' }).click()
    await expect(dialog).toContainText('报废率 200%')
    if (width === 320) await expect(dialog).not.toContainText('报废金额复核')
    else {
      await dialog.getByText('报废金额复核').click()
      await expect(dialog.getByText('鸡米花（份）：0 元')).toBeVisible()
    }
    await page.screenshot({ path: info.outputPath('scrap-analysis.png'), animations: 'disabled' })
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await dialog.getByRole('button', { name: '关闭', exact: true }).last().click()
    await expect(dialog).toBeHidden()
    await saved.getByRole('button', { name: '关闭', exact: true }).click()
    await page.getByRole('button', { name: 'AI 助手' }).click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    await expect(drawer.getByRole('button', { name: '报废分析' })).toHaveAttribute('aria-pressed', 'true')
    await drawer.getByText('门店11 2026-10-29 报废').click()
    await drawer.getByRole('button', { name: '开始分析' }).click()
    await drawer.getByRole('button', { name: '追问核对步骤' }).click()
    await expect(drawer).toContainText('请核对配方和报废单')
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('scrap-assistant.png'), animations: 'disabled' })
  })
}
