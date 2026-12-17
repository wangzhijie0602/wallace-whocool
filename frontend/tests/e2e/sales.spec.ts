import { storeSelector, selectStore } from './helpers/store-selection'
import { calendarDay, dateTrigger, openCalendar } from './helpers/calendar-date-picker'
import ExcelJS from 'exceljs'
import { readFile } from 'node:fs/promises'
import { test, expect, type Page } from '@playwright/test'
import type { SalesRecord, SalesReport } from '../../src/types/sales'

async function setup(page: Page, options: { ai?: boolean; empty?: boolean; fail?: boolean; delay?: boolean; noAccounts?: boolean; initial?: number; detailDelay?: boolean; superAdmin?: boolean } = {}) {
  const calls: { accountId: string; startDate: string; endDate: string }[] = [], reads: string[] = []
  let release = () => {}
  const gate = new Promise<void>(resolve => { release = resolve })
  const records = new Map<string, SalesRecord[]>(), reports = new Map<string, SalesReport>()
  function detail(record: SalesRecord): SalesReport {
    const rows = options.empty ? [] : [{ code: '001', name: '鸡腿堡', quantity: '2.5' }]
    return { record, rows, rawResponseJson: JSON.stringify({ status: 0, opaque: 'original-value', data: { rows: rows.map(row => ({ item_num: row.code, item_name: row.name, item_count: row.quantity })) } }),
      usage: { materials: options.empty ? [] : [{ code: 'M001', name: '鸡腿肉', unit: '克', quantity: '0.30864195' }],
        details: options.empty ? [] : [{ productCode: '001', productName: '鸡腿堡', salesQuantity: '2.5', materialCode: 'M001', materialName: '鸡腿肉', unit: '克', recipeQuantity: '0.12345678', quantity: '0.30864195' }], issues: [], categories: [] } }
  }
  for (const account of ['11', '22']) {
    const list = Array.from({ length: options.initial || 0 }, (_, index) => ({ id: `${account}-saved-${index}`, name: `门店${account} 销售记录 ${index}`, version: 0, startDate: '2026-10-01', endDate: '2026-10-19', fetchedAt: '2026-10-30T10:00:00+08:00', lineCount: 1 }))
    records.set(account, list); list.forEach(record => reports.set(record.id, detail(record)))
  }
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const url = new URL(route.request().url()), path = url.pathname.replace('/api', '')
    if (path === '/auth/me') return route.fulfill({ json: { id: 3, username: 'member', roles: [options.superAdmin ? 'SUPER_ADMIN' : 'USER'], superAdmin: options.superAdmin ?? false, permissions: options.ai ? ['sales:access', 'ai:use'] : ['sales:access'], directPermissions: [], enabled: true } })
    if (path === '/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === '/manyibao-accounts') return route.fulfill({ json: { items: options.noAccounts ? [] : [11, 22].map(id => ({ id, username: `store${id}`, remark: `门店${id}`, createdAt: '', updatedAt: '' })), total: options.noAccounts ? 0 : 2 } })
    if (path === '/manyibao-accounts/11/sales/11-saved-0/analysis/stream') {
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      expect(url.searchParams.get('version')).toBe('0')
      const result = {
        facts: { period: '2026-10-01 至 2026-10-19', topic: '销售分析',
          metrics: [{ label: '每期天数', value: 19 }, { label: '其他重叠记录', value: 1 }],
          details: ['本期正向 13，退货 -1，净销量 12。', '鸡堡：净 8，占比 80% → 净 12，占比 100%，贡献 +4'] },
        analysis: url.searchParams.get('conversationId') === 'sales-session' ? '请核对退货明细' : '鸡堡净销量增加 4 份',
        conversationId: 'sales-session', retryable: false,
      }
      return route.fulfill({ contentType: 'text/event-stream', body: `event:done\ndata:${JSON.stringify(result)}\n\n` })
    }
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
      const record = { id: `${query[1]}-new-${calls.length}`, name: `门店${query[1]} ${dates.startDate} 至 ${dates.endDate} 销售 · ${calls.length}`, version: 0, ...dates, fetchedAt: '2026-10-30T10:00:00+08:00', lineCount: options.empty ? 0 : 1 } as SalesRecord
      records.get(query[1]!)!.unshift(record); const report = detail(record); reports.set(record.id, report)
      return route.fulfill({ json: report })
    }
    const rename = path.match(/^\/manyibao-accounts\/(\d+)\/sales\/([^/]+)\/name$/)
    if (rename) {
      expect(route.request().method()).toBe('PATCH')
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      const body = route.request().postDataJSON(), report = reports.get(rename[2]!)
      if (!report) return route.fulfill({ status: 404, json: { message: '销售记录不存在' } })
      if (body.version !== report.record.version) return route.fulfill({ status: 409, json: { message: '销售名称已更新，请刷新' } })
      const record = { ...report.record, name: body.name, version: report.record.version + 1 }
      records.set(rename[1]!, records.get(rename[1]!)!.map(item => item.id === record.id ? record : item))
      reports.set(record.id, { ...report, record })
      return route.fulfill({ json: record })
    }
    const saved = path.match(/^\/manyibao-accounts\/(\d+)\/sales\/([^/]+)$/)
    if (saved) {
      if (route.request().method() === 'DELETE') {
        expect(route.request().headers()['x-csrf-token']).toBe('csrf')
        records.set(saved[1]!, records.get(saved[1]!)!.filter(record => record.id !== saved[2]))
        reports.delete(saved[2]!)
        return route.fulfill({ status: 204 })
      }
      reads.push(saved[2]!); if (options.detailDelay) await gate
      const report = reports.get(saved[2]!)
      return report ? route.fulfill({ json: report }) : route.fulfill({ status: 404, json: { message: '销售记录不存在' } })
    }
    return route.fulfill({ status: 404, json: { message: path } })
  })
  return { calls, reads, release, reports, records }
}
async function close(page: Page) { await page.getByRole('button', { name: '关闭', exact: true }).click(); await expect(page.getByRole('dialog')).toBeHidden() }

test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-10-20T04:00:00Z'))
})

test('获取后保存记录并自动弹出耗用，保留原始销售且刷新后可重新打开', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/')
  await expect(page.getByRole('heading', { name: '门店工作台' })).toBeVisible()
  await expect(page.getByRole('switch', { name: '显示调试信息' })).toHaveCount(0)
  await page.goto('/sales?accountId=11'); await expect(storeSelector(page)).toHaveAttribute('data-store-id', '11')
  const picker = await openCalendar(page, '销售日期')
  const month = picker.getByRole('grid').first()
  await calendarDay(month, '2026-10-01').click()
  await calendarDay(month, '2026-10-19').click()
  await expect(picker).toBeHidden()
  await page.getByRole('button', { name: '获取销售', exact: true }).click()
  await expect(page.getByRole('dialog', { name: '销售与原材料耗用' })).toBeVisible()
  await expect(page.getByRole('table', { name: '原材料耗用', exact: true })).toContainText('0.30864195')
  expect(state.calls).toEqual([{ accountId: '11', startDate: '2026-10-01', endDate: '2026-10-19' }])
  await page.screenshot({ path: '../tmp/sales-summary.png', fullPage: true, animations: 'disabled' })
  await page.getByRole('tab', { name: '耗用明细', exact: true }).click()
  await expect(page.getByRole('table', { name: '耗用明细', exact: true })).toContainText('0.12345678')
  await expect(page.getByRole('tab', { name: '原始数据', exact: true })).toHaveCount(0)
  await expect(page.getByRole('table', { name: '原始销售数据' })).toHaveCount(0)
  await expect(page.getByRole('tab', { name: '原始 JSON', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '下载原始 JSON' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '导出 Excel', exact: true })).toBeVisible()
  await close(page); await expect(page.getByRole('table', { name: '我的销售', exact: true }).getByRole('row')).toHaveCount(2)
  await page.reload(); await expect(page.getByRole('button', { name: '查看销售 11-new-1', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '查看销售 11-new-1', exact: true }).click()
  await expect(page.getByRole('table', { name: '原材料耗用', exact: true })).toBeVisible()
  expect(state.calls).toHaveLength(1); expect(state.reads).toEqual(['11-new-1'])
})

test('超级管理员可在手机首页开启和关闭销售调试信息，设置刷新后保留', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 780 })
  await setup(page, { initial: 1, superAdmin: true })
  const toggle = page.getByRole('switch', { name: '显示调试信息' })
  const rawTab = page.getByRole('tab', { name: '原始数据', exact: true })
  async function openSales() {
    await page.goto('/sales?accountId=11')
    await page.getByRole('button', { name: '查看销售 11-saved-0' }).click()
    await expect(page.getByRole('table', { name: '原材料耗用', exact: true })).toBeVisible()
  }

  await openSales()
  await expect(rawTab).toHaveCount(0)
  await page.goto('/')
  await expect(toggle).not.toBeChecked()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await toggle.click()
  await expect(toggle).toBeChecked()
  await openSales()
  await rawTab.click()
  await expect(page.getByRole('table', { name: '原始销售数据' })).toContainText('001')
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)

  const home = await page.context().newPage()
  await setup(home, { superAdmin: true })
  await home.goto('/')
  const homeToggle = home.getByRole('switch', { name: '显示调试信息' })
  await expect(homeToggle).toBeChecked()
  await homeToggle.click()
  await expect(homeToggle).not.toBeChecked()
  await expect(rawTab).toHaveCount(0)
  await expect(page.getByRole('table', { name: '原材料耗用', exact: true })).toBeVisible()
  await home.close()
  await openSales()
  await expect(rawTab).toHaveCount(0)
})

test('重复获取同一范围保留两份记录，更改日期不删除记录且允许同日查询', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/sales?accountId=11'); await page.getByRole('button', { name: '获取销售' }).click()
  await expect(page.getByRole('dialog', { name: '销售与原材料耗用', exact: true })).toBeVisible(); await close(page)
  const picker = await openCalendar(page, '销售日期')
  const day = calendarDay(picker.getByRole('grid').first(), '2026-10-19')
  await day.click()
  await day.click()
  await expect(picker).toBeHidden()
  await expect(page.getByRole('button', { name: '查看销售 11-new-1', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '获取销售' }).click(); await expect(page.getByRole('dialog', { name: '销售与原材料耗用', exact: true })).toBeVisible(); await close(page)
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
  await selectStore(page, '22'); state.release()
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

test('销售日期按日优先，按月提交完整月的起止日期', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/sales?accountId=11')
  const picker = await openCalendar(page, '销售日期')
  const modes = picker.getByRole('group', { name: '销售日期筛选方式' })
  await expect(modes.getByRole('button')).toHaveText(['按日', '按月', '清除日期'])
  await expect(modes.getByRole('button', { name: '按日', exact: true })).toHaveAttribute('aria-pressed', 'true')
  await expect(picker.getByRole('textbox')).toHaveCount(0)
  await expect(picker.getByRole('button', { name: '应用日期', exact: true })).toHaveCount(0)
  await modes.getByRole('button', { name: '按月', exact: true }).click()
  await picker.getByText('九月', { exact: true }).click()
  await expect(dateTrigger(page, '销售日期')).toHaveText('2026年09月')
  await page.getByRole('button', { name: '获取销售', exact: true }).click()
  await expect(page.getByRole('dialog', { name: '销售与原材料耗用' })).toBeVisible()
  await expect.poll(() => state.calls).toEqual([{ accountId: '11', startDate: '2026-09-01', endDate: '2026-09-30' }])
})

test('窄屏的记录列表与耗用弹窗不撑宽页面', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 780 })
  await setup(page, { initial: 1 })
  await page.goto('/sales?accountId=11')
  const records = page.getByRole('table', { name: '我的销售', exact: true })
  await expect(records).toBeVisible()
  expect(await records.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  expect(await records.evaluate(table => table.querySelector('tbody td')!.getBoundingClientRect().width)).toBeGreaterThan(180)
  const picker = await openCalendar(page, '销售日期')
  const calendar = page.locator('.responsive-date-range-popper:visible')
  await expect(calendar).toBeVisible()
  const bounds = (await calendar.boundingBox())!
  expect(bounds.x).toBeGreaterThanOrEqual(0)
  expect(bounds.x + bounds.width).toBeLessThanOrEqual(321)
  const month = picker.getByRole('grid').first()
  await calendarDay(month, '2026-10-02').click()
  await calendarDay(month, '2026-10-10').click()
  await expect(picker).toBeHidden()
  await expect(dateTrigger(page, '销售日期')).toHaveText('2026-10-02 至 2026-10-10')
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.screenshot({ path: '../tmp/sales-records-mobile.png', fullPage: true, animations: 'disabled' })
  await page.getByRole('button', { name: '查看销售 11-saved-0' }).click()
  const summary = page.getByRole('table', { name: '原材料耗用', exact: true })
  await expect(summary).toBeVisible()
  expect(await summary.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.screenshot({ path: '../tmp/sales-summary-mobile.png', fullPage: true, animations: 'disabled' })
})


test('标签只显示商品数量，普通商品显示配方耗用，页面按标注精简', async ({ page }) => {
  const state = await setup(page, { initial: 1 })
  const report = state.reports.get('11-saved-0')!
  report.usage.categories = [{ label: '已下架', rows: [{ code: 'OLD', name: '已下架商品', quantity: '4' }] }]
  report.usage.issues = [{ code: 'EMPTY', name: '无配方商品', quantity: '2', reason: '未填写原料配方' }]
  await page.goto('/sales?accountId=11')
  await expect(page.getByRole('heading', { name: '销售', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '刷新记录' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '查看销售 11-saved-0' })).toHaveText('查看')
  await page.getByRole('button', { name: '查看销售 11-saved-0' }).click()
  await expect(page.getByRole('heading', { name: '销售与原材料耗用' })).toHaveCount(0)
  const title = page.locator('.summary-header .sales-summary-name')
  await expect(title).toHaveText('门店11 销售记录 0')
  await page.getByRole('tab', { name: '已下架', exact: true }).click()
  await expect(page.getByRole('table', { name: '已下架', exact: true })).toContainText('已下架商品')
  await expect(page.getByRole('table', { name: '已下架', exact: true })).toContainText('4')
  await expect(page.getByRole('tab', { name: '分类耗用', exact: true })).toHaveCount(0)
  await expect(page.getByRole('tab', { name: '分类销售', exact: true })).toHaveCount(0)
  await page.getByRole('tab', { name: '无配方 / 待完善', exact: true }).click()
  await expect(page.getByRole('table', { name: '未参与耗用的销售' })).toContainText('无配方商品')
  await expect(page.getByRole('table', { name: '未参与耗用的销售' }).getByRole('columnheader')).toHaveText(['菜品编码', '菜品名称', '销量'])
  const titleBox = await title.boundingBox()
  const download = await page.getByRole('button', { name: '导出 Excel', exact: true }).boundingBox()
  expect(Math.abs(titleBox!.y + titleBox!.height / 2 - download!.y - download!.height / 2)).toBeLessThan(2)
  expect(titleBox!.x + titleBox!.width).toBeLessThan(download!.x)
})

test('独立按钮导出全部Excel和中文PDF，保留分类与精度且不受搜索页签影响', async ({ page }, testInfo) => {
  test.setTimeout(90000)
  const state = await setup(page, { initial: 1 })
  const report = state.reports.get('11-saved-0')!
  report.rows = Array.from({ length: 85 }, (_, index) => ({ code: String(index + 1).padStart(4, '0'), name: `测试销售菜品${index + 1}`, quantity: index === 0 ? '12345678.12345678' : '2.5' }))
  report.usage.materials = [{ code: '00001', name: '鸡腿肉', unit: '克', quantity: '12345678.12345678' }]
  report.usage.details = report.rows.map(row => ({ productCode: row.code, productName: row.name, salesQuantity: row.quantity, materialCode: '00001', materialName: '鸡腿肉', unit: '克', recipeQuantity: '0.12345678', quantity: row.quantity }))
  report.usage.issues = [{ code: 'EMPTY', name: '未配方商品', quantity: '3', reason: '未填写原料配方' }]
  report.usage.categories = [{ label: '礼品', rows: [report.rows[0]!] }]
  await page.goto('/sales?accountId=11'); await page.getByRole('button', { name: '查看销售 11-saved-0' }).click()
  await page.getByRole('tab', { name: '礼品', exact: true }).click()
  await page.getByRole('searchbox', { name: '搜索销售与原材料' }).fill('不会匹配的搜索')
  await expect(page.getByRole('button', { name: '导出 Excel', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '导出 PDF', exact: true })).toBeVisible()
  await page.screenshot({ path: '../tmp/sales-download-buttons.png', fullPage: true, animations: 'disabled' })
  const excelEvent = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出 Excel', exact: true }).click()
  const excel = await excelEvent, excelPath = testInfo.outputPath('sales.xlsx')
  expect(excel.suggestedFilename()).toMatch(/^销售_2026-10-01_2026-10-19_.*\.xlsx$/)
  await excel.saveAs(excelPath)
  const workbook = new ExcelJS.Workbook(); await workbook.xlsx.readFile(excelPath)
  expect(workbook.worksheets.map(sheet => sheet.name)).toEqual(['原材料耗用', '耗用明细', '原始销售', '无配方与待完善', '礼品-销售'])
  const totals = workbook.getWorksheet('原材料耗用')!, raw = workbook.getWorksheet('原始销售')!
  expect(totals.getCell('A4').value).toBe('00001')
  expect(totals.getCell('D4').value).toBe('12345678.12345678')
  expect(raw.getCell('A4').value).toBe('0001')
  expect(raw.getCell('C4').value).toBe('12345678.12345678')
  expect(raw.getCell('C5').value).toBe(2.5)
  expect(raw.rowCount).toBe(88)
  expect(raw.getCell('A88').value).toBe('0085')
  expect(raw.autoFilter).toBe('A3:C88')
  expect(raw.views[0]).toMatchObject({ ySplit: 3 })
  expect(raw.getCell('A1').text).toContain('2026-10-01 至 2026-10-19')
  expect(workbook.getWorksheet('礼品-销售')!.rowCount).toBe(4)
  expect(workbook.getWorksheet('无配方与待完善')!.getCell('D4').text).toBe('未填写原料配方')
  const pdfEvent = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出 PDF', exact: true }).click()
  const pdf = await pdfEvent
  expect(pdf.suggestedFilename()).toMatch(/\.pdf$/)
  await pdf.saveAs('../tmp/sales-export-preview.pdf')
  const bytes = await readFile('../tmp/sales-export-preview.pdf')
  expect(bytes.subarray(0, 5).toString()).toBe('%PDF-')
  expect(bytes.length).toBeGreaterThan(10000)
  await expect(page.getByRole('button', { name: '导出 Excel', exact: true })).toBeEnabled()
  expect(state.calls).toHaveLength(0); expect(state.reads).toHaveLength(1)
})

test('空销售仍能导出Excel，PDF失败后允许重试下载', async ({ page }) => {
  test.setTimeout(60000)
  await setup(page, { initial: 1, empty: true }); await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '查看销售 11-saved-0' }).click()
  const fileEvent = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出 Excel', exact: true }).click()
  expect((await fileEvent).suggestedFilename()).toMatch(/\.xlsx$/)
  await page.route('**/fonts/NotoSansCJKsc-Regular.otf', route => route.abort())
  await page.getByRole('button', { name: '导出 PDF', exact: true }).click()
  await expect(page.getByText('下载失败，请重试。')).toBeVisible()
  await expect(page.getByRole('button', { name: '导出 Excel', exact: true })).toBeEnabled()
  await page.unroute('**/fonts/NotoSansCJKsc-Regular.otf')
  const pdfEvent = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出 PDF', exact: true }).click()
  expect((await pdfEvent).suggestedFilename()).toMatch(/\.pdf$/)
  await expect(page.getByText('下载失败，请重试。')).toHaveCount(0)
})


test('缺配方商品仍显示标签和分类销售，下载入口位于弹窗右上角', async ({ page }) => {
  const state = await setup(page, { initial: 2 })
  for (const report of state.reports.values()) {
    const gift = { code: 'G1', name: '礼品测试', quantity: '17' }
    const bag = { code: 'B1', name: '料包测试', quantity: '7' }
    report.rows.push(gift, bag)
    report.usage.categories = [
      { label: '礼品', rows: [gift] },
      { label: '料包', rows: [bag] },
    ]
    report.usage.issues = []
  }
  await page.goto('/sales?accountId=11')
  for (const id of ['11-saved-0', '11-saved-1']) {
    await page.getByRole('button', { name: `查看销售 ${id}`, exact: true }).click()
    const download = page.getByRole('button', { name: '导出 Excel', exact: true })
    await expect(page.locator('.el-dialog__header').getByRole('button', { name: '导出 Excel', exact: true })).toBeVisible()
    expect((await download.boundingBox())!.x).toBeGreaterThan((await page.getByRole('dialog').boundingBox())!.x + 100)
    await page.getByRole('tab', { name: '礼品', exact: true }).click()
    await expect(page.getByRole('table', { name: '礼品', exact: true })).toContainText('礼品测试')
    await expect(page.getByRole('table', { name: '礼品', exact: true })).toContainText('17')
    await page.getByRole('tab', { name: '料包', exact: true }).click()
    await expect(page.getByRole('table', { name: '料包', exact: true })).toContainText('料包测试')
    await page.getByRole('tab', { name: '无配方 / 待完善', exact: true }).click()
    await expect(page.getByRole('table', { name: '未参与耗用的销售' })).not.toContainText('礼品测试')
    await expect(page.getByRole('table', { name: '未参与耗用的销售' })).not.toContainText('料包测试')
    await close(page)
  }
})


test('删除需确认，取消保留记录，删除末页最后一条后返回上一页', async ({ page }) => {
  const state = await setup(page, { initial: 11 })
  await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '下一页' }).click()
  const button = page.getByRole('button', { name: '删除销售 11-saved-10', exact: true })
  await button.click()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await expect(button).toBeEnabled()
  expect(state.records.get('11')).toHaveLength(11)
  await button.click()
  await page.getByRole('button', { name: '删除', exact: true }).click()
  await expect(button).toHaveCount(0)
  await expect(page.getByRole('table', { name: '我的销售', exact: true }).getByRole('row')).toHaveCount(11)
  expect(state.records.get('11')).toHaveLength(10)
  expect(state.records.get('22')).toHaveLength(11)
  await page.reload()
  await expect(page.getByRole('button', { name: '查看销售 11-saved-10', exact: true })).toHaveCount(0)
})

test('删除失败保留销售记录并显示错误', async ({ page }) => {
  const state = await setup(page, { initial: 1 })
  await page.route('**/api/manyibao-accounts/11/sales/11-saved-0', route => route.request().method() === 'DELETE'
    ? route.fulfill({ status: 500, json: { message: '删除失败，请重试' } }) : route.fallback())
  await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '删除销售 11-saved-0', exact: true }).click()
  await page.getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByText('删除失败，请重试', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '删除销售 11-saved-0', exact: true })).toBeEnabled()
  expect(state.records.get('11')).toHaveLength(1)
})


test('销售自动命名，参照盘点行内重命名并持久显示，取消和空名称不保存', async ({ page }) => {
  const state = await setup(page, { initial: 1 })
  await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '重命名销售 门店11 销售记录 0', exact: true }).click()
  await page.getByRole('textbox', { name: '销售名称', exact: true }).fill('   ')
  await page.getByRole('button', { name: '保存名称', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('请输入 1–120')
  await page.getByRole('textbox', { name: '销售名称', exact: true }).fill('取消的名称')
  await page.getByRole('button', { name: '取消重命名', exact: true }).click()
  expect(state.records.get('11')![0]!.version).toBe(0)
  await page.getByRole('button', { name: '重命名销售 门店11 销售记录 0', exact: true }).click()
  const nameInput = page.getByRole('textbox', { name: '销售名称', exact: true })
  await nameInput.fill('十月门店销售')
  await nameInput.dispatchEvent('keydown', { key: 'Enter', isComposing: true })
  await expect(nameInput).toBeEnabled()
  expect(state.records.get('11')?.[0]?.version).toBe(0)
  await nameInput.press('Enter')
  await expect(page.getByRole('button', { name: '重命名销售 十月门店销售', exact: true })).toBeVisible()
  expect(state.records.get('11')![0]!.version).toBe(1)
  await page.reload()
  await expect(page.getByRole('button', { name: '重命名销售 十月门店销售', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '查看销售 11-saved-0', exact: true }).click()
  await expect(page.locator('.summary-header')).toContainText('十月门店销售')
  await page.getByRole('dialog').getByRole('button', { name: '重命名销售 十月门店销售', exact: true }).click()
  await page.getByRole('textbox', { name: '销售名称', exact: true }).fill('销售详情新名称')
  await page.getByRole('button', { name: '保存名称', exact: true }).click()
  await expect(page.locator('.summary-header')).toContainText('销售详情新名称')
  await close(page)
  await expect(page.getByRole('button', { name: '重命名销售 销售详情新名称', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '获取销售', exact: true }).click()
  await expect(page.locator('.summary-header')).toContainText('门店11')
})


test('销售重命名冲突保留输入并显示错误', async ({ page }) => {
  await setup(page, { initial: 1 })
  await page.route('**/api/manyibao-accounts/11/sales/11-saved-0/name', route => route.fulfill({ status: 409, json: { message: '销售名称已更新，请刷新' } }))
  await page.goto('/sales?accountId=11')
  await page.getByRole('button', { name: '重命名销售 门店11 销售记录 0', exact: true }).click()
  await page.getByRole('textbox', { name: '销售名称', exact: true }).fill('我的新名称')
  await page.getByRole('button', { name: '保存名称', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('销售名称已更新，请刷新')
  await expect(page.getByRole('textbox', { name: '销售名称', exact: true })).toHaveValue('我的新名称')
})

for (const width of [1280, 320]) {
  test(`销售详情和助手可比较等长周期并追问（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    await setup(page, { initial: 1, ai: true })
    await page.goto('/sales?accountId=11')
    await page.getByRole('button', { name: '查看销售 11-saved-0' }).click()
    await page.getByRole('button', { name: 'AI 分析' }).click()
    const dialog = page.getByRole('dialog', { name: '销售分析' })
    await expect(dialog).toContainText('缺少基期')
    await dialog.getByRole('button', { name: '开始分析' }).click()
    await expect(dialog).toContainText('贡献 +4')
    await page.screenshot({ path: info.outputPath('sales-ai.png'), animations: 'disabled' })
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await dialog.getByRole('button', { name: '追问核对步骤' }).click()
    await expect(dialog).toContainText('请核对退货明细')
    await dialog.getByRole('button', { name: '关闭', exact: true }).last().click()
    await expect(dialog).toBeHidden()
    await close(page)
    await page.getByRole('button', { name: 'AI 助手' }).click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    await expect(drawer).toContainText('销售分析')
    await expect(drawer).not.toContainText('盘点差异')
    await drawer.getByText('门店11 销售记录 0').click()
    await drawer.getByRole('button', { name: '开始分析' }).click()
    await expect(drawer).toContainText('鸡堡净销量增加')
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  })
}
