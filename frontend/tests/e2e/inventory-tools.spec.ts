import { expect, test, type Locator, type Page } from '@playwright/test'
import { selectStore, storeSelector } from './helpers/store-selection'
import { dateTrigger, enterCalendarRange, openCalendar } from './helpers/calendar-date-picker'
import ExcelJS from 'exceljs'
import { calculateInventoryRow } from '../../src/utils/inventory-calculator'
import { prepareInventoryImport, type ImportSource } from '../../src/utils/inventory-import'
import type { InventoryLedger } from '../../src/types/inventory'
import type { DemandDelivery, DemandSummary } from '../../src/types/demand'
import type { SalesReport } from '../../src/types/sales'
import type { ScrapBill, ScrapSummary } from '../../src/types/scrap'

test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-10-25T04:00:00Z'))
})

const ledgerId = '00000000-0000-4000-8000-000000001100'
const path = `/inventory/accounts/11/ledgers/${ledgerId}`
const now = '2026-11-01T10:00:00Z'
function ledgerFixture(): InventoryLedger {
  return {
    id: ledgerId, accountId: 11, documentId: 1100, version: 0, name: '十月盘点台账',
    inventoryDate: '2026-09-30', module: '盘点', createdAt: now, updatedAt: now, period: '2026-10',
    info: { remoteId: '900', storeId: '11', storeName: '门店A', orgCode: 'ORG', busiDate: '2026-09-30', billNo: 'INV-1', status: '' },
    rows: [
      ['M1', '鸡肉', '千克'], ['M2', '餐盒', '盒'], ['001', '调味料', '盒'], ['M3', '油', '升'],
    ].map(([code, name, unit], index) => {
      const source = { index, code: code!, name: name!, unit: unit!, factQty: '100', theryQty: null, adjustedQty: null, accQty: null }
      const inputs = { C: index === 2 ? '3' : '9', E: '8', G: '6', I: '1', K: '0', L: '2', O: '3.5' }
      return { source, inputs, calculated: calculateInventoryRow(source, inputs) }
    }),
  }
}
const stock: ImportSource[] = [
  { code: 'M1', name: '鸡肉', unit: '克', quantity: '1500', issueLines: 0 },
  { code: 'M1', name: '鸡肉', unit: '千克', quantity: '0.5', issueLines: 0 },
  { code: 'M2', name: '餐盒', unit: '袋', quantity: '3', issueLines: 0 },
  { code: '001', name: '调味料', unit: '盒', quantity: '0', issueLines: 0 },
  { code: 'M3', name: '油', unit: '升', quantity: null, issueLines: 1 },
  { code: '999', name: '外部物料', unit: '盒', quantity: '7', issueLines: 0 },
]
const summary: DemandSummary = {
  orderCount: 1, deliveryCount: 2, lineCount: 6, cachedCount: 2, fetchedCount: 0,
  stock: stock.map(row => ({ ...row, issueLines: row.issueLines || 0 })), goods: [{
    code: 'DELIVERY-X', name: '未匹配货物', specification: '', unit: '箱', quantity: '2', missingQuantityLines: 0,
    mapping: { materialCode: '', materialName: '', standardUnit: '', factor: null, conversionUnit: '', quantity: null, status: '配送编码未匹配' },
    price: null, amount: null, priceVaries: false, unitPrice: null,
  }], sources: [],
}
const report: SalesReport = {
  record: { id: 'sales-1', startDate: '2026-10-01', endDate: '2026-10-31', fetchedAt: now, lineCount: 2, name: '', version: 0 },
  rows: [{ code: 'M1', name: '菜单鸡肉', quantity: '999' }],
  usage: {
    materials: [
      { code: 'M1', name: '鸡肉', unit: '千克', quantity: '2.12345678915' },
      { code: 'M2', name: '餐盒', unit: '盒', quantity: '0' },
    ], details: [], categories: [{ label: '排除类别', rows: [{ code: 'P1', name: '赠品', quantity: '2' }] }],
    issues: [{ code: 'P2', name: '缺配方商品', quantity: '1', reason: '未维护配方' }],
  }, rawResponseJson: '{}',
}
function delivery(index: number, count: number): DemandDelivery {
  return { id: 'D' + index, storeId: '11', storeName: '门店A', billNo: 'PS-' + index,
    upBillNo: index < 2 || (count > 30 && index === 30) ? 'YH-ONE' : 'YH-' + String(index).padStart(3, '0'),
    deliverDate: '2026-10-02', supplierId: 'S1', supplierName: '供应商A', billType: '配送' }
}
const scrapSummary: ScrapSummary = {
  billCount: 2, lineCount: 5, cachedCount: 1, fetchedCount: 1, sources: [],
  goods: [
    ['M1', '鸡肉', '克', '200'], ['M1', '鸡肉', '千克', '0.3'], ['M2', '餐盒', '袋', '3'], ['001', '调味料', '盒', '0'], ['999', '外部物料', '盒', '7'],
  ].map(([code, name, unit, quantity], index) => ({ materialId: String(index), code: code!, name: name!, unit: unit!, quantity: quantity!, amount: null, missingAmountLines: 1 })),
}
function scrapBill(index: number): ScrapBill {
  return { id: String(900 + index), storeId: '11', storeName: '门店A', billNo: 'BF-' + String(index).padStart(3, '0'), billDate: '2026-10-02', status: index === 0 ? 'approving' : 'approved', reason: '原料损耗', amount: null }
}
async function setup(page: Page, options: { historyCount?: number; failHistoryOnce?: boolean; failHistoryDetailOnce?: boolean; delayHistoryDetail?: boolean; orderCount?: number; deliveryDates?: string[]; badPage?: number; delaySummary?: boolean; delaySales?: boolean; failSummaryOnce?: boolean; scrapCount?: number; scrapDates?: string[]; badScrapPage?: number; delayScrapPage?: number; delayScrap?: boolean; failScrapOnce?: boolean; emptyScrap?: boolean } = {}) {
  let ledger = ledgerFixture(), failSummary = options.failSummaryOnce
  let failScrap = options.failScrapOnce
  let failHistory = options.failHistoryOnce, failHistoryDetail = options.failHistoryDetailOnce
  const historyQueries: number[] = [], historyReads: string[] = []
  let release!: () => void
  const gate = new Promise<void>(resolve => { release = resolve })
  const queries: number[] = [], summaries: string[][] = [], sales: { startDate: string; endDate: string }[] = []
  const scrapQueries: number[] = [], scrapSelections: string[][] = []
  const saves: unknown[] = []
  const account = { id: 11, username: 'store-a', storeName: '门店A', remark: '', createdAt: now, updatedAt: now }
  const otherAccount = { ...account, id: 22, username: 'store-b', storeName: '门店B' }
  await page.context().route(/^https?:\/\/[^/]+\/api\//, async route => {
    const request = route.request(), url = new URL(request.url()), endpoint = url.pathname.replace('/api', '')
    if (endpoint === '/auth/me') return route.fulfill({ json: { id: 3, username: 'member@example.com', roles: ['USER'], permissions: ['inventory:access', 'demand:access', 'sales:access', 'scrap:access', 'goods:price:view'], directPermissions: [], superAdmin: false, enabled: true, createdAt: now } })
    if (endpoint === '/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (endpoint === '/manyibao-accounts/11') return route.fulfill({ json: account })
    if (endpoint === '/manyibao-accounts') return route.fulfill({ json: { items: [account, otherAccount], total: 2 } })
    if (endpoint === `/manyibao-accounts/11/inventory/ledgers/${ledgerId}`) {
      if (request.method() === 'PUT') {
        const body = request.postDataJSON()
        expect(body.version).toBe(ledger.version)
        saves.push(body)
        ledger = { ...ledger, version: ledger.version + 1, rows: ledger.rows.map(row => ({ ...row, inputs: body.inputs[row.source.index] || {}, calculated: calculateInventoryRow(row.source, body.inputs[row.source.index] || {}) })) }
      }
      return route.fulfill({ json: ledger })
    }
    if (endpoint === '/manyibao-accounts/11/demand/query') {
      expect(url.searchParams.get('source')).toBe('driver')
      const pageNumber = Number(url.searchParams.get('page')), count = options.orderCount ?? 3
      queries.push(pageNumber)
      const month = url.searchParams.get('month')
      const start = url.searchParams.get('startDate'), end = url.searchParams.get('endDate')
      const filtered = Array.from({ length: count }, (_, index) => {
        const row = delivery(index, count)
        return { ...row, deliverDate: options.deliveryDates?.[index] ?? row.deliverDate }
      }).filter(row => (!month || row.deliverDate.startsWith(month + '-'))
        && (!start || row.deliverDate >= start) && (!end || row.deliverDate <= end))
      const items = filtered.slice((pageNumber - 1) * 30, pageNumber * 30)
      if (pageNumber === options.badPage && items.length) items[0] = delivery(0, count)
      return route.fulfill({ json: { items, total: filtered.length, page: pageNumber, size: 30 } })
    }
    if (endpoint === '/manyibao-accounts/11/demand/summary') {
      summaries.push(request.postDataJSON().deliveryIds)
      if (options.delaySummary) await gate
      if (failSummary) { failSummary = false; return route.fulfill({ status: 422, json: { message: '要货汇总失败，请重试' } }) }
      return route.fulfill({ json: summary }).catch(() => {})
    }
    if (endpoint === '/manyibao-accounts/11/sales') {
      const pageNumber = Number(url.searchParams.get('page'))
      historyQueries.push(pageNumber)
      if (failHistory) { failHistory = false; return route.fulfill({ status: 503, json: { message: '销售历史暂不可用' } }) }
      const all = Array.from({ length: options.historyCount ?? 2 }, (_, i) => ({ ...report.record,
        id: `saved-${i}`, name: `已保存销售${i}`, startDate: '2026-09-01', endDate: '2026-09-30' }))
      return route.fulfill({ json: { items: all.slice((pageNumber - 1) * 10, pageNumber * 10), total: all.length, page: pageNumber, size: 10 } })
    }
    if (endpoint.startsWith('/manyibao-accounts/11/sales/') && request.method() === 'GET') {
      const id = endpoint.split('/').at(-1)!
      historyReads.push(id)
      if (options.delayHistoryDetail) await gate
      if (failHistoryDetail) { failHistoryDetail = false; return route.fulfill({ status: 503, json: { message: '销售记录读取失败' } }) }
      return route.fulfill({ json: { ...report, record: { ...report.record, id, startDate: '2026-09-01', endDate: '2026-09-30' } } }).catch(() => {})
    }
    if (endpoint === '/manyibao-accounts/11/sales/query') {
      sales.push(request.postDataJSON())
      if (options.delaySales) await gate
      return route.fulfill({ json: report }).catch(() => {})
    }
    if (endpoint === '/manyibao-accounts/11/scrap/query') {
      const pageNumber = Number(url.searchParams.get('page')), count = options.scrapCount ?? 12
      scrapQueries.push(pageNumber)
      if (pageNumber === options.delayScrapPage) await gate
      const month = url.searchParams.get('month')
      const start = url.searchParams.get('startDate'), end = url.searchParams.get('endDate')
      const matches = Array.from({ length: count }, (_, index) => {
        const bill = scrapBill(index)
        return { ...bill, billDate: options.scrapDates?.[index] ?? bill.billDate }
      }).filter(({ billDate }) => (!month || billDate.startsWith(month + '-'))
        && (!start || billDate >= start) && (!end || billDate <= end))
      const items = matches.slice((pageNumber - 1) * 10, pageNumber * 10)
      if (pageNumber === options.badScrapPage && items.length) items[0] = scrapBill(0)
      return route.fulfill({ json: { items, total: matches.length, page: pageNumber, size: 10 } })
    }
    if (endpoint === '/manyibao-accounts/11/scrap/summary') {
      scrapSelections.push(request.postDataJSON().billIds)
      if (options.delayScrap) await gate
      if (failScrap) { failScrap = false; return route.fulfill({ status: 422, json: { message: '报废汇总失败，请重试' } }) }
      return route.fulfill({ json: options.emptyScrap ? { ...scrapSummary, goods: [] } : scrapSummary }).catch(() => {})
    }
    return route.fulfill({ status: 404, json: { message: '测试未定义的请求：' + endpoint } })
  })
  await page.goto(path)
  await expect(page.getByRole('table', { name: '盘点台账', exact: true }).or(page.getByRole('region', { name: '盘点台账物料' }))).toBeVisible()
  return { queries, summaries, sales, saves, release, scrapQueries, scrapSelections, historyQueries, historyReads, ledger: () => ledger }
}
const cell = (page: Page, index: number, column: string) => page.locator(`input[data-row="${index}"][data-column="${column}"]`)
async function openImport(page: Page, kind: 'purchase' | 'sales' | 'scrap', advanced = kind === 'scrap') {
  const title = `导入${{ purchase: '进货', sales: '销售', scrap: '报废' }[kind]}信息`
  await page.getByRole('button', { name: '导入台账信息' }).click()
  await page.getByRole('menuitem', { name: title, exact: true }).click()
  const drawer = page.getByRole('dialog', { name: title, exact: true })
  await expect(drawer).toBeVisible()
  if (advanced) await drawer.getByRole('button', { name: '高级模式', exact: true }).click()
  return drawer
}

async function openAdvancedPurchase(page: Page) {
  return openImport(page, 'purchase', true)
}

async function selectScrapMonth(page: Page, month: string) {
  await page.getByRole('button', { name: /^选择报废日期，/ }).click()
  const picker = page.getByRole('dialog', { name: '报废日期选择器', exact: true })
  await expect(picker.getByRole('button', { name: '按日', exact: true })).toBeVisible()
  await picker.getByText(month, { exact: true }).click()
}

test('简洁要货导入按台账月份自动获取全部分页并汇总', async ({ page }) => {
  const state = await setup(page, { orderCount: 33, deliveryDates: [
    '2026-09-30', ...Array<string>(31).fill('2026-10-02'), '2026-11-01',
  ] })
  const drawer = await openImport(page, 'purchase')
  await expect(drawer.getByRole('button', { name: /^选择配送日期/ })).toHaveText('2026年10月')
  await expect(drawer.getByRole('table', { name: '导入要货单', exact: true })).toHaveCount(0)
  expect(state.queries).toEqual([])
  await drawer.getByRole('button', { name: '确定', exact: true }).click()
  await expect(drawer.getByRole('button', { name: '返回选择日期', exact: true })).toBeVisible()
  expect(state.queries).toEqual([1, 2])
  expect(state.summaries).toEqual([Array.from({ length: 31 }, (_, index) => `D${index + 1}`)])
  await drawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await drawer.getByRole('button', { name: '导入进货列', exact: true }).click()
  await expect(cell(page, 0, 'C')).toHaveValue('2')
})

test('简洁要货导入只能选择包含起止日的 90 天范围', async ({ page }) => {
  const state = await setup(page, { orderCount: 3, deliveryDates: ['2026-10-01', '2026-12-29', '2026-12-30'] })
  const drawer = await openImport(page, 'purchase')
  const trigger = drawer.getByRole('button', { name: /^选择配送日期/ })
  await trigger.click()
  const picker = page.getByRole('dialog', { name: '配送日期选择器', exact: true })
  await picker.getByRole('button', { name: '按日', exact: true }).click()
  const calendars = picker.getByRole('grid')
  await calendars.nth(0).locator('td.available').filter({ hasText: /^1$/ }).click()
  await picker.getByRole('button', { name: '下个月', exact: true }).click()
  await expect(picker.getByRole('button', { name: '12 月', exact: true })).toBeVisible()
  const lastWeek = calendars.nth(1).getByRole('row', { name: /27 28 29 30 31/ })
  await expect(lastWeek.getByRole('gridcell', { name: '30', exact: true })).toHaveClass(/disabled/)
  await lastWeek.getByRole('gridcell', { name: '29', exact: true }).click()
  await expect(trigger).toHaveText('2026-10-01 至 2026-12-29')
  expect(state.queries).toEqual([])
  await drawer.getByRole('button', { name: '确定', exact: true }).click()
  await expect(drawer.getByRole('button', { name: '返回选择日期', exact: true })).toBeVisible()
  expect(state.summaries).toEqual([['D0', 'D1']])
})

test('简洁要货导入发现分页有重复时停止汇总', async ({ page }) => {
  const state = await setup(page, { orderCount: 31, badPage: 2 })
  const drawer = await openImport(page, 'purchase')
  await drawer.getByRole('button', { name: '确定', exact: true }).click()
  await expect(drawer.getByText('货单列表发生变化或分页不完整，请重新计算。', { exact: true })).toBeVisible()
  expect(state.queries).toEqual([1, 2])
  expect(state.summaries).toEqual([])
  await expect(drawer.getByRole('button', { name: '确定', exact: true })).toBeEnabled()
})

test('简易报废导入在手机按台账月份读完所有页，预览后才写入', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 820 })
  const state = await setup(page)
  const drawer = await openImport(page, 'scrap', false)
  await expect(drawer.getByRole('button', { name: '选择报废日期，2026年10月' })).toBeVisible()
  await expect(drawer.getByRole('table', { name: '导入报废单' })).toHaveCount(0)
  expect(state.scrapQueries).toEqual([])
  await drawer.getByRole('button', { name: '确定', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  expect(state.scrapQueries).toEqual([1, 2])
  expect(state.scrapSelections).toEqual([Array.from({ length: 12 }, (_, index) => String(900 + index))])
  expect(state.saves).toEqual([])
  const importButton = drawer.getByRole('button', { name: '导入报废列', exact: true })
  await expect(importButton).toBeInViewport()
  await importButton.click()
  await expect(drawer).toHaveCount(0)
  await expect(page.getByRole('region', { name: '盘点台账物料' })).toBeVisible()
})

test('手机销售导入直接显示日期和历史销售，可计算并返回列表', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 820 })
  const state = await setup(page)
  const drawer = await openImport(page, 'sales')
  const history = drawer.getByRole('table', { name: '我的销售' })
  await expect(history).toBeVisible()
  await expect(drawer.getByRole('button', { name: /^(高级模式|返回简单模式)$/ })).toHaveCount(0)
  expect(state.historyQueries).toEqual([1])
  const confirm = drawer.getByRole('button', { name: '计算销售', exact: true })
  await expect(confirm).toBeInViewport()
  await confirm.click({ trial: true })
  const dateBox = (await dateTrigger(drawer, '销售日期').boundingBox())!
  const confirmBox = (await confirm.boundingBox())!
  expect(confirmBox.x).toBeCloseTo(dateBox.x, 0)
  expect(confirmBox.width).toBeCloseTo(dateBox.width, 0)
  expect(confirmBox.y).toBeGreaterThan(dateBox.y + dateBox.height)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await confirm.click()
  const back = drawer.getByRole('button', { name: '返回我的销售', exact: true })
  await expect(back).toBeVisible()
  expect(state.sales).toEqual([{ startDate: '2026-10-01', endDate: '2026-10-31' }])
  await back.click()
  await expect(history).toBeVisible()
  await expect.poll(() => state.historyQueries).toEqual([1, 1])
})

for (const width of [1099, 360]) {
  test(`进货和报废导入在 ${width}px 切换模式时日期选择器等宽，切换按钮靠右`, async ({ page }) => {
    await page.setViewportSize({ width, height: 901 })
    await setup(page)
    for (const kind of ['purchase', 'scrap'] as const) {
      const drawer = await openImport(page, kind, false)
      const confirm = drawer.getByRole('button', { name: '确定', exact: true })
      const advanced = drawer.getByRole('button', { name: '高级模式', exact: true })
      const date = drawer.getByRole('button', { name: kind === 'purchase' ? /^选择配送日期/ : /^选择报废日期/ })
      await advanced.click({ trial: true })
      // 操作检查通过时抽屉仍可能有亚像素位移，等入场动画结束再记录两种模式的对齐基准。
      await expect.poll(() => drawer.evaluate(element => element.getAnimations().length)).toBe(0)
      const simpleDateBox = (await date.boundingBox())!
      const confirmBox = (await confirm.boundingBox())!
      const advancedBox = (await advanced.boundingBox())!
      const rightEdge = advancedBox.x + advancedBox.width
      expect(advancedBox.y).toBeCloseTo(confirmBox.y, 0)
      expect(advancedBox.x).toBeGreaterThan(confirmBox.x + confirmBox.width)
      await advanced.click()

      const table = drawer.getByRole('table', { name: kind === 'purchase' ? '导入要货单' : '导入报废单' })
      await expect(table.locator('thead th')).toHaveText(kind === 'purchase'
        ? ['', '配送日期', '货单号']
        : ['', '报废日期', '报废单号', '单据状态', '报废原因'])
      await expect(drawer.getByRole('button', { name: '重置', exact: true })).toHaveCount(0)
      await expect(drawer.getByRole('button', { name: '刷新报废单', exact: true })).toHaveCount(0)
      await expect(drawer.getByRole('searchbox')).toHaveCount(0)
      await expect(drawer.getByText(/按盘点编码匹配完整台账|已加载 .*张报废单|计算后预览，再导入台账|十月盘点台账/)).toHaveCount(0)
      const back = drawer.getByRole('button', { name: '返回简单模式', exact: true })
      await expect(back).toBeVisible()
      const advancedDateBox = (await date.boundingBox())!
      expect(advancedDateBox.width).toBeCloseTo(simpleDateBox.width, 0)
      expect(advancedDateBox.x).toBeCloseTo(simpleDateBox.x, 0)
      expect(advancedDateBox.y).toBeCloseTo(simpleDateBox.y, 0)
      const box = (await back.boundingBox())!
      expect(box.x + box.width).toBeCloseTo(rightEdge, 0)
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
      await back.click()
      await expect(advanced).toBeVisible()
      await page.keyboard.press('Escape')
      await expect(drawer).toBeHidden()
    }
  })
}

test('其他标签切换门店后，台账导入及刷新仍使用台账所属门店', async ({ page, context }) => {
  await page.clock.install()
  const state = await setup(page)
  await expect(storeSelector(page)).toHaveCount(0)
  await expect(page.getByRole('link', { name: '首页', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '账号菜单', exact: true })).toBeVisible()

  const purchase = await openAdvancedPurchase(page)
  const order = purchase.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true })
  await order.check()

  const other = await context.newPage()
  await other.goto('/')
  await selectStore(other, '22')
  await expect(storeSelector(other)).toHaveAttribute('data-store-id', '22')
  await expect(order).toBeChecked()
  await purchase.getByRole('button', { name: '计算要货', exact: true }).click()
  await purchase.getByRole('button', { name: '导入预览', exact: true }).click()
  await purchase.getByRole('button', { name: '导入进货列', exact: true }).click()
  await expect(cell(page, 0, 'C')).toHaveValue('2')
  await page.clock.fastForward(30_000)
  await expect.poll(() => state.ledger().rows[0]!.inputs.C).toBe('2')
  expect(state.summaries).toEqual([['D0', 'D1']])
  expect(state.ledger().accountId).toBe(11)

  await page.reload()
  await expect(cell(page, 0, 'C')).toHaveValue('2')
  expect(await page.evaluate(() => localStorage.getItem('wallace-whocool:store:3'))).toBe('22')
  const sales = await openImport(page, 'sales')
  await expect(sales.getByText('已保存销售0', { exact: true })).toBeVisible()
  await sales.getByRole('button', { name: '取消', exact: true }).click()
  const scrap = await openImport(page, 'scrap')
  await expect(scrap.getByRole('checkbox', { name: '选择导入报废单 BF-000 900', exact: true })).toBeVisible()
  expect(state.historyQueries).toEqual([1])
  expect(state.scrapQueries).toEqual([1])
})

test('导入按完整编码精确换算后覆盖，保留零、前导零、未匹配和其他列', () => {
  const ledger = ledgerFixture(), inputs = Object.fromEntries(ledger.rows.map(row => [row.source.index, { ...row.inputs }])) as Record<string, Record<string, string>>
  const plan = prepareInventoryImport(ledger, inputs, 'C', stock)
  expect(plan.changes).toEqual([{ index: 0, before: '9', value: '2' }, { index: 2, before: '3', value: '0' }])
  expect(plan.entries.find(row => row.code === 'M2')?.reason).toContain('单位无法换算')
  expect(plan.entries.find(row => row.code === 'M3')?.reason).toContain('数量不完整')
  expect(plan.entries.find(row => row.code === '999')?.status).toBe('unmatched')
  for (const change of plan.changes) inputs[change.index]!.C = change.value
  expect(prepareInventoryImport(ledger, inputs, 'C', stock).changes).toEqual([])
  expect(inputs[0]!.E).toBe('8')
  expect(inputs[1]!.C).toBe('9')
  expect(inputs[3]!.C).toBe('9')
})

test('同编码任一来源无效时不导入部分合计，重复目标和数量越界均跳过', () => {
  const ledger = ledgerFixture()
  const source = { code: 'M1', name: '鸡肉', unit: '千克', quantity: '1' }
  for (const other of [{ ...source, quantity: null }, { ...source, unit: '箱' }, { ...source, quantity: '1000000000001' }, { ...source, quantity: 'abc' }]) {
    expect(prepareInventoryImport(ledger, {}, 'C', [source, other]).changes).toEqual([])
  }
  ledger.rows.push({ ...ledger.rows[0]!, source: { ...ledger.rows[0]!.source, index: 9 } })
  expect(prepareInventoryImport(ledger, {}, 'C', [source]).entries[0]!.reason).toContain('重复行')
})

test('销售数量精确合并后仅四舍五入一次到8位小数', () => {
  const ledger = ledgerFixture()
  const source = { code: 'M1', name: '鸡肉', unit: '千克', quantity: '0.000000004' }
  const plan = prepareInventoryImport(ledger, {}, 'E', [source, source])
  expect(plan.changes[0]!.value).toBe('0.00000001')
  expect(plan.entries[0]!.rounded).toBe(true)
})

test('非内置单位仅在原文完全相同时直接导入', () => {
  const ledger = ledgerFixture()
  ledger.rows[0]!.source.unit = '__proto__'
  const source = { code: 'M1', name: '鸡肉', unit: '__proto__', quantity: '1' }
  expect(prepareInventoryImport(ledger, {}, 'C', [source]).changes).toHaveLength(1)
  const invalid = prepareInventoryImport(ledger, {}, 'C', [{ ...source, unit: 'constructor' }])
  expect(invalid.changes).toEqual([])
  expect(invalid.entries[0]?.reason).toContain('单位无法换算')
})

test('要货预览与80%抽屉，覆盖全部匹配行，重复导入幂等且保存后可重开', async ({ page }, testInfo) => {
  await page.clock.install()
  await page.setViewportSize({ width: 1440, height: 1000 })
  const state = await setup(page)
  await page.getByRole('textbox', { name: '搜索物料', exact: true }).fill('鸡肉')
  let drawer = await openAdvancedPurchase(page)
  const bounds = await drawer.boundingBox()
  expect(bounds!.width).toBeCloseTo(1440 * 0.8, 0)
  await drawer.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true }).check()
  await drawer.getByRole('button', { name: '计算要货', exact: true }).click()
  const issues = drawer.getByRole('table', { name: '无法导入的项目' })
  await expect(issues).toBeVisible()
  await expect(drawer.getByRole('button', { name: '无法导入', exact: true })).toHaveAttribute('aria-pressed', 'true')
  await expect(issues.getByRole('row')).toHaveCount(5)
  for (const [code, reason] of [['DELIVERY-X', '配送编码未匹配'], ['M2', '单位无法换算'], ['M3', '汇总数量不完整'], ['999', '台账中没有此盘点编码']]) {
    await expect(issues.getByRole('row').filter({ hasText: code })).toContainText(reason!)
  }
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toHaveCount(0)
  await expect(drawer.getByRole('alert')).toHaveCount(0)
  await page.screenshot({ path: testInfo.outputPath('purchase-issues-desktop.png'), fullPage: true })
  await drawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  expect(state.summaries).toEqual([['D0', 'D1']])
  await expect(drawer.getByRole('table', { name: '物料导入预览' }).getByRole('row').filter({ hasText: 'M2' })).toHaveCount(0)
  await expect(drawer.getByRole('table', { name: '物料导入预览' }).getByRole('row').filter({ hasText: 'M3' })).toHaveCount(0)
  await expect(drawer.getByRole('table', { name: '物料导入预览' }).getByRole('row').filter({ hasText: '999' })).toHaveCount(0)

  expect(state.saves).toEqual([])
  await page.screenshot({ path: testInfo.outputPath('purchase-desktop.png'), fullPage: true })
  await drawer.getByRole('button', { name: '导入进货列', exact: true }).click()
  await expect(drawer).toHaveCount(0)
  await expect(cell(page, 0, 'C')).toHaveValue('2')
  await page.getByRole('textbox', { name: '搜索物料', exact: true }).clear()
  await expect(cell(page, 2, 'C')).toHaveValue('0')
  await cell(page, 0, 'C').press('Control+z')
  await expect(cell(page, 0, 'C')).toHaveValue('9')
  await expect(cell(page, 2, 'C')).not.toHaveValue('0')
  await cell(page, 0, 'C').press('Control+y')
  await expect(cell(page, 0, 'C')).toHaveValue('2')
  await expect(cell(page, 2, 'C')).toHaveValue('0')
  await expect(cell(page, 1, 'C')).toHaveValue('9')
  await expect(cell(page, 3, 'C')).toHaveValue('9')
  await expect(cell(page, 0, 'E')).toHaveValue('8')
  await expect(cell(page, 0, 'G')).toHaveValue('6')
  drawer = await openAdvancedPurchase(page)
  await drawer.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true }).check()
  await drawer.getByRole('button', { name: '计算要货', exact: true }).click()
  await drawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await expect(drawer.getByRole('heading', { name: /导入预览/ })).toHaveText('导入预览')
  await expect(drawer.getByRole('button', { name: '导入进货列', exact: true })).toBeDisabled()
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  const saved = page.waitForResponse(response => response.url().endsWith(`/inventory/ledgers/${ledgerId}`) && response.request().method() === 'PUT')
  await page.clock.fastForward(30_000)
  await saved
  expect(state.saves).toHaveLength(1)
  expect(state.ledger().rows[0]!.inputs).toMatchObject({ C: '2', E: '8', G: '6', K: '0' })
  await page.reload()
  await expect(cell(page, 0, 'C')).toHaveValue('2')
  await expect(cell(page, 2, 'C')).toHaveValue('0')
})

test('销售导入展示我的销售，翻页选择已保存记录后以预览替换列表并可返回', async ({ page }) => {
  const state = await setup(page, { historyCount: 12 })
  const drawer = await openImport(page, 'sales')
  const history = drawer.getByRole('table', { name: '我的销售', exact: true })
  await expect(history.getByRole('row')).toHaveCount(11)
  await drawer.getByRole('button', { name: '下一页', exact: true }).click()
  await expect(history.getByRole('row')).toHaveCount(3)
  await drawer.getByRole('button', { name: '选择销售 saved-10', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  await expect(history).toHaveCount(0)
  await expect(drawer.getByRole('row').filter({ hasText: 'M1' })).toContainText('2.12345679')
  await expect(dateTrigger(drawer, '销售日期')).toHaveText('2026-09-01 至 2026-09-30')
  expect(state.historyReads).toEqual(['saved-10'])
  expect(state.sales).toEqual([])
  expect(state.saves).toEqual([])
  await drawer.getByRole('button', { name: '返回我的销售', exact: true }).click()
  await expect(drawer.getByRole('button', { name: '选择销售 saved-10', exact: true })).toBeVisible()
  expect(state.historyQueries).toEqual([1, 2])
  await drawer.getByRole('button', { name: '选择销售 saved-11', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  await drawer.getByRole('button', { name: '导入销售列', exact: true }).click()
  await expect(cell(page, 0, 'E')).toHaveValue('2.12345679')
  await expect(cell(page, 1, 'E')).toHaveValue('0')
  await expect(cell(page, 0, 'C')).toHaveValue('9')
  expect(state.sales).toEqual([])
  expect(state.saves).toEqual([])
})

test('我的销售支持列表失败和记录读取失败后重试', async ({ page }) => {
  const state = await setup(page, { failHistoryOnce: true, failHistoryDetailOnce: true })
  const drawer = await openImport(page, 'sales')
  await expect(drawer.getByText('销售历史暂不可用', { exact: true })).toBeVisible()
  await drawer.getByRole('button', { name: '重试加载我的销售', exact: true }).click()
  await drawer.getByRole('button', { name: '选择销售 saved-0', exact: true }).click()
  await expect(drawer.getByText('销售记录读取失败', { exact: true })).toBeVisible()
  await expect(drawer.getByRole('button', { name: '导入销售列', exact: true })).toBeDisabled()
  await drawer.getByRole('button', { name: '选择销售 saved-0', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  expect(state.historyReads).toEqual(['saved-0', 'saved-0'])
  expect(state.sales).toEqual([])
})

test('关闭销售导入取消历史记录读取，迟到结果不污染重新打开的列表', async ({ page }) => {
  const state = await setup(page, { delayHistoryDetail: true })
  const drawer = await openImport(page, 'sales')
  await drawer.getByRole('button', { name: '选择销售 saved-0', exact: true }).click()
  await expect.poll(() => state.historyReads.length).toBe(1)
  await expect(drawer.locator('.import-content')).toHaveAttribute('aria-busy', 'true')
  await expect(drawer.getByRole('table', { name: '我的销售', exact: true })).toHaveCount(0)
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  const reopened = await openImport(page, 'sales')
  state.release()
  await expect(reopened.getByRole('table', { name: '我的销售', exact: true })).toBeVisible()
  await expect(reopened.getByRole('table', { name: '物料导入预览' })).toHaveCount(0)
  await expect(reopened.getByRole('button', { name: '导入销售列', exact: true })).toBeDisabled()
  await expect(cell(page, 0, 'E')).toHaveValue('8')
})

test('没有历史销售时显示空状态并保留按日期计算入口', async ({ page }) => {
  const state = await setup(page, { historyCount: 0 })
  const drawer = await openImport(page, 'sales')
  await expect(drawer.getByText('暂无销售记录，可选择日期计算销售。', { exact: true })).toBeVisible()
  await expect(drawer.getByRole('button', { name: '计算销售', exact: true })).toBeEnabled()
  expect(state.sales).toEqual([])
})

test('销售按所选日期查询配方耗用，显示缺配方来源，导入销售列且保留其他行', async ({ page }, testInfo) => {
  await page.setViewportSize({ width: 1440, height: 1000 })
  const state = await setup(page)
  const drawer = await openImport(page, 'sales')
  const date = dateTrigger(drawer, '销售日期')
  const confirm = drawer.getByRole('button', { name: '计算销售', exact: true })
  await expect(date).toHaveText('2026-10-01 至 2026-10-31')
  await confirm.click({ trial: true })
  const dateBox = (await date.boundingBox())!
  const confirmBox = (await confirm.boundingBox())!
  expect(confirmBox.y).toBeCloseTo(dateBox.y, 0)
  expect(confirmBox.height).toBeCloseTo(dateBox.height, 0)
  await enterCalendarRange(page, '销售日期', '2026-10-05', '2026-10-10')
  await confirm.click()
  const issues = drawer.getByRole('table', { name: '无法导入的项目' })
  await expect(issues).toBeVisible()
  await expect(issues.getByRole('row').filter({ hasText: 'P2' })).toContainText('未维护配方')
  await expect(drawer.getByRole('button', { name: '无法导入', exact: true })).toHaveAttribute('aria-pressed', 'true')
  await expect(drawer.getByRole('alert')).toHaveCount(0)
  await expect(drawer.locator('.import-footer > span')).toHaveCount(0)
  await drawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  expect(state.sales).toEqual([{ startDate: '2026-10-05', endDate: '2026-10-10' }])
  await expect(drawer.getByRole('row').filter({ hasText: 'M1' })).toContainText('2.12345679')

  await page.screenshot({ path: testInfo.outputPath('sales-desktop.png'), fullPage: true })
  await drawer.getByRole('button', { name: '导入销售列', exact: true }).click()
  await expect(cell(page, 0, 'E')).toHaveValue('2.12345679')
  await expect(cell(page, 1, 'E')).toHaveValue('0')
  await expect(cell(page, 2, 'E')).toHaveValue('8')
  await expect(cell(page, 0, 'C')).toHaveValue('9')
  expect(state.saves).toEqual([])
})

for (const date of ['2026-10-10T04:00:00Z', '2026-10-20T04:00:00Z', '2026-10-21T04:00:00Z']) {
  test(`进货导入在${date}首次只加载一页`, async ({ page }) => {
    await page.clock.setFixedTime(new Date(date))
    const state = await setup(page, { orderCount: 121 })
    const drawer = await openAdvancedPurchase(page)
    await expect(drawer.getByRole('status').getByText('已加载 29 张货单', { exact: true })).toBeVisible()
    await expect(drawer.getByRole('button', { name: '刷新货单', exact: true })).toHaveCount(0)
    expect(state.queries).toEqual([1])
  })
}

test('进货导入到达底部及同次滚动惯性不加载，重新下滑只加载一页', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-10-01T04:00:00Z'))
  const state = await setup(page, { orderCount: 121 })
  const drawer = await openAdvancedPurchase(page)
  await expect(drawer.getByRole('searchbox')).toHaveCount(0)
  await expect(drawer.getByRole('status').getByText('已加载 29 张货单', { exact: true })).toBeVisible()
  await expect(drawer.getByText('向下滚动加载下一页', { exact: true })).toBeVisible()
  const scroll = drawer.locator('.import-orders-scroll')
  await scroll.evaluate(element => {
    element.dispatchEvent(new WheelEvent('wheel', { deltaY: 10000 }))
    element.scrollTop = element.scrollHeight
    element.dispatchEvent(new WheelEvent('wheel', { deltaY: 100 }))
  })
  await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))))
  expect(state.queries).toEqual([1])
  await page.waitForTimeout(250)
  await scroll.dispatchEvent('wheel', { deltaY: 100 })
  await expect(drawer.getByRole('status').getByText('已加载 58 张货单', { exact: true })).toBeVisible()
  expect(state.queries).toEqual([1, 2])
})

test('进货导入默认按月，可在选择器中切换到跨月日期范围', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-10-15T04:00:00Z'))
  await setup(page, { orderCount: 5, deliveryDates: ['2026-10-02', '2026-10-02', '2026-10-31', '2026-11-02', '2026-11-03'] })
  const drawer = await openAdvancedPurchase(page)
  const trigger = drawer.getByRole('button', { name: /^选择配送日期/ })
  const picker = page.getByRole('dialog', { name: '配送日期选择器', exact: true })
  const orders = drawer.getByRole('table', { name: '导入要货单', exact: true })
  const firstOrder = orders.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true })
  await expect(trigger).toHaveText('全部日期')
  await firstOrder.check()
  await trigger.click()
  await expect(picker.getByRole('button', { name: '按月', exact: true })).toHaveAttribute('aria-pressed', 'true')
  await picker.getByText('十月', { exact: true }).click()
  await expect(orders.getByRole('checkbox', { name: /^选择导入货单 / })).toHaveCount(2)

  await trigger.click()
  await picker.getByRole('button', { name: '按日', exact: true }).click()
  const request = page.waitForRequest(req => {
    const url = new URL(req.url())
    return url.pathname.endsWith('/demand/query') && url.searchParams.get('startDate') === '2026-10-31'
      && url.searchParams.get('endDate') === '2026-11-02' && !url.searchParams.has('month') && url.searchParams.get('page') === '1'
  })
  const calendars = picker.getByRole('grid')
  const available = picker.locator('td.available')
  await calendars.nth(0).getByRole('gridcell', { name: '31', exact: true }).and(available).click()
  await expect(picker).toBeVisible()
  await calendars.nth(1).getByRole('gridcell', { name: '2', exact: true }).and(available).click()
  await request
  await expect(trigger).toHaveText('2026-10-31 至 2026-11-02')
  await expect(orders.getByRole('checkbox', { name: /^选择导入货单 / })).toHaveCount(2)
  await expect(orders.getByRole('cell', { name: '2026-10-31', exact: true })).toBeVisible()
  await expect(orders.getByRole('cell', { name: '2026-11-02', exact: true })).toBeVisible()
  await expect(drawer.locator('.demand-selection')).toContainText('已选 1 张货单')

  await trigger.click()
  await picker.getByRole('button', { name: '按月', exact: true }).click()
  await picker.getByText('十月', { exact: true }).click()
  await expect(trigger).toHaveText('2026年10月')
  await expect(firstOrder).toBeChecked()
  await trigger.click()
  await picker.getByRole('button', { name: '清除日期', exact: true }).click()
  await expect(trigger).toHaveText('全部日期')
})

test('进货导入支持 Shift 连续勾选和取消勾选', async ({ page }) => {
  await setup(page, { orderCount: 30 })
  const drawer = await openAdvancedPurchase(page)
  const orders = drawer.getByRole('table', { name: '导入要货单', exact: true })
  const checkboxes = orders.getByRole('checkbox', { name: /^选择导入货单 / })
  const selectAll = orders.getByRole('checkbox', { name: '全选当前筛选结果', exact: true })
  const checked = checkboxes.and(drawer.locator(':checked'))

  await checkboxes.nth(4).check()
  await checkboxes.nth(0).check()
  await checkboxes.nth(3).click({ modifiers: ['Shift'] })
  await expect(checked).toHaveCount(5)
  await checkboxes.nth(1).click({ modifiers: ['Shift'] })
  await expect(checked).toHaveCount(2)
  await expect(checkboxes.nth(0)).toBeChecked()
  await expect(checkboxes.nth(4)).toBeChecked()

  await drawer.getByRole('button', { name: '清空选择', exact: true }).click()
  await checkboxes.nth(3).click({ modifiers: ['Shift'] })
  await expect(checked).toHaveCount(1)
  await expect(checkboxes.nth(3)).toBeChecked()
  await expect(selectAll).toHaveJSProperty('indeterminate', true)
  await drawer.getByRole('button', { name: '全选筛选结果', exact: true }).click()
  await expect(checked).toHaveCount(29)
  await expect(selectAll).toBeChecked()
  await drawer.getByRole('button', { name: '取消选择筛选结果', exact: true }).click()
  await expect(checked).toHaveCount(0)
})

test('计算要货时加载状态替换选择列表，完成后预览替换原内容，返回保留勾选', async ({ page }) => {
  const state = await setup(page, { delaySummary: true })
  const drawer = await openAdvancedPurchase(page)
  await drawer.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true }).check()
  await drawer.getByRole('button', { name: '计算要货', exact: true }).click()
  await expect.poll(() => state.summaries.length).toBe(1)
  await expect(drawer.locator('.import-content')).toHaveAttribute('aria-busy', 'true')
  await expect(drawer.getByText('正在计算要货，请稍候…', { exact: true })).toBeVisible()
  await expect(drawer.getByRole('table', { name: '导入要货单', exact: true })).toHaveCount(0)
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toHaveCount(0)
  await expect(drawer.getByRole('button', { name: '导入进货列', exact: true })).toBeDisabled()
  state.release()
  await drawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  await expect(drawer.getByRole('table', { name: '导入要货单', exact: true })).toHaveCount(0)
  await expect(drawer.locator('.import-content')).toHaveAttribute('aria-busy', 'false')
  await drawer.getByRole('button', { name: '返回选择货单', exact: true }).click()
  await expect(drawer.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true })).toBeChecked()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toHaveCount(0)
  expect(state.queries).toEqual([1])
  expect(state.saves).toHaveLength(0)
  await expect(cell(page, 0, 'C')).toHaveValue('9')
})

async function loadNextImportPage(drawer: Locator) {
  await expect(drawer.getByRole('status').getByText('向下滚动加载下一页', { exact: true })).toBeVisible()
  const scroll = drawer.locator('.import-orders-scroll')
  await scroll.evaluate(element => { element.scrollTop = element.scrollHeight })
  await scroll.focus()
  await scroll.press('PageDown')
}

test('要货跨页合并，列表不完整时阻止计算', async ({ page }) => {
  const state = await setup(page, { orderCount: 95, badPage: 4 })
  const drawer = await openAdvancedPurchase(page)
  await expect(drawer.getByRole('status').getByText('已加载 29 张货单', { exact: true })).toBeVisible()
  for (const count of [58, 88]) {
    await loadNextImportPage(drawer)
    await expect(drawer.getByRole('status').getByText(`已加载 ${count} 张货单`, { exact: true })).toBeVisible()
  }
  expect(state.queries).toEqual([1, 2, 3])
  await drawer.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true }).check()
  await drawer.getByRole('checkbox', { name: '选择导入货单 YH-089 D89', exact: true }).check()
  await drawer.getByRole('button', { name: '计算要货', exact: true }).click()
  await drawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  expect(state.summaries[0]).toEqual(['D0', 'D1', 'D30', 'D89'])
  await drawer.getByRole('button', { name: '返回选择货单', exact: true }).click()
  await loadNextImportPage(drawer)
  await expect(drawer.getByText('货单列表发生变化或分页不完整，请刷新后重新选择。')).toBeVisible()
  await expect(drawer.getByRole('button', { name: '计算要货', exact: true })).toBeDisabled()
  await expect(drawer.getByRole('button', { name: '导入进货列', exact: true })).toBeDisabled()
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  expect(state.saves).toHaveLength(0)
})

test('汇总失败可重试，变更选择立即使预览失效，取消保留原值', async ({ page }) => {
  const state = await setup(page, { failSummaryOnce: true })
  const drawer = await openAdvancedPurchase(page)
  const selection = drawer.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true })
  await selection.check()
  await drawer.getByRole('button', { name: '计算要货', exact: true }).click()
  await expect(drawer.getByText('要货汇总失败，请重试', { exact: true })).toBeVisible()
  await drawer.getByRole('button', { name: '计算要货', exact: true }).click()
  await drawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  await drawer.getByRole('button', { name: '返回选择货单', exact: true }).click()
  await selection.uncheck()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toHaveCount(0)
  await expect(drawer.getByRole('button', { name: '导入进货列', exact: true })).toBeDisabled()
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  await expect(cell(page, 0, 'C')).toHaveValue('9')
  expect(state.saves).toHaveLength(0)
})

test('关闭面板后的迟到汇总不会修改台账或污染新销售面板', async ({ page }) => {
  const state = await setup(page, { delaySummary: true })
  const drawer = await openAdvancedPurchase(page)
  await drawer.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true }).check()
  await drawer.getByRole('button', { name: '计算要货', exact: true }).click()
  await expect.poll(() => state.summaries.length).toBe(1)
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  const salesDrawer = await openImport(page, 'sales')
  state.release()
  await salesDrawer.getByRole('button', { name: '计算销售', exact: true }).click()
  await salesDrawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await expect(salesDrawer.getByRole('row').filter({ hasText: 'M1' })).toContainText('2.12345679')
  await salesDrawer.getByRole('button', { name: '取消', exact: true }).click()
  await expect(cell(page, 0, 'C')).toHaveValue('9')
  await expect(cell(page, 0, 'E')).toHaveValue('8')
  expect(state.saves).toHaveLength(0)
})

test('手机台账卡片和全宽导入面板保持屏幕内', async ({ page }, testInfo) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await setup(page)
  const cards = page.getByRole('region', { name: '盘点台账物料' })
  await expect(cards.getByRole('heading', { name: '鸡肉', exact: true })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390)
  const drawer = await openAdvancedPurchase(page)
  await drawer.getByRole('checkbox', { name: '选择导入货单 YH-ONE D0', exact: true }).check()
  await drawer.getByRole('button', { name: '计算要货', exact: true }).click()
  await drawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  const bounds = await drawer.boundingBox()
  expect(bounds!.width).toBeCloseTo(390, 0)
  const preview = drawer.getByRole('table', { name: '物料导入预览' })
  expect(await preview.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390)
  await page.screenshot({ path: testInfo.outputPath('purchase-mobile.png'), fullPage: true })
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  const salesDrawer = await openImport(page, 'sales')
  await expect.poll(async () => Math.round((await salesDrawer.boundingBox())!.x)).toBe(0)
  await page.screenshot({ path: testInfo.outputPath('sales-mobile.png'), fullPage: true })
  expect(await salesDrawer.evaluate(element => element.scrollWidth <= element.clientWidth)).toBe(true)
  await openCalendar(page, '销售日期', salesDrawer)
  const calendar = page.locator('.responsive-date-range-popper:visible')
  await expect(calendar).toBeVisible()
  const calendarBounds = await calendar.boundingBox()
  expect(calendarBounds!.x).toBeGreaterThanOrEqual(0)
  expect(calendarBounds!.x + calendarBounds!.width).toBeLessThanOrEqual(390)
  expect(calendarBounds!.y + calendarBounds!.height).toBeLessThanOrEqual(844)
  const saturday = await calendar.locator('.el-date-range-picker__content.is-left th').last().boundingBox()
  expect(saturday!.x + saturday!.width).toBeLessThanOrEqual(calendarBounds!.x + calendarBounds!.width)
  await page.screenshot({ path: testInfo.outputPath('sales-calendar-mobile.png'), fullPage: true })
})

test('修改销售日期会取消旧计算，迟到响应不恢复旧预览', async ({ page }) => {
  const state = await setup(page, { delaySales: true })
  const drawer = await openImport(page, 'sales')
  await drawer.getByRole('button', { name: '计算销售', exact: true }).click()
  await expect.poll(() => state.sales.length).toBe(1)
  await enterCalendarRange(page, '销售日期', '2026-10-01', '2026-10-20')
  state.release()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toHaveCount(0)
  await expect(drawer.getByRole('button', { name: '导入销售列', exact: true })).toBeDisabled()
  await drawer.getByRole('button', { name: '计算销售', exact: true }).click()
  await drawer.getByRole('button', { name: '导入预览', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  expect(state.sales[1]).toEqual({ startDate: '2026-10-01', endDate: '2026-10-20' })
  await expect(drawer.getByRole('heading', { name: '导入预览', exact: true })).toBeVisible()
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  await expect(cell(page, 0, 'E')).toHaveValue('8')
})

test('调入调出精确计入应存，绝对调整优先，缺少现存时差异保留空白', () => {
  const source = ledgerFixture().rows[0]!.source
  const inputs = { C: '10', E: '20', G: '80', transferIn: '2.1', transferOut: '0.2', I: '1', L: '-0.1', O: '2.5' }
  expect(calculateInventoryRow(source, inputs)).toMatchObject({ F: '91.9', H: '-11.9', J: '-10.9', M: '79.9', N: '-11', P: '-27.5' })
  expect(calculateInventoryRow(source, { ...inputs, K: '0' }).M).toBe('-0.1')
  expect(calculateInventoryRow(source, { C: '0', E: '0', transferIn: '2' })).toMatchObject({ F: '102', H: null, M: null, P: null })
  expect(calculateInventoryRow(source, { ...inputs, transferIn: '', transferOut: '' }).H).toBe('-10')
  expect(calculateInventoryRow({ ...source, factQty: '115' }, { C: '20', E: '205', G: '10', transferIn: '100' }))
    .toMatchObject({ F: '30', J: '-20', M: '10', N: '-20' })
})

test('台账仅显示报废后的差异，调拨键盘顺序、保存重开和导出计算一致', async ({ page }, testInfo) => {
  await page.clock.install()
  await page.setViewportSize({ width: 1920, height: 1000 })
  const state = await setup(page)
  const headings = await page.getByRole('table', { name: '盘点台账', exact: true }).getByRole('columnheader').allTextContents()
  expect(headings.slice(6, 11).map(text => text.trim())).toEqual(['现存', '调入', '调出', '报废', '差异'])
  expect(headings.filter(text => text.trim() === '差异')).toHaveLength(1)
  expect(headings).not.toContain('报废后差异')
  await cell(page, 0, 'G').focus(); await page.keyboard.press('Tab')
  await expect(cell(page, 0, 'transferIn')).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(cell(page, 0, 'transferOut')).toBeFocused()
  const advanced = page.getByRole('button', { name: /^(展开|收起)高级列$/ })
  await advanced.click()
  for (const [column, value] of Object.entries({ C: '10', E: '20', G: '80', transferIn: '2.1', transferOut: '0.2', I: '1', K: '', L: '-0.1', O: '2.5' })) await cell(page, 0, column).fill(value)
  await expect(page.locator('[data-result="0-H"]')).toHaveCount(0)
  await expect(page.locator('[data-result="0-F"]')).toHaveText('91.9')
  await expect(page.locator('[data-result="0-J"]')).toHaveText('-10.9')
  await expect(page.locator('[data-result="0-M"]')).toHaveText('79.9')
  await expect(page.locator('[data-result="0-P"]')).toHaveText('-27.5')
  await page.screenshot({ path: testInfo.outputPath('transfers-desktop.png'), fullPage: true })
  await advanced.click()
  await expect(cell(page, 0, 'O')).toHaveCount(0)
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: '保存为文件', exact: true }).click()
  await page.getByRole('menuitem', { name: 'Excel（.xlsx）', exact: true }).click()
  const workbook = new ExcelJS.Workbook()
  await workbook.xlsx.readFile((await (await downloaded).path())!)
  const sheet = workbook.worksheets[0]!
  expect(sheet.getCell('G4').value).toBe(80)
  expect(sheet.getCell('H4').value).toBe(2.1)
  expect(sheet.getCell('I4').value).toBe(0.2)
  expect(sheet.getCell('F4').result).toBe(91.9)
  expect(sheet.getCell('F4').formula).toContain('D4-E4+SUM(H4)-SUM(I4)')
  expect(sheet.getCell('K4').result).toBe(-10.9)
  expect(sheet.getCell('N4').result).toBe(79.9)
  expect(sheet.getCell('N4').formula).toContain('IF(ISNUMBER(L4),L4,G4)+SUM(M4)')
  expect(sheet.getCell('O4').result).toBe(-11)
  expect(sheet.getCell('Q4').result).toBe(-27.5)
  const saved = page.waitForResponse(response => response.url().endsWith(`/inventory/ledgers/${ledgerId}`) && response.request().method() === 'PUT')
  await page.clock.fastForward(30_000)
  await saved
  expect(state.ledger().rows[0]!.inputs).toMatchObject({ G: '80', transferIn: '2.1', transferOut: '0.2', I: '1', L: '-0.1', O: '2.5' })
  await page.reload()
  await expect(cell(page, 0, 'transferIn')).toHaveValue('2.1')
  await expect(cell(page, 0, 'transferOut')).toHaveValue('0.2')
  await expect(cell(page, 0, 'G')).toHaveValue('80')
  await advanced.click()
  await expect(page.locator('[data-result="0-P"]')).toHaveText('-27.5')
  await page.setViewportSize({ width: 390, height: 844 })
  const cards = page.getByRole('region', { name: '盘点台账物料' })
  await expect(cards.locator('[data-result="0-F"]')).toHaveText('91.9')
  await expect(cards.locator('[data-result="0-J"]')).toHaveText('-10.9')
})

test('报废导入支持10条分页、多选筛选、预览覆盖和重复导入，缺价不影响数量', async ({ page }, testInfo) => {
  await page.setViewportSize({ width: 1440, height: 1000 })
  const state = await setup(page)
  await cell(page, 0, 'transferIn').fill('2')
  let drawer = await openImport(page, 'scrap')
  await expect(drawer.getByRole('status').getByText('向下滚动加载下一页', { exact: true })).toBeVisible()
  expect(state.scrapQueries).toEqual([1])
  await expect(drawer.getByRole('table', { name: '导入报废单' })).toContainText('审核中')
  await selectScrapMonth(page, '十月')
  await drawer.getByRole('checkbox', { name: '选择导入报废单 BF-009 909', exact: true }).check()
  await loadNextImportPage(drawer)
  await drawer.getByRole('checkbox', { name: '选择导入报废单 BF-011 911', exact: true }).check()
  await drawer.getByRole('button', { name: '计算报废', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  expect(state.scrapSelections).toEqual([['911', '909']])
  await expect(drawer.getByRole('row').filter({ hasText: 'M1' })).toContainText('0.5')
  await expect(drawer.getByRole('row').filter({ hasText: 'M2' })).toContainText('单位无法换算')
  await page.screenshot({ path: testInfo.outputPath('scrap-import-desktop.png'), fullPage: true })
  await drawer.getByRole('button', { name: '导入报废列', exact: true }).click()
  await expect(cell(page, 0, 'I')).toHaveValue('0.5')
  await expect(cell(page, 2, 'I')).toHaveValue('0')
  await expect(cell(page, 1, 'I')).toHaveValue('1')
  await expect(cell(page, 3, 'I')).toHaveValue('1')
  await expect(cell(page, 0, 'C')).toHaveValue('9')
  await expect(cell(page, 0, 'E')).toHaveValue('8')
  await expect(cell(page, 0, 'transferIn')).toHaveValue('2')
  expect(state.saves).toHaveLength(0)
  drawer = await openImport(page, 'scrap')
  await drawer.getByRole('checkbox', { name: '选择导入报废单 BF-009 909', exact: true }).check()
  await drawer.getByRole('button', { name: '计算报废', exact: true }).click()
  await expect(drawer.getByRole('heading', { name: /导入预览/ })).toContainText('0 行待更新 · 2 行已一致')
  await expect(drawer.getByRole('button', { name: '导入报废列', exact: true })).toBeDisabled()
})

test('报废汇总失败可重试，选择变化使预览失效，分页异常阻止导入', async ({ page }) => {
  const state = await setup(page, { failScrapOnce: true, badScrapPage: 2 })
  const drawer = await openImport(page, 'scrap')
  await selectScrapMonth(page, '十月')
  const selection = drawer.getByRole('checkbox', { name: '选择导入报废单 BF-009 909', exact: true })
  await selection.check()
  await drawer.getByRole('button', { name: '计算报废', exact: true }).click()
  await expect(drawer.getByText('报废汇总失败，请重试', { exact: true })).toBeVisible()
  await drawer.getByRole('button', { name: '计算报废', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  await selection.uncheck()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toHaveCount(0)
  await selection.check()
  await loadNextImportPage(drawer)
  await expect(drawer.getByText('报废单列表发生变化或分页不完整，请刷新后重新选择。')).toBeVisible()
  await expect(drawer.getByRole('button', { name: '导入报废列', exact: true })).toBeDisabled()
  await expect(drawer.getByRole('button', { name: '计算报废', exact: true })).toBeDisabled()
  await drawer.getByRole('button', { name: '重新获取报废单', exact: true }).click()
  await expect(selection).toBeEnabled()
  await expect(selection).not.toBeChecked()
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  await expect(cell(page, 0, 'I')).toHaveValue('1')
  expect(state.saves).toHaveLength(0)
})

test('报废导入按日期重新分页，清除日期后仍可汇总筛选外的勾选', async ({ page }) => {
  const state = await setup(page, { scrapCount: 2, scrapDates: ['2026-10-02', '2026-11-02'] })
  const drawer = await openImport(page, 'scrap')
  const october = drawer.getByRole('checkbox', { name: '选择导入报废单 BF-000 900', exact: true })
  const november = drawer.getByRole('checkbox', { name: '选择导入报废单 BF-001 901', exact: true })
  await october.check()
  const request = page.waitForRequest(request => {
    const url = new URL(request.url())
    return url.pathname.endsWith('/scrap/query') && url.searchParams.get('month') === '2026-11'
  })
  await selectScrapMonth(page, '十一月')
  await request
  await expect(october).toHaveCount(0)
  await november.check()
  const picker = await openCalendar(page, '报废日期', drawer)
  await picker.getByRole('button', { name: '清除日期', exact: true }).click()
  await expect(drawer.getByRole('button', { name: '选择报废日期，全部日期' })).toBeVisible()
  await expect(october).toBeChecked()
  await expect(november).toBeChecked()
  await drawer.getByRole('button', { name: '计算报废', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  expect(state.scrapSelections).toEqual([['901', '900']])
})

test('关闭报废面板取消旧汇总，迟到响应和空结果不清空报废数量', async ({ page }) => {
  const state = await setup(page, { delayScrap: true, emptyScrap: true })
  let drawer = await openImport(page, 'scrap')
  await drawer.getByRole('checkbox', { name: '选择导入报废单 BF-009 909', exact: true }).check()
  await drawer.getByRole('button', { name: '计算报废', exact: true }).click()
  await expect.poll(() => state.scrapSelections.length).toBe(1)
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  state.release()
  drawer = await openImport(page, 'scrap')
  await drawer.getByRole('checkbox', { name: '选择导入报废单 BF-009 909', exact: true }).check()
  await drawer.getByRole('button', { name: '计算报废', exact: true }).click()
  await expect(drawer.getByText('没有可导入的盘点物料，原有数量将保留。')).toBeVisible()
  await expect(drawer.getByRole('button', { name: '导入报废列', exact: true })).toBeDisabled()
  await drawer.getByRole('button', { name: '取消', exact: true }).click()
  await expect(cell(page, 0, 'I')).toHaveValue('1')
  expect(state.saves).toHaveLength(0)
})

test('手机报废导入需在底部再次上滑，加载期间仍可勾选单据', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 780 })
  const state = await setup(page, { delayScrapPage: 2 })
  const drawer = await openImport(page, 'scrap')
  await expect(drawer.getByRole('status').getByText('向下滚动加载下一页', { exact: true })).toBeVisible()
  const scroll = drawer.getByRole('region', { name: '报废单列表' })
  await scroll.evaluate(element => {
    const touch = (type: string, clientY: number) => element.dispatchEvent(new TouchEvent(type, {
      touches: [new Touch({ identifier: 1, target: element, clientY })],
    }))
    touch('touchstart', 500)
    element.scrollTop = element.scrollHeight
    touch('touchmove', 400)
  })
  expect(state.scrapQueries).toEqual([1])
  await scroll.evaluate(element => {
    for (const [type, clientY] of [['touchstart', 500], ['touchmove', 400]] as const) {
      element.dispatchEvent(new TouchEvent(type, { touches: [new Touch({ identifier: 2, target: element, clientY })] }))
    }
  })
  const selection = drawer.getByRole('checkbox', { name: '选择导入报废单 BF-000 900', exact: true })
  await selection.check()
  await expect.poll(() => state.scrapQueries).toEqual([1, 2])
  await expect(selection).toBeChecked()
  await expect(drawer.getByRole('button', { name: '计算报废', exact: true })).toBeDisabled()
  state.release()
  await expect(drawer.getByRole('button', { name: '计算报废', exact: true })).toBeEnabled()
  await drawer.getByRole('button', { name: '计算报废', exact: true }).click()
  await expect(drawer.getByRole('table', { name: '物料导入预览' })).toBeVisible()
  expect(state.scrapSelections).toEqual([['900']])
})

test('同一台账连续切换销售、报废和进货入口，面板及请求始终对应所选类型', async ({ page }) => {
  const state = await setup(page)
  await cell(page, 0, 'C').fill('12.34')
  for (const kind of ['sales', 'scrap', 'sales', 'purchase', 'scrap'] as const) {
    const drawer = kind === 'purchase' ? await openAdvancedPurchase(page) : await openImport(page, kind)
    if (kind === 'sales') {
      await expect(drawer.getByRole('region', { name: '选择销售日期' })).toBeVisible()
      await expect(drawer.getByRole('button', { name: '计算销售', exact: true })).toBeVisible()
      await expect(drawer.getByRole('table', { name: '导入报废单' })).toHaveCount(0)
    } else {
      await expect(drawer.getByRole('table', { name: kind === 'scrap' ? '导入报废单' : '导入要货单', exact: true })).toBeVisible()
      if (kind === 'scrap') await expect(drawer.getByRole('status').getByText('向下滚动加载下一页', { exact: true })).toBeVisible()
      else await expect(drawer.getByRole('status').getByText('已加载 2 张货单', { exact: true })).toBeVisible()
      await expect(drawer.getByRole('button', { name: kind === 'scrap' ? '计算报废' : '计算要货', exact: true })).toBeVisible()
      await expect(drawer.getByRole('button', { name: '计算销售', exact: true })).toHaveCount(0)
      await expect(dateTrigger(drawer, '销售日期')).toHaveCount(0)
    }
    await drawer.getByRole('button', { name: '取消', exact: true }).click()
    await expect(drawer).toHaveCount(0)
    await expect(cell(page, 0, 'C')).toHaveValue('12.34')
  }
  expect(state.scrapQueries).toEqual([1, 1])
  expect(state.queries).toEqual([1])
  expect(state.sales).toEqual([])
  expect(state.saves).toEqual([])
})
