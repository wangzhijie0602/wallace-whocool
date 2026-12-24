import { storeSelector, selectStore, storeMenu } from './helpers/store-selection'
import { expect, test, type Page } from '@playwright/test'
import { groupDemand } from '../../src/utils/demand'
import { formatAmount, formatUnitPrice } from '../../src/utils/demand-price'
import type { DemandDelivery, DemandLedger, DemandSavedRecord, DemandSnapshot, DemandSummary } from '../../src/types/demand'
import ExcelJS from 'exceljs'
import JSZip from 'jszip'
import { readFile } from 'node:fs/promises'

test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-10-25T04:00:00Z'))
})

const accounts = [11, 22].map(id => ({ id, username: 'store-' + id, remark: '门店' + id, provinceCode: '13', cityCode: '130900', createdAt: '', updatedAt: '' }))
test('unit prices adapt precision for small values without floating point loss', () => {
  for (const [value, expected] of [['7.885','7.89'],['1.005','1.01'],['2.5','2.50'],['9.999','10.00'],['0.004','0.004000'],['0.01376083','0.01376'],['0.23654','0.2365'],['0.23655','0.2366'],['0.99999','1.00'],['0.099999','0.1000'],['0.00999999','0.01000'],['0.00000001','0.00000001'],['0','0.00'],['-1.005','-1.01'],['1234567890123456789.995','1234567890123456790.00']]) {
    expect(formatUnitPrice(value!)).toBe(expected)
  }
  expect(formatAmount('495.39')).toBe('495.39')
  expect(formatAmount('2.5')).toBe('2.50')
  expect(formatAmount('1.005')).toBe('1.01')
})
const user = { id: 3, username: 'member@example.com', roles: ['USER'], permissions: ['demand:access', 'goods:price:view'], directPermissions: [], enabled: true }
function delivery(index: number, account = 11): DemandDelivery {
  return { id: String(9000 + index), storeId: String(account), storeName: '门店' + account,
    billNo: 'PS' + index, upBillNo: index < 2 || index === 30 ? 'YH-MERGED' : '',
    deliverDate: index < 2 || index === 30 ? '2026-10-28' : '2026-09-28',
    supplierId: index < 2 || index === 30 ? '1' : '2', supplierName: index < 2 || index === 30 ? '供应商甲' : '供应商乙',
    billType: index < 2 || index === 30 ? 'YQS' : 'DQS' }
}
type Options = { ai?: boolean; fail?: boolean; failPage?: number; status?: number; duplicate?: boolean; delayed?: boolean; delayedPage?: number; emptyAccounts?: boolean; empty?: boolean; total?: number; summaryFail?: boolean; delayedSummary?: boolean; unmatched?: boolean; reportFail?: boolean; sourceOrder?: string; ledger?: DemandLedger; hidePrices?: boolean; historyReceipt?: string; debug?: boolean }
async function setup(page: Page, options: Options = {}) {
  if (options.debug) await page.addInitScript(id => localStorage.setItem(`wallace-whocool:show-debug:${id}`, 'true'), user.id)
  let release = () => {}, failed = false, summaryFailed = false, reportFailed = false
  const gate = new Promise<void>(resolve => { release = resolve })
  const calls: { account: number; page: number }[] = []
  const dateQueries: { page: number; start: string | null; end: string | null }[] = []
  const reports: { account: number; ids: string[] }[] = []
  const summaries: { account: number; ids: string[] }[] = []
  const ledgers: { account: number; ids: string[] }[] = []
  const records = new Map<number, { info: DemandSavedRecord; snapshot: DemandSnapshot }[]>()
  const deletions: { account: number; recordId: number }[] = []
  const testDelivery = (index: number, account: number): DemandDelivery => {
    const row = delivery(index, account)
    return options.sourceOrder && row.upBillNo ? { ...row, upBillNo: options.sourceOrder } : row
  }
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const url = new URL(route.request().url()), path = url.pathname.replace('/api', '')
    if (path === '/auth/me') return route.fulfill({ json: {
      ...user, roles: options.debug ? ['SUPER_ADMIN'] : user.roles, superAdmin: options.debug ?? false,
      permissions: [...(options.hidePrices ? ['demand:access'] : user.permissions),
        ...(options.ai ? ['ai:use', 'inventory:access', 'marinade:access', 'sales:access', 'scrap:access'] : [])],
    } })
    if (path === '/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === '/manyibao-accounts') return route.fulfill({ json: { items: options.emptyAccounts ? [] : accounts, total: options.emptyAccounts ? 0 : 2 } })
    const reportMatch = path.match(/^\/manyibao-accounts\/(\d+)\/demand\/report-unmatched$/)
    if (reportMatch) {
      const body = route.request().postDataJSON()
      expect(Object.keys(body)).toEqual(['deliveryIds'])
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      reports.push({ account: Number(reportMatch[1]), ids: body.deliveryIds })
      if (options.reportFail && !reportFailed) {
        reportFailed = true
        return route.fulfill({ status: 502, json: { message: '上报未完成，请重试' } })
      }
      return route.fulfill({ json: { reportedCount: options.unmatched ? 3 : 0, existingCount: 0 } })
    }
    const ledgerMatch = path.match(/^\/manyibao-accounts\/(\d+)\/demand\/ledger$/)
    if (ledgerMatch && options.ledger) {
      expect(route.request().method()).toBe('POST')
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      ledgers.push({ account: Number(ledgerMatch[1]), ids: route.request().postDataJSON().deliveryIds })
      return route.fulfill({ json: options.ledger })
    }
    if (path === '/manyibao-accounts/11/demand/records/1/analysis/stream') {
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      expect(url.searchParams.get('version')).toBe('0')
      const result = {
        facts: { period: '2026-10-28 至 2026-10-28', topic: '进货分析',
          metrics: [{ label: '本期货单', value: 1 }, { label: '本期物料', value: 1 },
            { label: '可比物料', value: 1 }, { label: '规格变化', value: 0 }, { label: '未匹配项', value: 0 }],
          details: ['鸡肉（千克）：2 → 4，采购量变化 +2（100%）'] },
        amountReview: ['鸡肉（千克）：本店基期 45，本期 54，进价变化 +9（20%）；共享参考价 85.75'],
        analysis: url.searchParams.has('conversationId') ? '请核对配送规格' : '鸡肉采购量增加 2 千克',
        conversationId: 'demand-session', retryable: false,
      }
      return route.fulfill({ contentType: 'text/event-stream', body: `event:done\ndata:${JSON.stringify(result)}\n\n` })
    }
    const recordMatch = path.match(/^\/manyibao-accounts\/(\d+)\/demand\/records(?:\/(\d+)(?:\/name)?)?$/)
    if (recordMatch) {
      const saved = records.get(Number(recordMatch[1])) ?? []
      if (recordMatch[2]) {
        const account = Number(recordMatch[1]), recordId = Number(recordMatch[2])
        const record = saved.find(record => record.info.id === recordId)
        if (!record) return route.fulfill({ status: 404 })
        if (route.request().method() === 'PATCH') {
          expect(route.request().headers()['x-csrf-token']).toBe('csrf')
          const { name, version } = route.request().postDataJSON()
          expect(version).toBe(record.info.version)
          record.info = { ...record.info, name, version: version + 1 }
          return route.fulfill({ json: record.info })
        }
        if (route.request().method() === 'DELETE') {
          expect(route.request().headers()['x-csrf-token']).toBe('csrf')
          deletions.push({ account, recordId })
          records.set(account, saved.filter(item => item.info.id !== recordId))
          return route.fulfill({ status: 204 })
        }
        return route.fulfill({ json: record.snapshot,
          headers: options.historyReceipt ? { 'x-background-task': options.historyReceipt } : undefined })
      }
      const current = Number(url.searchParams.get('page'))
      return route.fulfill({ json: { items: saved.slice((current - 1) * 10, current * 10).map(record => record.info),
        total: saved.length, page: current, size: 10 } })
    }
    const summaryMatch = path.match(/^\/manyibao-accounts\/(\d+)\/demand\/summary$/)
    if (summaryMatch) {
      const account = Number(summaryMatch[1]), ids = route.request().postDataJSON().deliveryIds as string[]
      summaries.push({ account, ids })
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      if (options.delayedSummary) await gate
      if (options.summaryFail && !summaryFailed) {
        summaryFailed = true
        return route.fulfill({ status: 502, json: { message: '明细获取失败，请重试' } })
      }
      const details = ids.map(id => testDelivery(Number(id) - 9000, account)), cached = summaries.length > 1
      const missingPrices = { price: null, amount: null, priceVaries: false, unitPrice: null }
      const summary: DemandSummary = {
        orderCount: groupDemand(details).length, deliveryCount: ids.length, lineCount: ids.length,
        cachedCount: cached ? ids.length : 0, fetchedCount: cached ? 0 : ids.length,
        goods: [...(options.unmatched ? ['U1', 'U2'].map(code => ({ ...missingPrices, code, name: '未匹配物品' + code, specification: '未匹配规格', unit: '箱', quantity: code === 'U2' ? '12345678.12345678' : '1', missingQuantityLines: 0, mapping: { materialCode: '', materialName: '', standardUnit: '', factor: null, conversionUnit: '', quantity: null, status: '配送编码未匹配' } })) : []), ...(options.unmatched ? [{...missingPrices,code:'D1',name:'单位不一致鸡肉',specification:'1克/包',unit:'包',quantity:'1',missingQuantityLines:0,mapping:{materialCode:'M1',materialName:'标准鸡肉',standardUnit:'克',factor:'10',conversionUnit:'克',quantity:null,status:'配送单位不一致：包 / 箱'}}] : []), { code: 'D1', name: '汇总鸡肉', specification: '10克/箱', unit: '箱', quantity: String(ids.length), price:'2.5', unitPrice:'0.25', amount:String(ids.length * 2.5), priceVaries:false, missingQuantityLines: 0,
          mapping: { materialCode: 'M1', materialName: '标准鸡肉', standardUnit: '克', factor: '10', conversionUnit: '克', quantity: String(ids.length * 10), status: '已匹配', correction: '按包装规格还原：0.3333箱 ≈ 2瓶' } }],
        stock: [{ code: 'M1', name: '标准鸡肉', unit: '克', quantity: String(ids.length * 10), issueLines: 0 }],
        sources: details.map(info => ({ info, fetchedAt: '2026-10-28T02:00:00+08:00', previouslyCached: cached,
          lines: [{ id: 'L' + info.id, code: 'D1', name: '汇总鸡肉', specification: '10克/箱', unit: '箱', quantity: '1', requireQty: '1', price: '2.5', amount: '2.5' }] })),
      }
      const dates = details.map(info => info.deliverDate).sort()
      const saved = records.get(account) ?? []
      const startDate = dates[0]!, endDate = dates.at(-1)!
      const range = startDate === endDate ? startDate : `${startDate} 至 ${endDate}`
      const info = { id: summaries.length, name: `${details[0]!.storeName} ${range} 要货`, version: 0, savedAt: new Date().toISOString(), startDate, endDate,
        orderCount: summary.orderCount, lineCount: summary.lineCount, deliveryDates: [...new Set(dates)].reverse() }
      saved.unshift({ info, snapshot: { summary, ledger: structuredClone(options.ledger ?? { frozen: [], dry: [], unclassified: [] }) } })
      records.set(account, saved)
      return route.fulfill({ json: summary })
    }
    const match = path.match(/^\/manyibao-accounts\/(\d+)\/demand\/query$/)
    if (match) {
      const account = Number(match[1]), current = Number(url.searchParams.get('page'))
      calls.push({ account, page: current })
      expect(url.searchParams.get('source')).toBe('driver')
      expect(route.request().method()).toBe('POST')
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      if (account === 11 && (options.delayed || options.delayedPage === current)) await gate
      if (options.fail && !failed && current === (options.failPage || 1)) {
        failed = true
        return route.fulfill({ status: options.status || 502, json: { message: options.status === 429 ? '满意堡要求暂停请求，请至少60秒后重试' : '满意堡暂不可用，请重试' } })
      }
      const month = url.searchParams.get('month')
      const start = url.searchParams.get('startDate'), end = url.searchParams.get('endDate')
      if (start || end) dateQueries.push({ page: current, start, end })
      const all = (options.empty ? [] : Array.from({ length: account === 11 ? options.total ?? 31 : 1 }, (_, index) => testDelivery(index, account)))
        .filter(row => (!month || row.deliverDate.startsWith(month + '-'))
          && (!start || row.deliverDate >= start) && (!end || row.deliverDate <= end))
      const items = all.slice((current - 1) * 30, current * 30)
      if (options.duplicate && current === 2) items[0] = testDelivery(0, account)
      return route.fulfill({ json: { items, total: all.length, page: current, size: 30 } })
    }
    return route.fulfill({ status: 404, json: { message: path } })
  })
  return { calls, dateQueries, release, summaries, reports, ledgers, deletions }
}

test('a queued demand summary is visible in the bell and can be opened after reloading', async ({ page }) => {
  await setup(page)
  const taskId = '306a9a86-ae60-47d2-88e3-dbdea3a7989d'
  const timestamp = '2026-10-25T04:00:00Z'
  let submitted = 0
  let complete = false
  let unread = true
  let resultUnavailable = true
  await page.route('**/api/manyibao-accounts/11/demand/summary', async route => {
    expect(route.request().headers()['prefer']).toBe('respond-async')
    submitted++
    await route.fulfill({ status: 202, json: { taskId } })
  })
  await page.route('**/api/background-tasks', route => route.fulfill({ json: submitted ? [{
    id: taskId, kind: 'DEMAND_SUMMARY', accountId: 11, createdAt: timestamp,
    status: complete ? 'SUCCEEDED' : 'RUNNING', finishedAt: complete ? timestamp : null,
    unread: complete && unread, error: null,
  }] : [] }))
  await page.route('**/api/background-tasks/events', route => route.fulfill({
    contentType: 'text/event-stream', body: 'event: changed\ndata: 1\n\n',
  }))
  await page.route(`**/api/background-tasks/${taskId}/result`, route => complete && resultUnavailable
    ? route.fulfill({ status: 502, json: { message: '暂时无法读取结果' } })
    : complete
    ? route.fulfill({ json: {
      summary: { goods: [], sources: [], stock: [], orderCount: 1, deliveryCount: 1, lineCount: 0 },
      ledger: { frozen: [], dry: [], unclassified: [] },
    } })
    : route.fulfill({ status: 202 }))
  await page.route(`**/api/background-tasks/${taskId}/read`, route => {
    unread = false
    return route.fulfill({ status: 204 })
  })

  await page.goto('/demand?accountId=11&view=fetch&mode=advanced')
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  await expect.poll(() => submitted).toBe(1)
  await page.reload()
  const bell = page.getByRole('button', { name: /系统消息/ })
  await bell.click()
  const inbox = page.getByRole('region', { name: '系统消息' })
  await expect(inbox).toContainText('处理中')
  complete = true
  await expect(bell).toHaveAccessibleName('系统消息，1 条未读', { timeout: 20000 })
  await expect(inbox).toContainText('已完成')
  await inbox.getByRole('button', { name: '查看结果' }).click()
  const result = page.getByRole('dialog', { name: '要货汇总' })
  await expect(result.getByText('暂时无法读取结果')).toBeVisible()
  expect(unread).toBe(true)
  resultUnavailable = false
  await result.getByRole('button', { name: '重新读取', exact: true }).click()
  await expect(result.getByRole('tab', { name: '货物汇总', exact: true })).toBeVisible()
  await expect(result.getByRole('tab', { name: '明细', exact: true })).toHaveCount(0)
  await expect(result.getByRole('tab', { name: '货物汇总' })).toBeVisible()
  await result.getByRole('tab', { name: '台账', exact: true }).click()
  await expect(result.getByRole('table', { name: '冻货台账' })).toBeVisible()
  await expect.poll(() => unread).toBe(false)
  expect(submitted).toBe(1)
})

async function pendingDemand(page: Page) {
  await setup(page)
  await page.addInitScript(() => {
    Object.defineProperty(window, 'EventSource', { value: class extends EventTarget {
      forward = (event: Event) => this.dispatchEvent(new Event((event as CustomEvent<string>).detail))
      constructor() {
        super()
        window.addEventListener('test-stream', this.forward)
        queueMicrotask(() => this.dispatchEvent(new Event('open')))
      }
      close() { window.removeEventListener('test-stream', this.forward) }
    } })
  })
  const taskId = '306a9a86-ae60-47d2-88e3-dbdea3a7989d'
  const state = { reads: 0, complete: false, acknowledged: false }
  await page.route('**/api/background-tasks', route => route.fulfill({ json: [] }))
  await page.route('**/api/manyibao-accounts/11/demand/summary', route => route.fulfill({ status: 202, json: { taskId } }))
  await page.route(`**/api/background-tasks/${taskId}/result`, route => {
    state.reads++
    return state.complete ? route.fulfill({ json: {
      summary: { goods: [], sources: [] }, ledger: { frozen: [], dry: [], unclassified: [] },
    } }) : route.fulfill({ status: 202 })
  })
  await page.route(`**/api/background-tasks/${taskId}/read`, route => {
    state.acknowledged = true
    return route.fulfill({ status: 204 })
  })
  await page.goto('/demand?accountId=11&view=fetch&mode=advanced')
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  await expect.poll(() => state.reads).toBe(1)
  await settledFrames(page)
  const emit = (...events: string[]) => page.evaluate(types => {
    for (const detail of types) window.dispatchEvent(new CustomEvent('test-stream', { detail }))
  }, events)
  return { state, emit }
}

for (const width of [1280, 390]) {
  test(`task result wakes on a burst or reconnect at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 844 })
    const { state, emit } = await pendingDemand(page)
    await page.clock.fastForward(3000)
    await settledFrames(page)
    expect(state.reads).toBe(1)
    state.complete = true
    if (width === 390) await emit('error', 'open')
    else await emit('changed', 'changed', 'changed')
    const dialog = page.getByRole('dialog', { name: 'YH-MERGED · 货物明细', exact: true })
    await expect(dialog).toContainText('暂无对应货物', { timeout: 1200 })
    await expect.poll(() => state.acknowledged).toBe(true)
    expect(state.reads).toBe(2)
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  })
}

test('task result is recovered when an online stream misses the event', async ({ page }) => {
  const { state } = await pendingDemand(page)
  state.complete = true
  await page.clock.fastForward(15100)
  await expect.poll(() => state.acknowledged).toBe(true)
  expect(state.reads).toBe(2)
})

test('task result polling resumes offline and stops on close and store change', async ({ page }) => {
  const { state, emit } = await pendingDemand(page)
  await emit('error')
  await page.clock.fastForward(1600)
  await expect.poll(() => state.reads).toBe(2)
  await page.getByRole('dialog').getByRole('button', { name: '关闭', exact: true }).click()
  await selectStore(page, '22')
  await expect(demandRows(page)).toHaveCount(1)
  state.complete = true
  await emit('open', 'changed')
  await page.clock.fastForward(16000)
  await settledFrames(page)
  expect(state.reads).toBe(2)
  expect(state.acknowledged).toBe(false)
  await expect(page.getByRole('dialog')).not.toBeVisible()
})

test('a failed task refreshes system messages even without a live event stream', async ({ page }) => {
  await setup(page)
  const taskId = '306a9a86-ae60-47d2-88e3-dbdea3a7989d'
  const timestamp = '2026-10-25T04:00:00Z'
  let failed = false
  let failedListReads = 0
  await page.route('**/api/background-tasks/events', route => route.fulfill({ status: 204 }))
  await page.route('**/api/background-tasks', route => {
    if (failed) failedListReads++
    return route.fulfill({ json: failed ? [{
      id: taskId, kind: 'DEMAND_SUMMARY', accountId: 11, createdAt: timestamp, finishedAt: timestamp,
      status: 'FAILED', unread: false, error: '上游暂时不可用',
    }] : [] })
  })
  await page.route('**/api/manyibao-accounts/11/demand/summary', route => route.fulfill({ status: 202, json: { taskId } }))
  await page.route('**/api/background-tasks/' + taskId + '/result', route => {
    failed = true
    return route.fulfill({
      status: 502, headers: { 'x-background-task': taskId },
      json: { message: '上游暂时不可用' },
    })
  })
  await page.route('**/api/background-tasks/' + taskId + '/read', route => route.fulfill({ status: 204 }))

  await page.goto('/demand?accountId=11&view=fetch&mode=advanced')
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  await expect(page.getByRole('dialog', { name: 'YH-MERGED · 货物明细', exact: true }))
    .toContainText('上游暂时不可用')
  await expect.poll(() => failedListReads).toBeGreaterThan(0)
})

test('only an opened demand result is acknowledged in the original view or history', async ({ page }) => {
  const taskId = '306a9a86-ae60-47d2-88e3-dbdea3a7989d'
  const historyId = '62ff2636-98a2-4aaf-8e85-b014af04458d'
  await setup(page, { historyReceipt: historyId })
  const reads: string[] = []
  await page.route('**/api/background-tasks/*/read', route => {
    reads.push(new URL(route.request().url()).pathname.split('/').at(-2)!)
    return route.fulfill({ status: 204 })
  })
  await page.goto('/demand?accountId=11&view=fetch&mode=advanced')
  const openDetails = page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true })
  const details = page.getByRole('dialog', { name: 'YH-MERGED · 货物明细', exact: true })
  await openDetails.click()
  let dialog = details
  await expect(dialog.getByRole('table', { name: '货物汇总' })).toContainText('汇总鸡肉')
  await dialog.getByRole('button', { name: '关闭' }).click()
  await page.getByRole('tab', { name: '我的要货' }).click()
  await expect(page.getByRole('button', { name: '查看记录' })).toBeVisible()
  expect(reads).toEqual([])
  await page.getByRole('button', { name: '查看记录' }).click()
  dialog = page.getByRole('dialog', { name: /门店11.*要货/ })
  await expect(dialog.getByRole('table', { name: '货物汇总' })).toContainText('汇总鸡肉')
  await expect.poll(() => reads).toEqual([historyId])
  await dialog.getByRole('button', { name: '关闭' }).click()

  await page.route('**/api/manyibao-accounts/11/demand/summary', route => route.fulfill({ status: 202, json: { taskId } }))
  await page.route(`**/api/background-tasks/${taskId}/result`, route => route.fulfill({
    json: { summary: { goods: [], sources: [] }, ledger: { frozen: [], dry: [], unclassified: [] } },
  }))
  await page.getByRole('tab', { name: '要货', exact: true }).click()
  await openDetails.click()
  await expect(details).toContainText('暂无对应货物')
  await expect.poll(() => reads).toEqual([historyId, taskId])
})
function demandRows(page: Page) {
  return page.getByRole('table', { name: '要货货单' }).locator('tbody').getByRole('row')
}

async function setMonth(page: Page, value: string) {
  const [, month] = value.split('-')
  await page.getByRole('button', { name: /^选择配送日期，/ }).click()
  const picker = page.getByRole('dialog', { name: '配送日期选择器' })
  await picker.getByRole('button', { name: '按月' }).click()
  await picker.locator('.el-month-table td').nth(Number(month) - 1).click()
  await expect(picker).toBeHidden()
  await expect(page.getByRole('button', { name: '选择配送日期，' + value.replace('-', '年') + '月' })).toBeVisible()
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
}

for (const width of [1280, 360]) {
  test(`要货简单模式在 ${width}px 按日期汇总全部货单`, async ({ page }) => {
    await page.setViewportSize({ width, height: 850 })
    const { calls, dateQueries, summaries } = await setup(page, { total: 34 })
    await page.goto('/demand?accountId=11&view=fetch')
    const confirm = page.getByRole('button', { name: '确定', exact: true })
    const advanced = page.getByRole('button', { name: '高级模式', exact: true })
    await expect(confirm).toBeDisabled()
    await setMonth(page, '2026-09')
    expect(calls).toEqual([])
    const confirmBox = (await confirm.boundingBox())!
    const advancedBox = (await advanced.boundingBox())!
    expect(advancedBox.y).toBeCloseTo(confirmBox.y, 0)
    expect(advancedBox.x).toBeGreaterThan(confirmBox.x + confirmBox.width)
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    await confirm.click()
    const result = page.getByRole('dialog', { name: '货物汇总', exact: true })
    await expect(result.getByRole('table', { name: '货物汇总' })).toBeVisible()
    expect(dateQueries).toEqual([1, 2].map(page => ({ page, start: '2026-09-01', end: '2026-09-30' })))
    expect(summaries[0]!.ids).toEqual(Array.from({ length: 34 }, (_, index) => index)
      .filter(index => ![0, 1, 30].includes(index)).map(index => String(9000 + index)))
    await result.getByRole('button', { name: '关闭', exact: true }).click()
    await advanced.click()
    await expect(demandRows(page).first()).toBeVisible()
    const date = page.getByRole('button', { name: '选择配送日期，全部日期' })
    const back = page.getByRole('button', { name: '返回简单模式', exact: true })
    const dateBox = (await date.boundingBox())!
    const backBox = (await back.boundingBox())!
    expect(backBox.y).toBeCloseTo(dateBox.y, 0)
    expect(backBox.x).toBeGreaterThan(dateBox.x + dateBox.width)
    await back.click()
    await expect(demandRows(page)).toHaveCount(0)
    await expect(page.getByRole('button', { name: '选择配送日期，2026年09月' })).toBeVisible()
  })
}
async function clearDeliveryDate(page: Page) {
  await page.getByRole('button', { name: /^选择配送日期，/ }).click()
  const picker = page.getByRole('dialog', { name: '配送日期选择器' })
  await picker.getByRole('button', { name: '清除日期' }).click()
  await expect(picker).toBeHidden()
  await expect(page.getByRole('button', { name: '选择配送日期，全部日期' })).toBeVisible()
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
}

async function settledFrames(page: Page) {
  await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))))
}

async function requestNextDemandPage(page: Page) {
  await expect(demandRows(page)).toHaveCount(29)
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await settledFrames(page)
  await page.mouse.wheel(0, 100)
}

async function loadTwoPageFixture(page: Page) {
  await requestNextDemandPage(page)
  // 第二页的货单合并到已有分组，两页加载前后都是 29 行，需等待分页真正结束。
  await expect(page.getByTestId('demand-load-state')).toHaveText('已到底部')
  await expect(demandRows(page)).toHaveCount(29)
}

test('grouping preserves dates suppliers types stores and independent single bills', () => {
  const first = delivery(0), second = delivery(1)
  const groups = groupDemand([first, second,
    { ...second, id: '3', deliverDate: '2026-10-29' }, { ...second, id: '4', supplierId: 'other' },
    { ...second, id: '5', billType: 'DQS' }, { ...second, id: '6', storeId: 'other' },
    { ...second, id: '7', upBillNo: 'PS-single' }, { ...second, id: '8', upBillNo: 'PS-single' }])
  expect(groups).toHaveLength(7)
  expect(groups.find(group => group.info.id === first.id)!.children).toHaveLength(2)
  expect(groups[0]!.info.deliverDate).toBe('2026-10-29')
  expect(groups.map(group => group.info.deliverDate)).toEqual(groups.map(group => group.info.deliverDate).sort().reverse())
  expect(groups.filter(group => group.format === 'single')).toHaveLength(2)
})

test('YS driver orders group across pages and open details for all loaded delivery IDs', async ({ page }) => {
  const orderNo = 'YS202611050000000000_101'
  const { summaries } = await setup(page, { sourceOrder: orderNo })
  await page.goto('/demand?view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  const row = page.getByRole('row').filter({ hasText: orderNo })
  await expect(row).toHaveCount(1)
  await row.getByRole('button', { name: `查看明细 ${orderNo} 9000` }).click()
  await expect(page.getByRole('dialog', { name: `${orderNo} · 货物明细` })).toBeVisible()
  // 弹窗可见时，明细请求可能还没到达路由拦截器。
  await expect.poll(() => summaries).toEqual([{ account: 11, ids: ['9000', '9001', '9030'] }])
})

for (const date of ['2026-10-01T04:00:00Z', '2026-10-11T04:00:00Z', '2026-10-31T04:00:00Z']) {
  test(`initial loading on ${date} fetches only the first page`, async ({ page }) => {
    await page.clock.setFixedTime(new Date(date))
    const { calls } = await setup(page, { total: 121 })
    await page.goto('/demand?view=fetch&mode=advanced')
    await expect(demandRows(page)).toHaveCount(29)
    await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
    expect(calls.map(call => call.page)).toEqual([1])
  })
}

test('one initial page preserves filters, multiselect, cross-page grouping and refresh', async ({ page }, testInfo) => {
  const { calls } = await setup(page)
  await page.goto('/demand?view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  await expect(page.getByRole('heading')).toHaveCount(0)
  await expect(page.getByRole('navigation', { name: '货单分类' })).toHaveCount(0)
  await expect(page.getByRole('columnheader', { name: '业务类型', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '刷新货单' })).toHaveCount(0)
  expect(calls).toEqual([{ account: 11, page: 1 }, { account: 11, page: 2 }])
  await page.getByRole('checkbox', { name: '选择货单 YH-MERGED 9000', exact: true }).check()
  await expect(page.locator('.demand-selection')).toContainText('已选 1 张货单')
  await page.screenshot({path:testInfo.outputPath('demand-list-alignment.png')})
  await expect(page.getByLabel('供应商', { exact: true })).toHaveCount(0)
  await expect(page.getByLabel('业务类型', { exact: true })).toHaveCount(0)
  await setMonth(page, '2026-09')
  await expect(page.locator('.demand-table tbody > tr')).toHaveCount(28)
  await page.locator('.demand-filters').screenshot({path:testInfo.outputPath('demand-filters.png')})
  await page.getByRole('button', { name: /^选择配送日期，/ }).click()
  const picker = page.getByRole('dialog', { name: '配送日期选择器' })
  await picker.screenshot({path:testInfo.outputPath('month-picker.png')})
  await picker.getByText('十月',{exact:true}).click()
  await expect(page.locator('.demand-table tbody > tr')).toHaveCount(1)
  await setMonth(page, '2026-09')
  await expect(page.locator('.demand-selection')).toContainText('1 张在当前筛选外')
  await page.getByRole('checkbox', { name: '全选当前筛选结果' }).check()
  await expect(page.locator('.demand-selection')).toContainText('已选 29 张货单')
  await expect(page.getByRole('searchbox', { name: '搜索货单' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '重置筛选' })).toHaveCount(0)
  await clearDeliveryDate(page)
  await expect(page.locator('.demand-panel')).toHaveAttribute('aria-busy', 'false')
  const beforeReload = calls.length
  await page.reload()
  await expect.poll(() => calls.length).toBe(beforeReload + 1)
  await expect(page.getByRole('button', { name: '刷新货单' })).toHaveCount(0)
  await expect(page.locator('.demand-selection')).toContainText('已选 0 张货单')
  expect(calls.at(-1)).toEqual({ account: 11, page: 1 })
})

test('a new downward gesture at bottom loads one next page without duplicates and stops at last page', async ({ page }) => {
  const { calls, release } = await setup(page, { total: 61, delayedPage: 2 })
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect(demandRows(page)).toHaveCount(29)
  await expect(page.getByRole('button', { name: '刷新货单' })).toHaveCount(0)
  await settledFrames(page)
  expect(calls.map(call => call.page)).toEqual([1])
  // 第一次滚动只到达底部，同一手势的后续事件也不能加载。
  await page.evaluate(() => {
    window.dispatchEvent(new WheelEvent('wheel', { deltaY: 100000 }))
    window.scrollTo(0, document.documentElement.scrollHeight)
    window.dispatchEvent(new WheelEvent('wheel', { deltaY: 100 }))
  })
  await settledFrames(page)
  expect(calls.map(call => call.page)).toEqual([1])
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 100)
  await expect.poll(() => calls.map(call => call.page)).toEqual([1, 2])
  // 等待下一页远端响应时，本地明细/汇总入口仍可使用。
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  await expect(page.getByRole('dialog').getByRole('table', { name: '货物汇总', exact: true })).toBeVisible()
  await page.getByRole('dialog').getByRole('button', { name: '关闭', exact: true }).click()
  await page.mouse.wheel(0, 5000)
  await page.mouse.wheel(0, 5000)
  expect(calls.map(call => call.page)).toEqual([1, 2])
  release()
  await expect(demandRows(page)).toHaveCount(58)
  await expect(page.getByRole('button', { name: '刷新货单' })).toHaveCount(0)
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await settledFrames(page)
  expect(calls.map(call => call.page)).toEqual([1, 2])
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 100)
  await expect(demandRows(page)).toHaveCount(59)
  await expect(page.getByTestId('demand-load-state')).toHaveText('已到底部')
  await page.mouse.wheel(0, 5000)
  await settledFrames(page)
  expect(calls.map(call => call.page)).toEqual([1, 2, 3])
})

test('touch scrolling must start a new swipe at the bottom for each page', async ({ page }) => {
  const { calls } = await setup(page, { total: 61 })
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect(demandRows(page)).toHaveCount(29)
  const touch = async (type: 'touchstart' | 'touchmove', y: number) => {
    await page.evaluate(({ type, y }) => {
      window.dispatchEvent(new TouchEvent(type, {
        touches: [new Touch({ identifier: 1, target: document.body, clientX: 100, clientY: y })],
      }))
    }, { type, y })
  }
  await touch('touchstart', 500)
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await settledFrames(page)
  await touch('touchmove', 400)
  await settledFrames(page)
  expect(calls.map(call => call.page)).toEqual([1])
  await touch('touchstart', 500)
  await touch('touchmove', 400)
  await expect(demandRows(page)).toHaveCount(58)
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await settledFrames(page)
  await touch('touchmove', 300)
  await settledFrames(page)
  expect(calls.map(call => call.page)).toEqual([1, 2])
  await touch('touchstart', 500)
  await touch('touchmove', 400)
  await expect(demandRows(page)).toHaveCount(59)
  expect(calls.map(call => call.page)).toEqual([1, 2, 3])
})

test('日期筛选前后均在列表底部再次下滑加载下一页', async ({ page }) => {
  const { calls } = await setup(page, { total: 61 })
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect(demandRows(page)).toHaveCount(29)
  await expect(page.getByRole('button', { name: '刷新货单' })).toHaveCount(0)
  await setMonth(page, '2026-09')
  const loadState = page.getByTestId('demand-load-state')
  await expect(loadState).toHaveText('向下滚动加载下一页')
  await loadState.scrollIntoViewIfNeeded()
  await settledFrames(page)
  expect(calls.map(call => call.page)).toEqual([1, 1])
  await page.mouse.wheel(0, 100)
  await expect(demandRows(page)).toHaveCount(58)
  await expect(page.getByTestId('demand-load-state')).toHaveText('已到底部')
  await clearDeliveryDate(page)
  await expect(demandRows(page)).toHaveCount(29)
  await expect(loadState).toHaveText('向下滚动加载下一页')
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  await settledFrames(page)
  await page.waitForTimeout(250)
  await page.mouse.wheel(0, 5000)
  await expect(demandRows(page)).toHaveCount(58)
  expect(calls.map(call => call.page)).toEqual([1, 1, 2, 1, 2])
})

test('switching account during page two drops stale results and stops old pagination', async ({ page }) => {
  const { calls, release } = await setup(page, { total: 91, delayedPage: 2 })
  await page.goto('/demand?accountId=11&view=fetch&mode=advanced')
  await requestNextDemandPage(page)
  await expect.poll(() => calls.filter(call => call.account === 11).length).toBe(2)
  await selectStore(page, '22')
  await expect(demandRows(page)).toHaveCount(1)
  release()
  await settledFrames(page)
  await expect(storeSelector(page)).toHaveAttribute('data-store-id', '22')
  expect(calls.filter(call => call.account === 11).map(call => call.page)).toEqual([1, 2])
  expect(calls.filter(call => call.account === 22).map(call => call.page)).toEqual([1])
})

test('leaving page during first request cancels pagination', async ({ page }) => {
  const { calls, release } = await setup(page, { delayed: true })
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect.poll(() => calls.length).toBe(1)
  await page.getByRole('link', { name: '首页', exact: true }).click()
  release()
  await expect(page).toHaveURL(/\/$/)
  await settledFrames(page)
  expect(calls).toEqual([{ account: 11, page: 1 }])
})

test('duplicate next page pauses until refresh and never appends bad data', async ({ page }) => {
  await setup(page, { duplicate: true, total: 91 })
  await page.goto('/demand?view=fetch&mode=advanced')
  await requestNextDemandPage(page)
  await expect(page.getByText('货单列表发生变化或分页不完整，请刷新后重新选择。')).toBeVisible()
  await expect(demandRows(page)).toHaveCount(29)
  await expect(page.getByRole('checkbox', { name: '全选当前筛选结果' })).toBeDisabled()
  await expect(page.getByTestId('demand-load-state')).toHaveText('货单列表发生变化，请刷新后继续。')
})

test('page failure preserves rows and requires deliberate retry without scroll retry storms', async ({ page }) => {
  const { calls } = await setup(page, { fail: true, failPage: 2, total: 91, status: 429 })
  await page.goto('/demand?view=fetch&mode=advanced')
  await requestNextDemandPage(page)
  await expect(page.getByText('满意堡要求暂停请求，请至少60秒后重试')).toBeVisible()
  await page.getByTestId('demand-load-state').scrollIntoViewIfNeeded()
  await page.mouse.wheel(0, 5000)
  await settledFrames(page)
  expect(calls.map(call => call.page)).toEqual([1, 2])
  await page.getByRole('button', { name: '重试加载' }).click()
  await expect(demandRows(page)).toHaveCount(58)
  expect(calls.map(call => call.page)).toEqual([1, 2, 2])
})

test('first-page failure supports refresh and reloads only the first page', async ({ page }) => {
  const { calls } = await setup(page, { fail: true })
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect(page.getByText('满意堡暂不可用，请重试')).toBeVisible()
  await page.reload()
  await expect(demandRows(page)).toHaveCount(29)
  expect(calls.map(call => call.page)).toEqual([1, 1])
})

test('account management stays in demand and preserves selection until active account is deleted', async ({ page }, testInfo) => {
  const { calls }=await setup(page)
  let managed=accounts.map(account=>({...account}))
  await page.route(/\/api\/manyibao-accounts(?:\/\d+)?(?:\?.*)?$/,async route=>{
    const method=route.request().method(),url=new URL(route.request().url()),id=Number(url.pathname.split('/').at(-1))
    if(method==='GET') return route.fulfill({json:{items:managed,total:managed.length}})
    if(method==='POST') {managed.push({...managed[0]!,...route.request().postDataJSON(),id:33});return route.fulfill({status:201,body:''})}
    if(method==='PUT') {const {username,remark}=route.request().postDataJSON();managed=managed.map(account=>account.id===id?{...account,username,remark}:account);return route.fulfill({status:204,body:''})}
    if(method==='DELETE') {managed=managed.filter(account=>account.id!==id);return route.fulfill({status:204,body:''})}
    return route.fallback()
  })
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect(demandRows(page)).toHaveCount(29)
  const selected=page.getByRole('checkbox',{name:'选择货单 YH-MERGED 9000',exact:true})
  await selected.check()
  await page.locator('.header-account').screenshot({path:testInfo.outputPath('demand-account-bar.png')})
  await selectStore(page, 'manage')
  const manager=page.getByRole('dialog',{name:'管理满意堡账号',exact:true})
  await expect(manager).toBeVisible()
  await manager.getByRole('row').filter({hasText:'store-11'}).getByRole('button',{name:'编辑',exact:true}).click()
  const editor=page.getByRole('dialog',{name:'编辑满意堡账号',exact:true})
  await editor.getByLabel('备注',{exact:true}).fill('新备注')
  await editor.getByRole('button',{name:'保存账号',exact:true}).click()
  await expect(editor).not.toBeVisible()
  await expect(storeSelector(page)).toHaveText('新备注')
  await manager.locator('.table-toolbar').getByRole('button',{name:'添加账号',exact:true}).click()
  const add=page.getByRole('dialog',{name:'添加满意堡账号',exact:true})
  await add.getByLabel('满意堡账号',{exact:true}).fill('store-new')
  await add.getByLabel('密码',{exact:true}).fill('test-password')
  await add.getByRole('combobox', { name: '地区', exact: true }).fill('沧州')
  await page.getByRole('option', { name: '沧州市', exact: true }).click()
  await add.getByRole('button',{name:'保存账号',exact:true}).click()
  await expect(add).not.toBeVisible()
  await manager.screenshot({path:testInfo.outputPath('account-manager.png')})
  await manager.locator('.el-dialog__headerbtn').click()
  await expect(manager).toBeHidden()
  await storeSelector(page).click()
  await expect(storeMenu(page).getByRole('menuitem')).toHaveCount(4)
  await page.keyboard.press('Escape')
  await expect(selected).toBeChecked()
  expect(calls).toHaveLength(1)
  await expect(page).toHaveURL(url => url.pathname === '/demand' && url.searchParams.get('accountId') === '11' && url.searchParams.get('view') === 'fetch')
  await selectStore(page, 'manage')
  await manager.getByRole('row').filter({hasText:'store-11'}).getByRole('button',{name:'删除',exact:true}).click()
  await page.getByRole('button',{name:'确认删除',exact:true}).click()
  await expect(storeSelector(page)).toHaveAttribute('data-store-id', '22')
  await expect(demandRows(page)).toHaveCount(1)
  expect(calls.at(-1)).toEqual({account:22,page:1})
  await expect(page).toHaveURL(url => url.pathname === '/demand' && url.searchParams.get('accountId') === '22' && url.searchParams.get('view') === 'fetch')
})

test('empty accounts shows setup entry without upstream calls', async ({ page }) => {
  const { calls } = await setup(page, { emptyAccounts: true })
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect(page.getByText('请先添加满意堡账号，再获取货单。')).toBeVisible()
  expect(calls).toHaveLength(0)
})

for (const width of [1099, 360]) {
  test(`单张司机货单 PDF 可在 ${width}px 视口下载并重试`, async ({ page }) => {
    await page.setViewportSize({ width, height: 901 })
    await setup(page)
    const row = { ...delivery(0), id: 'driver:2657136', upBillNo: 'YS-PDF', billNo: 'YS-PDF' }
    const pdf = Buffer.from('%PDF-1.7\n%âãÏÓ\n%%EOF\n', 'latin1')
    const filename = '门店送货单_YS-PDF.pdf'
    let attempts = 0
    await page.route('**/api/manyibao-accounts/11/demand/query?*', route =>
      route.fulfill({ json: { items: [row], total: 1, page: 1, size: 30 } }))
    await page.route('**/api/manyibao-accounts/11/demand/deliveries/*/pdf', async route => {
      const id = decodeURIComponent(new URL(route.request().url()).pathname.split('/').at(-2)!)
      expect(id).toBe(row.id)
      expect(route.request().method()).toBe('POST')
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      if (++attempts === 1) return route.fulfill({ status: 502, json: { message: '货单 PDF 暂不可用' } })
      return route.fulfill({ body: pdf, contentType: 'application/pdf',
        headers: { 'cache-control': 'no-store', 'content-disposition': "attachment; filename*=UTF-8''" + encodeURIComponent(filename) } })
    })
    await page.goto('/demand?accountId=11&view=fetch&mode=advanced')
    const button = page.getByRole('button', { name: '下载货单 YS-PDF' })
    await expect(page.getByRole('columnheader', { name: '功能', includeHidden: true })).toHaveCount(1)
    await expect(page.getByRole('button', { name: '查看明细 YS-PDF driver:2657136' })).toBeVisible()
    await button.click()
    await expect(page.getByText('货单 PDF 暂不可用')).toBeVisible()
    const result = page.waitForEvent('download')
    await button.click()
    const downloaded = await result
    expect(downloaded.suggestedFilename()).toBe(filename)
    expect(await readFile((await downloaded.path())!)).toEqual(pdf)
    expect(attempts).toBe(2)
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width)
  })
}

test('手机配送日期可切换按日并把起止日期提交给司机货单接口', async ({ page }) => {
  const { dateQueries } = await setup(page)
  await page.setViewportSize({ width: 360, height: 800 })
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect(demandRows(page)).toHaveCount(29)
  await page.getByRole('button', { name: '选择配送日期，全部日期' }).click()
  const picker = page.getByRole('dialog', { name: '配送日期选择器' })
  await picker.getByRole('button', { name: '按日' }).click()
  const calendar = picker.locator('.el-date-range-picker')
  await expect.poll(async () => {
    const bounds = await calendar.boundingBox()
    return Boolean(bounds && bounds.x >= 0 && bounds.x + bounds.width <= 360)
  }).toBe(true)
  const days = calendar.locator('.is-left td.available')
  await days.getByText('27', { exact: true }).click()
  await days.getByText('28', { exact: true }).click()
  await expect(demandRows(page)).toHaveCount(1)
  const dateCell = demandRows(page).getByRole('cell').nth(1)
  const orderCell = demandRows(page).getByRole('cell').nth(2)
  await expect(dateCell).toHaveText('2026-10-28')
  await expect(orderCell).toHaveText('YH-MERGED')
  const dateBounds = await dateCell.boundingBox()
  const orderBounds = await orderCell.boundingBox()
  expect(dateBounds!.y + dateBounds!.height).toBeLessThanOrEqual(orderBounds!.y)
  await expect(page.getByTestId('demand-load-state')).toHaveText('已到底部')
  await expect(page.getByText(/已获取 \d+ \/ \d+ 张货单/)).toHaveCount(0)
  await expect(page.getByRole('columnheader', { name: '门店' })).toHaveCount(0)
  await expect(demandRows(page)).not.toContainText('门店11')
  expect(dateQueries).toEqual([{ page: 1, start: '2026-10-27', end: '2026-10-28' }])
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(360)
  await page.getByRole('button', { name: '选择配送日期，2026-10-27 至 2026-10-28' }).click()
  await picker.getByRole('button', { name: '清除日期' }).click()
  await expect(demandRows(page)).toHaveCount(29)
})

test('empty records and mobile layout stop after the first page', async ({ page }) => {
  const { calls } = await setup(page, { empty: true })
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect(page.getByText('当前账号暂无货单。')).toBeVisible()
  await expect(page.getByTestId('demand-load-state')).toHaveText('已到底部')
  await page.mouse.wheel(0, 5000)
  expect(calls.map(call => call.page)).toEqual([1])
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
})


test('driver list uses a single source, displays only the requested columns, and keeps selection across months', async ({ page }) => {
  await page.setViewportSize({ width: 1099, height: 901 })
  const { summaries } = await setup(page)
  await page.goto('/demand?view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  await expect(page.getByLabel('要货货单来源', { exact: true })).toHaveCount(0)
  await expect(page.locator('.demand-table thead th').allTextContents()).resolves.toEqual(['', '配送日期', '货单号', '功能'])
  const dateHeader = page.getByRole('columnheader', { name: '配送日期' })
  const dateCell = demandRows(page).first().getByRole('cell').nth(1)
  await expect(dateHeader).toHaveCSS('text-align', 'left')
  await expect(dateCell).toHaveCSS('text-align', 'left')
  expect((await dateHeader.boundingBox())!.width).toBeLessThanOrEqual(144)
  const orderCells = page.getByRole('table', { name: '要货货单' }).locator('.demand-order')
  const positions = await orderCells.evaluateAll(cells => cells.map(cell => {
    const text = document.createRange()
    text.selectNodeContents(cell)
    const bounds = text.getBoundingClientRect()
    const cellBounds = cell.getBoundingClientRect()
    return { left: bounds.left, centerOffset: bounds.top + bounds.height / 2 - cellBounds.top - cellBounds.height / 2 }
  }))
  expect(positions).toHaveLength(30)
  expect(Math.max(...positions.map(({ left }) => left)) - Math.min(...positions.map(({ left }) => left))).toBeLessThan(1)
  expect(Math.max(...positions.map(({ centerOffset }) => Math.abs(centerOffset)))).toBeLessThanOrEqual(2)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(1099)
  await page.getByRole('checkbox', { name: '选择货单 YH-MERGED 9000', exact: true }).check()
  const request = page.waitForRequest(req => {
    const url = new URL(req.url())
    return url.pathname.endsWith('/demand/query') && url.searchParams.get('source') === 'driver' && url.searchParams.get('month') === '2026-09'
  })
  await setMonth(page, '2026-09')
  await request
  await expect(page.locator('.demand-selection')).toContainText('1 张在当前筛选外')
  await page.getByRole('button', { name: '汇总所选货单', exact: true }).click()
  await expect.poll(() => summaries[0]?.ids).toEqual(['9000', '9001', '9030'])
})

test('重置月份筛选后同一主单保留尚未重新加载的已选子单', async ({ page }) => {
  const { summaries } = await setup(page)
  await page.goto('/demand?view=fetch&mode=advanced')
  await expect(demandRows(page)).toHaveCount(29)
  await setMonth(page, '2026-10')
  await expect(demandRows(page)).toHaveCount(1)
  await page.getByRole('checkbox', { name: '选择货单 YH-MERGED 9000', exact: true }).check()

  await clearDeliveryDate(page)
  await expect(demandRows(page)).toHaveCount(29)
  await page.getByRole('button', { name: '汇总所选货单', exact: true }).click()
  await expect.poll(() => summaries[0]?.ids).toEqual(['9000', '9001', '9030'])
})

test('summary includes selected bills outside filters and displays goods stock and source details', async ({ page }) => {
  const { summaries } = await setup(page, { debug: true })
  await page.goto('/demand?view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  await expect(page.getByRole('button', { name: '汇总所选货单', exact: true })).toBeDisabled()
  await expect(page.getByText('筛选、分类与全选仅作用于已获取记录。', { exact: false })).toHaveCount(0)
  await expect(page.getByText('继续向下滚动，自动获取下一页。', { exact: true })).toHaveCount(0)
  await page.getByRole('checkbox', { name: '选择货单 YH-MERGED 9000', exact: true }).check()
  await page.getByRole('checkbox', { name: '选择货单 PS2 9002', exact: true }).check()
  await setMonth(page, '2026-10')
  await page.getByRole('button', { name: '汇总所选货单', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: '货物汇总', exact: true })
  await expect(dialog.getByRole('table', { name: '货物汇总', exact: true })).toContainText('汇总鸡肉')
  await expect(dialog.getByText('0.3333箱 ≈ 2瓶', { exact: true })).toBeVisible()
  await expect(dialog.getByText('按包装规格还原：0.3333箱 ≈ 2瓶', { exact: true })).toHaveCount(0)
  expect(new Set(summaries[0]!.ids)).toEqual(new Set(['9000', '9001', '9030', '9002']))
  await expect(dialog.getByRole('table', { name: '货物汇总', exact: true }).getByRole('cell', { name: '4', exact: true })).toBeVisible()
  await expect(dialog.getByRole('tab', { name: '物料入库汇总', exact: true })).toHaveCount(0)
  await dialog.getByRole('tab', { name: '明细', exact: true }).click()
  await expect(dialog.getByRole('columnheader', { name: '获取方式', exact: true })).toHaveCount(0)
  await expect(dialog.getByRole('columnheader', { name: '缓存时间', exact: true })).toHaveCount(0)
  await expect(dialog.getByRole('table', { name: '货物来源明细' }).getByRole('row')).toHaveCount(5)
  await dialog.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(dialog).not.toBeVisible()
  await page.getByRole('button', { name: '汇总所选货单', exact: true }).click()
  await expect(dialog.getByText('已有缓存 4 张 · 本次获取 0 张')).toHaveCount(0)
  await expect(dialog.getByRole('heading')).toHaveCount(0)
  await expect(dialog.getByRole('table', { name: '货物汇总', exact: true })).toBeVisible()
})

test('single order details use only its children and failed summary can retry the same selection', async ({ page }) => {
  const { summaries } = await setup(page, { summaryFail: true })
  await page.goto('/demand?view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: 'YH-MERGED · 货物明细', exact: true })
  await expect(dialog.getByText('明细获取失败，请重试')).toBeVisible()
  await dialog.getByRole('button', { name: '重新汇总', exact: true }).click()
  await expect(dialog.getByRole('table', { name: '货物汇总', exact: true })).toContainText('汇总鸡肉')
  expect(summaries.map(item => new Set(item.ids))).toEqual([new Set(['9000', '9001', '9030']), new Set(['9000', '9001', '9030'])])
})

test('closing a pending summary and switching accounts discards its late response', async ({ page }) => {
  const { release, summaries } = await setup(page, { delayedSummary: true })
  await page.goto('/demand?view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  await expect.poll(() => summaries.length).toBe(1)
  await page.getByRole('dialog').getByRole('button', { name: '关闭', exact: true }).click()
  await selectStore(page, '22')
  await expect(demandRows(page)).toHaveCount(1)
  release()
  await settledFrames(page)
  await expect(page.getByRole('dialog')).not.toBeVisible()
  await expect(storeSelector(page)).toHaveAttribute('data-store-id', '22')
})


test('summaries automatically handle missing data without a manual report request', async ({ page }) => {
  await page.setViewportSize({ width: 1125, height: 892 })
  const { reports, summaries } = await setup(page, { unmatched: true, debug: true })
  await page.goto('/demand?view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByRole('table', {name:'货物汇总',exact:true})).toBeVisible()
  await expect(dialog.getByRole('button', { name: /上报/ })).toHaveCount(0)
  await expect(dialog.getByRole('columnheader', {name:'金额（元）',exact:true})).toHaveCount(0)
  await dialog.getByRole('tab',{name:'明细',exact:true}).click()
  const details = dialog.getByRole('table', { name: '货物来源明细', exact: true })
  await expect(details.getByRole('columnheader')).toHaveText(['货单 / 配送单', '配送日期', '货物编码', '货物名称', '配送数量', '单位'])
  await expect(details.locator('tbody tr').first().getByRole('cell')).toHaveCount(6)
  await expect.poll(() => details.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  expect(summaries).toHaveLength(1)
  expect(reports).toHaveLength(0)
})

test('无查看单价权限时，要货汇总和 Excel 都保留数量并省略价格', async ({ page }) => {
  await setup(page, { hidePrices: true })
  await page.goto('/demand?view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByRole('columnheader', { name: '数量', exact: true })).toBeVisible()
  await expect(dialog.getByRole('columnheader', { name: '单价', exact: true })).toHaveCount(0)
  const download = page.waitForEvent('download')
  await dialog.getByRole('button', { name: '导出 Excel', exact: true }).click()
  const workbook = new ExcelJS.Workbook()
  await workbook.xlsx.readFile((await (await download).path())!)
  expect(workbook.worksheets.map(sheet => sheet.columnCount)).toEqual([6, 6])
  expect(workbook.getWorksheet('明细')!.getCell('E1').value).toBe('配送数量')
})

test('exports complete goods and details despite search and aligns actions to the right', async ({ page }, testInfo) => {
  test.setTimeout(60000)
  const { calls, summaries } = await setup(page, { unmatched: true, debug: true })
  await page.goto('/demand?view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  await page.getByRole('button', { name: '全选筛选结果', exact: true }).click()
  await page.getByRole('button', { name: '汇总所选货单', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: '货物汇总', exact: true })
  await expect(dialog.getByRole('tab', { name: '货物汇总', exact: true })).toBeVisible()
  const search = dialog.getByRole('searchbox', { name: '搜索汇总货物' })
  await dialog.getByRole('tab', { name: '明细', exact: true }).click()
  const sourceRows = dialog.getByRole('table', { name: '货物来源明细' }).locator('tbody tr')
  await expect(sourceRows).toHaveCount(13)
  const pages = dialog.locator('.summary-pagination .el-pager li')
  await expect(pages).toHaveText(['1', '2', '3'])
  await pages.filter({ hasText: /^3$/ }).click()
  await expect(sourceRows).toHaveCount(5)
  await search.fill('PS0')
  await expect(sourceRows).toHaveCount(1)
  await expect(pages).toHaveText(['1'])
  await dialog.getByRole('tab', { name: '货物汇总', exact: true }).click()
  await search.fill('U1')
  const searchBox = (await search.boundingBox())!
  const tabsBox = (await dialog.getByRole('tablist', { name: '货物汇总类型' }).boundingBox())!
  expect(searchBox.x).toBeCloseTo(tabsBox.x, 0)
  expect(searchBox.y).toBeGreaterThan(tabsBox.y + tabsBox.height)
  const actions = await dialog.locator('.summary-actions').boundingBox()
  const report = await dialog.getByRole('button', { name: '导出 PDF', exact: true }).boundingBox()
  expect(Math.abs(actions!.x + actions!.width - report!.x - report!.width)).toBeLessThan(2)
  const excelDownload = page.waitForEvent('download')
  await dialog.getByRole('button', { name: '导出 Excel', exact: true }).click()
  const excel = await excelDownload, excelPath = testInfo.outputPath('demand.xlsx')
  expect(excel.suggestedFilename()).toMatch(/^货物汇总_.*\.xlsx$/)
  await excel.saveAs(excelPath)
  const workbook = new ExcelJS.Workbook()
  await workbook.xlsx.readFile(excelPath)
  expect(workbook.worksheets.map(sheet => sheet.name)).toEqual(['货物汇总', '明细'])
  const goods = workbook.getWorksheet('货物汇总')!, details = workbook.getWorksheet('明细')!
  expect(goods.rowCount).toBe(5)
  expect(goods.getCell('A5').value).toBe('D1')
  expect(goods.getCell('D5').value).toBe(31)
  expect(goods.getCell('G5').value).toBe('0.2500 元/克')
  expect(goods.columnCount).toBe(7)
  expect(goods.autoFilter).toBe('A1:G5')
  expect(details.getCell('G1').value).toBe('配送单价')
  expect(goods.getCell('D3').value).toBe('12345678.12345678')
  expect(goods.getCell('F5').value).toBe('310 克\n0.3333箱 ≈ 2瓶')
  expect(goods.getCell('F2').value).toBe('-')
  expect(details.rowCount).toBe(32)
  expect(details.getCell('A2').value).toBe('YH-MERGED\nPS0')
  expect(details.getCell('C2').value).toBe('D1')
  expect(details.getCell('G2').value).toBe(2.5)
  expect(details.getCell('H2').value).toBe(2.5)
  const pdfDownload = page.waitForEvent('download')
  await dialog.getByRole('button', { name: '导出 PDF', exact: true }).click()
  const pdf = await pdfDownload, pdfPath = testInfo.outputPath('demand.pdf')
  expect(pdf.suggestedFilename()).toMatch(/^货物汇总_.*\.pdf$/)
  await pdf.saveAs(pdfPath)
  const bytes = await readFile(pdfPath)
  expect(bytes.subarray(0, 5).toString()).toBe('%PDF-')
  expect(bytes.length).toBeGreaterThan(10000)
  expect(calls).toHaveLength(2)
  expect(summaries).toHaveLength(1)
  await dialog.screenshot({ path: testInfo.outputPath('demand-export.png') })

  await page.setViewportSize({ width: 360, height: 460 })
  await search.clear()
  await expect(pages).toHaveText(['1'])
  await expect(pages.first()).toBeInViewport({ ratio: 1 })
  await dialog.getByRole('tab', { name: '明细', exact: true }).click()
  await expect(pages).toHaveText(['1', '2', '3'])
  await expect(pages.last()).toBeInViewport({ ratio: 1 })
  await pages.last().click()
  await expect(sourceRows).toHaveCount(5)
})

test('downloads ledgers from one menu as individual workbooks or a ZIP', async ({ page }, testInfo) => {
  const base = { purchaseDate: '2026-07-03', productName: '腿肉', specification: '25片/包', quantity: '6.50', quantityUnit: '包',
    supplier: '测试供应商', phone: '0539-0000000', batchNumber: '0006001', storageCondition: '冷冻' }
  const ledger: DemandLedger = {
    frozen: [base, { ...base, quantity: '12345678.12345678' }, { ...base, quantity: '0' }, { ...base, quantityUnit: '' },
      ...Array.from({ length: 12 }, (_, index) => index === 9 ? { ...base, productName: '次页首行' } : base)],
    dry: [{ ...base, productName: '干货物料', quantity: null, batchNumber: '', storageCondition: '常温' }],
    unclassified: [{ materialId: '22', productName: '待分类物料', count: 2 }],
  }
  const { ledgers } = await setup(page, { ledger, debug: true })
  await page.goto('/demand?accountId=11&view=fetch&mode=advanced')
  await loadTwoPageFixture(page)
  await page.getByRole('checkbox', { name: '选择货单 YH-MERGED 9000', exact: true }).check()
  await page.getByRole('checkbox', { name: '选择货单 PS2 9002', exact: true }).check()
  await setMonth(page, '2026-10')
  await page.getByRole('button', { name: '汇总所选货单', exact: true }).click()
  const summary = page.getByRole('dialog', { name: '货物汇总', exact: true })
  await summary.getByRole('searchbox').fill('不存在的物料')
  await summary.getByRole('tab', { name: '台账', exact: true }).click()
  await expect(page.getByRole('dialog')).toHaveCount(1)
  const dialog = page.getByRole('tabpanel', { name: '台账', exact: true })
  const frozenRows = dialog.getByRole('table', { name: '冻货台账' }).locator('tbody tr')
  const ledgerPages = dialog.locator('.ledger-pagination .el-pager li')
  await expect(frozenRows).toHaveCount(13)
  await expect(ledgerPages).toHaveText(['1', '2'])
  await ledgerPages.filter({ hasText: /^2$/ }).click()
  await expect(frozenRows).toHaveCount(3)
  await expect(frozenRows.first()).toContainText('次页首行')
  await dialog.getByText('干货', { exact: true }).click()
  await expect(dialog.getByRole('table', { name: '冻货台账' })).toHaveCount(0)
  await expect(dialog.getByRole('table', { name: '干货台账' })).toContainText('干货物料')
  await expect(ledgerPages).toHaveText(['1'])
  await dialog.getByText('冻货', { exact: true }).click()
  await expect(frozenRows).toHaveCount(13)
  await expect(dialog.getByText(/每个工作表最多/)).toHaveCount(0)
  await expect(dialog.getByText('有 2 条明细缺少可用的保存条件，未计入台账。')).toBeVisible()
  await dialog.getByText('查看未分类物料', { exact: true }).click()
  await expect(dialog.getByText('待分类物料（物料 ID 22） · 2 条')).toBeVisible()
  await expect(dialog.getByRole('textbox')).toHaveCount(0)
  await expect(dialog.getByRole('columnheader', { name: '验收人', exact: true })).toHaveCount(0)
  await expect(dialog.getByRole('spinbutton')).toHaveCount(0)

  const prompt = page.getByRole('dialog', { name: '填写验收人', exact: true })
  const inspector = prompt.getByRole('textbox')
  const footer = page.locator('.summary-footer-actions')
  const download = footer.getByRole('button', { name: '下载', exact: true })
  const close = footer.getByRole('button', { name: '关闭', exact: true })
  await expect(download).toBeVisible()
  await expect(dialog.getByRole('button', { name: '下载', exact: true })).toHaveCount(0)
  const downloadBox = (await download.boundingBox())!
  const closeBox = (await close.boundingBox())!
  expect(downloadBox.y).toBeCloseTo(closeBox.y, 0)
  expect(downloadBox.x + downloadBox.width).toBeLessThan(closeBox.x)
  const downloaded: string[] = []
  page.on('download', file => downloaded.push(file.suggestedFilename()))
  await download.click()
  await expect(footer.getByRole('menuitem', { name: '冻货.xlsx', exact: true })).toBeEnabled()
  await footer.getByRole('menuitem', { name: '冻货.xlsx', exact: true }).click()
  await expect(inspector).toHaveValue('')
  await prompt.getByRole('button', { name: '取消', exact: true }).click()
  await expect(prompt).toBeHidden()
  expect(downloaded).toEqual([])

  await download.click()
  await footer.getByRole('menuitem', { name: '干货.xlsx', exact: true }).click()
  await expect(inspector).toHaveValue('')
  const dryDownload = page.waitForEvent('download')
  await prompt.getByRole('button', { name: '下载', exact: true }).click()
  expect((await dryDownload).suggestedFilename()).toBe('260928-261028干货.xlsx')

  await download.click()
  await footer.getByRole('menuitem', { name: '打包下载 ZIP', exact: true }).click()
  const zipDownload = page.waitForEvent('download')
  await prompt.getByRole('button', { name: '下载', exact: true }).click()
  const zipFile = await zipDownload
  expect(zipFile.suggestedFilename()).toBe('260928-261028进货台账.zip')
  const zipPath = testInfo.outputPath('ledger.zip')
  await zipFile.saveAs(zipPath)
  const zip = await JSZip.loadAsync(await readFile(zipPath), { checkCRC32: true })
  expect(Object.keys(zip.files).sort()).toEqual(['260928-261028冻货.xlsx', '260928-261028干货.xlsx'])
  const workbook = new ExcelJS.Workbook()
  await workbook.xlsx.load(await zip.file('260928-261028冻货.xlsx')!.async('arraybuffer'))
  expect(workbook.worksheets.map(sheet => [sheet.name, sheet.rowCount]))
    .toEqual([['26.7.3', 14], ['26.7.3_2', 4]])
  expect(workbook.worksheets[1]!.getCell('B2').value).toBe('次页首行')
  const first = workbook.worksheets[0]!
  expect(first.getRow(1).values).toEqual([, '进货日期', '产品名称', '规格', '数量', '供应商', '联系电话',
    '生产日期或批号', '保质期限', '保存条件', '验收情况', '验收人'])
  expect(first.getRow(2).values).toEqual([, '26.7.3', '腿肉', '25片/包', '6.50包', '测试供应商', '0539-0000000',
    '0006001', '1年', '冷冻', '正常'])
  expect(first.getCell('D2').numFmt).toBe('@')
  expect(first.getCell('D3').value).toBe('12345678.12345678包')
  expect(first.getCell('D4').value).toBe('0包')
  expect(first.getCell('D5').value).toBe(6.5)
  expect(first.getCell('K2').value).toBeNull()
  expect(first.getRow(1).height).toBe(38.25)
  expect(first.getRow(2).height).toBe(32)
  expect(first.getColumn('G').width).toBe(25.08)
  expect(first.getCell('G2').numFmt).toBe('@')
  expect(first.getCell('B2').font.color?.argb).toBe('FFFF0000')

  const dryBook = new ExcelJS.Workbook()
  await dryBook.xlsx.load(await zip.file('260928-261028干货.xlsx')!.async('arraybuffer'))
  expect(dryBook.worksheets[0]!.getCell('D2').value).toBeNull()
  expect(dryBook.worksheets[0]!.getCell('G2').value).toBeNull()
  expect(dryBook.worksheets[0]!.getCell('I2').value).toBe('常温')
  expect(dryBook.worksheets[0]!.getCell('K2').value).toBeNull()

  await summary.getByRole('tab', { name: '明细', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(download).toBeHidden()
  await summary.getByRole('tab', { name: '台账', exact: true }).click()
  await expect(frozenRows).toHaveCount(13)
  expect(ledgers).toHaveLength(1)
  await summary.getByRole('button', { name: '关闭', exact: true }).click()
  ledger.dry = []
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  const singleOrder = page.getByRole('dialog', { name: 'YH-MERGED · 货物明细', exact: true })
  await singleOrder.getByRole('tab', { name: '台账', exact: true }).click()
  await download.click()
  await expect(footer.getByRole('menuitem', { name: '干货.xlsx', exact: true })).toHaveAttribute('aria-disabled', 'true')
  await footer.getByRole('menuitem', { name: '打包下载 ZIP', exact: true }).click()
  await inspector.fill('测试验收人')
  const secondDownload = page.waitForEvent('download')
  await prompt.getByRole('button', { name: '下载', exact: true }).click()
  const secondFile = await secondDownload
  expect(secondFile.suggestedFilename()).toBe('261028进货台账.zip')
  const secondZip = await JSZip.loadAsync(await readFile((await secondFile.path())!))
  const emptyBook = new ExcelJS.Workbook()
  await emptyBook.xlsx.load(await secondZip.file('261028干货.xlsx')!.async('arraybuffer'))
  expect(emptyBook.worksheets[0]!.rowCount).toBe(1)
  expect(emptyBook.worksheets[0]!.getCell('K1').value).toBe('验收人')
  await workbook.xlsx.load(await secondZip.file('261028冻货.xlsx')!.async('arraybuffer'))
  expect(workbook.worksheets[0]!.getCell('K2').value).toBe('测试验收人')
  expect(ledgers.map(request => request.account)).toEqual([11, 11])
  expect(ledgers[0]!.ids.sort()).toEqual(['9000', '9001', '9002', '9030'])
  expect(ledgers[1]!.ids).toEqual(['9000', '9001', '9030'])
})

test('reopens saved demand and the original ledger after reload', async ({ page }) => {
  const row = {
    purchaseDate: '2026-10-28', productName: '历史干货', specification: '10克/箱',
    quantity: '12345678.12345678', quantityUnit: '箱', supplier: '供应商', phone: '0001',
    batchNumber: '0002', storageCondition: '常温',
  }
  const ledger: DemandLedger = {
    frozen: [],
    dry: [row, ...Array.from({ length: 13 }, (_, index) => ({ ...row, productName: `历史物料 ${index + 1}` }))],
    unclassified: Array.from({ length: 5 }, (_, index) => ({
      materialId: String(index), productName: `未分类物料 ${index + 1}`, count: 1,
    })),
  }
  const { calls, summaries, ledgers, deletions } = await setup(page, { ledger })
  await page.goto('/demand?accountId=11')
  const tabs = page.getByRole('tablist', { name: '要货子页面' })
  const historyTab = tabs.getByRole('tab', { name: '我的要货', exact: true })
  const history = page.getByRole('tabpanel', { name: '我的要货', exact: true })
  await expect(tabs.getByRole('tab')).toHaveText(['我的要货', '要货'])
  await expect(historyTab).toHaveAttribute('aria-selected', 'true')
  await expect(history.getByText(/暂无要货记录/)).toBeVisible()
  expect(calls).toHaveLength(0)
  await history.getByRole('button', { name: '前往要货', exact: true }).click()
  await expect(tabs.getByRole('tab', { name: '要货', exact: true })).toHaveAttribute('aria-selected', 'true')
  await page.getByRole('button', { name: '高级模式', exact: true }).click()
  await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
  await expect(page.getByRole('table', { name: '货物汇总', exact: true })).toContainText('汇总鸡肉')
  ledger.dry = []
  await page.getByRole('dialog').getByRole('button', { name: '关闭', exact: true }).click()
  await historyTab.click()
  await expect(history.getByRole('table')).toContainText('2026-10-28')
  await expect(history.getByText('门店11 · 共 1 条记录', { exact: true })).toHaveCount(0)
  await expect(history.getByRole('columnheader', { name: '明细', exact: true })).toHaveCount(0)
  await history.getByText('1 张', { exact: true }).hover()
  await expect(page.getByRole('tooltip').filter({ hasText: '2026-10-28' })).toBeVisible()

  const rename = history.getByRole('button', { name: '重命名要货 门店11 2026-10-28 要货', exact: true })
  await rename.click()
  const name = history.getByRole('textbox', { name: '要货名称', exact: true })
  await expect(name).toHaveValue('门店11 2026-10-28 要货')
  await name.fill('临时名称')
  await history.getByRole('button', { name: '取消重命名', exact: true }).click()
  await rename.click()
  await expect(name).toHaveValue('门店11 2026-10-28 要货')
  await name.fill('十月底补货')
  await history.getByRole('button', { name: '保存名称', exact: true }).click()
  await expect(history.getByText('十月底补货', { exact: true })).toBeVisible()
  await page.reload()
  await expect(history.getByText('十月底补货', { exact: true })).toBeVisible()
  await expect(historyTab).toHaveAttribute('aria-selected', 'true')
  await expect(history.getByRole('table')).toContainText('2026-10-28')
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await history.getByRole('table').evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await history.getByRole('button', { name: '查看 1 张货单的配送日期' }).click()
  await expect(page.getByRole('tooltip').filter({ hasText: '2026-10-28' })).toBeVisible()
  await history.getByRole('button', { name: '查看记录', exact: true }).click()
  const saved = page.getByRole('dialog', { name: '十月底补货', exact: true })
  await expect(saved.getByText('十月底补货', { exact: true })).toBeVisible()
  await expect(saved.getByRole('table', { name: '货物汇总', exact: true })).toContainText('汇总鸡肉')
  await saved.getByRole('tab', { name: '台账', exact: true }).click()
  await expect(page.getByRole('dialog')).toHaveCount(1)
  const table = page.getByRole('table', { name: '干货台账' })
  await expect(table.getByRole('cell', { name: '历史干货', exact: true })).toBeVisible()
  await expect(table.getByRole('row').filter({ hasText: '历史干货' }).getByRole('cell', { name: /12345678\.12345678箱/ })).toBeVisible()
  expect(await table.evaluate(element => element.scrollWidth <= element.parentElement!.clientWidth)).toBe(true)
  await page.setViewportSize({ width: 360, height: 460 })
  await saved.getByText('查看未分类物料', { exact: true }).click()
  const ledgerPages = saved.locator('.ledger-pagination .el-pager li')
  await expect(ledgerPages).toHaveText(['1', '2'])
  await expect(ledgerPages.last()).toBeInViewport({ ratio: 1 })
  const ledgerScroll = saved.getByRole('region', { name: '进货台账明细' })
  expect(await ledgerScroll.evaluate(element => element.scrollHeight > element.clientHeight)).toBe(true)
  await ledgerPages.last().click()
  await expect(table.locator('tbody tr')).toHaveCount(1)
  await expect(table).toContainText('历史物料 13')
  expect(summaries).toHaveLength(1)
  expect(ledgers).toHaveLength(0)

  await saved.getByRole('button', { name: '关闭', exact: true }).click()
  const remove = history.getByRole('button', { name: '删除', exact: true })
  await remove.click()
  const confirm = page.getByRole('dialog', { name: '删除要货记录', exact: true })
  await expect(confirm).toContainText('十月底补货')
  await confirm.getByRole('button', { name: '取消', exact: true }).click()
  expect(deletions).toHaveLength(0)
  await expect(history.getByRole('button', { name: '查看记录', exact: true })).toBeVisible()

  await remove.click()
  await confirm.getByRole('button', { name: '删除', exact: true }).click()
  await expect(history.getByText('当前门店暂无要货记录')).toBeVisible()
  expect(deletions).toEqual([{ account: 11, recordId: 1 }])
  await page.reload()
  await expect(history.getByText('当前门店暂无要货记录')).toBeVisible()
})

for (const width of [1280, 320]) {
  test(`要货历史和助手支持进货分析、价格权限与追问（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 800 })
    await setup(page, { total: 1, ai: true, hidePrices: width === 320 })
    await page.goto('/demand?accountId=11&view=fetch&mode=advanced')
    await page.getByRole('button', { name: '查看明细 YH-MERGED 9000', exact: true }).click()
    await expect(page.getByRole('table', { name: '货物汇总', exact: true })).toContainText('汇总鸡肉')
    await page.getByRole('dialog').getByRole('button', { name: '关闭', exact: true }).click()
    await page.getByRole('tab', { name: '我的要货', exact: true }).click()
    await page.getByRole('button', { name: '查看记录', exact: true }).click()
    await page.getByRole('button', { name: 'AI 分析', exact: true }).click()
    const dialog = page.getByRole('dialog', { name: '进货与价格分析' })
    await dialog.getByRole('button', { name: '开始分析' }).click()
    await expect(dialog).toContainText('采购量变化 +2')
    if (width === 320) await expect(dialog).not.toContainText('85.75')
    else {
      await dialog.getByText('本店采购价与共享参考价').click()
      await expect(dialog.getByText(/进价变化/)).toBeVisible()
      await expect(dialog).toContainText('85.75')
    }
    await dialog.getByText(/采购量变化 \+2/).scrollIntoViewIfNeeded()
    await page.screenshot({ path: info.outputPath('demand-analysis.png'), animations: 'disabled' })
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await dialog.getByRole('button', { name: '关闭', exact: true }).last().click()
    await expect(dialog).toBeHidden()
    await page.getByRole('dialog').getByRole('button', { name: '关闭', exact: true }).click()
    await page.getByRole('button', { name: 'AI 助手' }).click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    await expect(drawer.getByRole('button', { name: '进货价格' })).toHaveAttribute('aria-pressed', 'true')
    await drawer.getByText(/2026-10-28 要货/).click()
    await drawer.getByRole('button', { name: '开始分析' }).click()
    await drawer.getByRole('button', { name: '追问核对步骤' }).click()
    await expect(drawer).toContainText('请核对配送规格')
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('demand-assistant.png'), animations: 'disabled' })
  })
}
