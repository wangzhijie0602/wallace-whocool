import { expect, test } from '@playwright/test'
import { enterCalendarRange } from './helpers/calendar-date-picker'
import ExcelJS from 'exceljs'
import JSZip from 'jszip'
import { readFile } from 'node:fs/promises'

test('腌制消耗可重新打开已保存的查询，并导出周表、趋势图和明细', async ({ page }, info) => {
  test.setTimeout(60000)
  await page.clock.setFixedTime(new Date('2026-10-27T04:00:00Z'))
  const report = {
    items: ['辣肉', '香肉', '原味鸡排', '鸿运热辣鸡排', '伴翅', '西装鸡', '九块鸡', '翅中',
      '翅根', '鸡米花', '烤翅', '鸡腿', '荆楚翅根', '新奥腿排', '面包'].map(name => {
      if (name === '烤翅') return { name, unit: '对', rule: '按对计数' }
      if (name === '鸡腿') return { name, unit: '个', rule: '按个计数' }
      if (name === '面包') return { name, unit: '包', rule: '20 个 / 包' }
      return { name, unit: '包', rule: '25 片 / 包' }
    }),
    days: [
      { date: '2026-10-24', cached: true, quantities: ['1.2', '2.4', '10.3', '5.8', ...Array<string>(10).fill('1.2'), '1.3'] },
      { date: '2026-10-25', cached: true, quantities: null },
      { date: '2026-10-26', cached: true, quantities: ['0.0', '0.0', '14.6', '5.9', ...Array<string>(10).fill('0.0'), '2.0'] },
      { date: '2026-10-27', cached: false, quantities: ['-0.5', '-0.5', '16.6', '6.2', ...Array<string>(10).fill('-0.5'), '2.5'] },
    ],
    issues: [{ date: '2026-10-24', sale: { code: '0007', name: '测试菜品', quantity: '-2', reason: '未填写原料配方' } }],
    details: [{ date: '2026-10-24', ingredient: { productCode: '0008', productName: '香辣堡', salesQuantity: '30',
      materialCode: '011003', materialName: '腿肉', recipeQuantity: '1', unit: '片', quantity: '30' },
      preparation: '辣肉', quantity: '1.2', unit: '包' },
    { date: '2026-10-24', ingredient: { productCode: '0009', productName: '原味鸡排堡', salesQuantity: '4',
      materialCode: '011004', materialName: '原味鸡排', recipeQuantity: '0.123456', unit: '片', quantity: '0.493824' },
      preparation: '原味鸡排', quantity: '0.0411520000000000001', unit: '包' }],
  }
  const record = { id: 'd11fec2a-3b30-4345-a281-6ceff3374f2d', startDate: '2026-10-24', endDate: '2026-10-27',
    savedAt: '2026-10-27T12:00:00+08:00', lineCount: 2, name: '十月腌制消耗', version: 0 }
  let queries = 0, opened = 0, deleted = false
  await page.context().route(/^https?:\/\/[^/]+\/api\//, route => {
    const path = new URL(route.request().url()).pathname
    if (path === '/api/auth/me') return route.fulfill({ json: { id: 3, username: 'member', roles: ['USER'], permissions: ['marinade:access', 'ai:use'], enabled: true } })
    if (path === '/api/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === '/api/manyibao-accounts') return route.fulfill({ json: { items: [{ id: 11, username: 'store', remark: '测试门店' }], total: 1 } })
    if (path === '/api/manyibao-accounts/11/sales/marinade') {
      const items = queries && !deleted ? [record] : []
      return route.fulfill({ json: { items, total: items.length, page: 1, size: 10 } })
    }
    if (path === `/api/manyibao-accounts/11/sales/marinade/${record.id}/name`) {
      expect(route.request().method()).toBe('PATCH')
      const name = record.version === 0 ? '十月末复核' : '十月末腌制复核'
      expect(route.request().postDataJSON()).toEqual({ version: record.version, name })
      record.name = name
      record.version++
      return route.fulfill({ json: record })
    }
    if (path === `/api/manyibao-accounts/11/sales/marinade/${record.id}/open`) {
      expect(route.request().method()).toBe('POST')
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      opened++
      return route.fulfill({ json: { record, report } })
    }
    if (path === `/api/manyibao-accounts/11/sales/marinade/${record.id}` && route.request().method() === 'DELETE') {
      deleted = true
      return route.fulfill({ status: 204 })
    }
    if (path === '/api/manyibao-accounts/11/sales/marinade/query') {
      queries++
      expect(route.request().postDataJSON()).toEqual({ startDate: '2026-10-24', endDate: '2026-10-27' })
      return route.fulfill({ json: { record, report } })
    }
    return route.fulfill({ status: 404 })
  })
  await page.goto('/marinade')
  await expect(page.getByRole('button', { name: '导出 Excel', exact: true })).toHaveCount(0)
  await enterCalendarRange(page, '销售日期', '2026-10-24', '2026-10-27')
  await page.getByRole('button', { name: '获取腌制消耗', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: '每日腌制消耗', exact: true })
  await expect(dialog.getByRole('table', { name: '腌制消耗 2026-10-19 至 2026-10-25' })).toBeVisible()
  await expect(dialog.getByRole('button', { name: '导出 Excel', exact: true })).toBeEnabled()
  await dialog.getByRole('button', { name: 'AI 分析' }).click()
  const preview = page.getByRole('dialog', { name: '腌制消耗分析' })
  await expect(preview).toContainText('无销售记录的日期不计入日均')
  await page.keyboard.press('Escape')
  await expect(preview).toBeHidden()
  await expect(dialog).toBeVisible()
  await dialog.getByRole('tab', { name: '待核对销售（1）' }).click()
  await expect(dialog.getByRole('tabpanel', { name: '待核对销售（1）' })).toContainText('未填写原料配方')
  await dialog.getByRole('tab', { name: '换算说明' }).click()
  await expect(dialog.getByRole('table', { name: '腌制品换算规则' })).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
  await page.reload()
  await expect(page.getByRole('heading', { name: '我的腌制消耗', exact: true })).toBeVisible()
  const saved = page.getByRole('table', { name: '我的腌制消耗', exact: true })
  await expect(saved.getByRole('cell', { name: '2026-10-24 至 2026-10-27', exact: true })).toBeVisible()
  await saved.getByRole('button', { name: '重命名腌制消耗 十月腌制消耗', exact: true }).click()
  await saved.getByRole('textbox', { name: '腌制消耗名称', exact: true }).fill('十月末复核')
  await saved.getByRole('button', { name: '保存名称', exact: true }).click()
  await expect(saved.getByRole('button', { name: '重命名腌制消耗 十月末复核', exact: true })).toBeVisible()
  const view = saved.getByRole('link', { name: '查看 十月末复核', exact: true })
  await expect(view.locator('svg')).toBeVisible()
  const openedPage = page.waitForEvent('popup')
  await view.click()
  const detail = await openedPage
  await expect(detail).toHaveURL(new RegExp(`/marinade/accounts/11/records/${record.id}$`))
  await expect(detail.getByRole('button', { name: /^当前门店：/ })).toHaveCount(0)
  await expect(detail.getByRole('link', { name: /我的腌制消耗/ })).toHaveCount(0)
  await expect(detail.getByRole('heading', { name: /十月末复核/ })).toBeVisible()
  await expect(detail.getByText('已保存', { exact: true })).toHaveCount(0)
  await expect(detail.getByText(/2026-10-24 至 2026-10-27 · 保存于/)).toHaveCount(0)
  await detail.getByRole('button', { name: '重命名腌制消耗 十月末复核', exact: true }).click()
  await detail.getByRole('textbox', { name: '腌制消耗名称', exact: true }).fill('十月末腌制复核')
  await detail.getByRole('button', { name: '保存名称', exact: true }).click()
  await expect(detail.getByRole('heading', { name: /十月末腌制复核/ })).toBeVisible()
  await expect(dialog).toBeHidden()
  await expect(saved).toBeVisible()
  const consumptionTab = detail.getByRole('tab', { name: '每日消耗' })
  const trendTab = detail.getByRole('tab', { name: '消耗趋势' })
  const issuesTab = detail.getByRole('tab', { name: '待核对销售（1）' })
  const consumptionPanel = detail.getByRole('tabpanel', { name: '每日消耗' })
  const issuesPanel = detail.getByRole('tabpanel', { name: '待核对销售（1）' })
  await expect(consumptionTab).toHaveAttribute('aria-selected', 'true')
  await expect(consumptionPanel.getByRole('table')).toHaveCount(2)
  await expect(consumptionPanel.getByRole('row', { name: /面包（包）/ }).first()).toContainText('1.3')
  await expect(issuesPanel).toBeHidden()
  await consumptionTab.press('ArrowRight')
  await expect(trendTab).toBeFocused()
  await trendTab.press('ArrowRight')
  await expect(issuesTab).toBeFocused()
  await expect(consumptionPanel).toBeHidden()
  await expect(issuesPanel.getByRole('cell', { name: '0007', exact: true })).toBeVisible()
  await issuesTab.press('ArrowRight')
  await expect(detail.getByRole('tab', { name: '换算说明' })).toBeFocused()
  const conversionTable = detail.getByRole('table', { name: '腌制品换算规则' })
  await expect(conversionTable.getByRole('row')).toHaveCount(report.items.filter(item => item.unit === '包').length + 1)
  await expect(conversionTable.getByRole('row', { name: /辣肉/ })).toContainText('25 片 / 包')
  await expect(conversionTable.getByRole('row', { name: /面包/ })).toContainText('20 个 / 包')
  await expect(conversionTable.getByRole('row', { name: /烤翅|鸡腿/ })).toHaveCount(0)
  await trendTab.click()
  const trend = detail.getByRole('tabpanel', { name: '消耗趋势' })
  const selector = trend.getByRole('combobox', { name: '腌制品' })
  const spicyChart = trend.getByRole('img', { name: /^辣肉每日消耗折线图/ })
  await expect(selector).toHaveValue('辣肉')
  await expect(spicyChart).toBeVisible()
  await expect(spicyChart.locator('circle')).toHaveCount(3)
  await expect(spicyChart.locator('.point-value')).toHaveText(['1.2', '0.0', '-0.5'])
  const minorLines = spicyChart.locator('.minor-line')
  await expect(spicyChart.locator('text[dominant-baseline]')).toHaveText(['-1', '-0.5', '0', '0.5', '1', '1.5'])
  await expect(minorLines).toHaveCount(5)
  await expect(minorLines.first()).toHaveCSS('stroke-dasharray', '4px, 4px')
  await expect(spicyChart.locator('g:has(> .minor-line) > text')).toHaveCount(0)
  await expect(trend.getByRole('status')).toHaveClass('sr-only')
  await expect(trend.getByRole('status')).toContainText('-0.5 包')
  await spicyChart.press('ArrowLeft')
  await expect(trend.getByRole('status')).toContainText('0.0 包')
  await spicyChart.press('ArrowLeft')
  await expect(trend.getByRole('status')).toContainText('无数据')
  await selector.selectOption('香肉')
  const otherChart = trend.getByRole('img', { name: /^香肉每日消耗折线图/ })
  await otherChart.press('ArrowLeft')
  await otherChart.press('ArrowLeft')
  await otherChart.press('ArrowLeft')
  await expect(trend.getByRole('status')).toContainText('2.4 包')
  await selector.selectOption('原味鸡排')
  const chickenChart = trend.getByRole('img', { name: /^原味鸡排每日消耗折线图/ })
  await expect(chickenChart.locator('text[dominant-baseline]')).toHaveText(['10', '11', '12', '13', '14', '15', '16', '17'])
  await selector.selectOption('鸿运热辣鸡排')
  const narrowChart = trend.getByRole('img', { name: /^鸿运热辣鸡排每日消耗折线图/ })
  await expect(narrowChart.locator('text[dominant-baseline]')).toHaveText(['5.7', '5.8', '5.9', '6', '6.1', '6.2', '6.3'])
  const dayFilter = trend.getByRole('radiogroup', { name: '星期筛选' })
  const dateTicks = narrowChart.locator('.date-tick')
  await expect(dayFilter.getByRole('radio', { name: '全部' })).toBeChecked()
  await expect(dateTicks).toHaveText(['10-24', '10-25', '10-26', '10-27'])
  await dayFilter.getByText('周一到周四', { exact: true }).click()
  await expect(dateTicks).toHaveText(['10-26', '10-27'])
  await expect(narrowChart.locator('.point-value')).toHaveText(['5.9', '6.2'])
  await dayFilter.getByText('仅五六日', { exact: true }).click()
  await expect(dateTicks).toHaveText(['10-24', '10-25'])
  await expect(narrowChart.locator('.point-value')).toHaveText(['5.8'])
  await dayFilter.getByText('全部', { exact: true }).click()
  await expect(dateTicks).toHaveCount(4)
  await selector.selectOption('面包')
  const breadChart = trend.getByRole('img', { name: /^面包每日消耗折线图/ })
  await expect(breadChart.locator('.point-value')).toHaveText(['1.3', '2.0', '2.5'])
  await consumptionTab.click()
  await expect(consumptionPanel).toBeVisible()

  const downloadPromise = detail.waitForEvent('download')
  await detail.getByRole('button', { name: '导出 Excel', exact: true }).click()
  const download = await downloadPromise
  expect(download.suggestedFilename()).toBe('腌制消耗_2026-10-24_2026-10-27.xlsx')
  const path = info.outputPath(download.suggestedFilename())
  await download.saveAs(path)
  expect(queries).toBe(1)
  expect(opened).toBe(1)

  const workbook = new ExcelJS.Workbook()
  await workbook.xlsx.readFile(path)
  expect(workbook.worksheets.map(sheet => sheet.name)).toEqual(['每日腌制消耗', '消耗趋势图', '耗用明细', '待核对', '换算说明', '图表数据'])
  const weekly = workbook.getWorksheet('每日腌制消耗')!
  expect(weekly.getCell('A1').value).toBe('2026-10-19 至 2026-10-25')
  expect(weekly.getCell('G2').value).toBe('周六')
  expect(weekly.getCell('B4').value).toBeNull()
  expect(weekly.getCell('G4').value).toBe(1.2)
  expect(weekly.getCell('G4').numFmt).toBe('0.0')
  expect(weekly.getCell('H4').value).toBeNull()
  expect(weekly.getCell('A18').value).toBe('面包（包）')
  expect(weekly.getCell('G18').value).toBe(1.3)
  expect(weekly.getCell('A20').value).toBe('2026-10-26 至 2026-11-01')
  expect(weekly.getCell('B23').value).toBe(0)
  expect(weekly.getCell('C23').value).toBe(-0.5)
  expect(workbook.getWorksheet('待核对')!.getCell('B2').value).toBe('0007')
  expect(workbook.getWorksheet('待核对')!.getCell('E2').value).toBe('未填写原料配方')
  const details = workbook.getWorksheet('耗用明细')!
  expect(details.getCell('B2').value).toBe('0008')
  expect(details.getCell('E2').value).toBe('011003')
  expect(details.getCell('I2').value).toBe(30)
  expect(details.getCell('K2').value).toBe(1.2)
  expect(details.getCell('K3').value).toBe('0.0411520000000000001')
  expect(details.getCell('K3').numFmt).toBe('@')
  expect(details.getCell('G3').value).toBe(0.123456)
  expect(details.getCell('G3').numFmt).toBe('0.##############################')
  expect(workbook.getWorksheet('换算说明')!.getCell('C2').value).toBe('25 片 / 包')
  expect(workbook.getWorksheet('换算说明')!.getCell('C16').value).toBe('20 个 / 包')
  const chartData = workbook.getWorksheet('图表数据')!
  expect(chartData.state).toBe('hidden')
  expect(chartData.rowCount).toBe(5)
  expect(chartData.getCell('B3').value).toBeNull()

  const packageZip = await JSZip.loadAsync(await readFile(path))
  expect(packageZip.file(/^xl\/charts\/chart\d+\.xml$/)).toHaveLength(15)
  expect(await packageZip.file('xl/charts/chart15.xml')!.async('string')).toContain("'图表数据'!$P$2:$P$5")
  const chart = await packageZip.file('xl/charts/chart1.xml')!.async('string')
  expect(chart).toContain("'图表数据'!$B$2:$B$5")
  expect(chart).toContain('<c:dispBlanksAs val="gap"/>')
  expect(chart).toContain('<c:plotVisOnly val="0"/>')
  const valueCache = chart.match(/<c:val>(.*?)<\/c:val>/s)?.[1]
  expect(valueCache).not.toContain('<c:pt idx="1">')
  expect(valueCache).toContain('<c:pt idx="2"><c:v>0</c:v></c:pt>')

  await detail.reload()
  await expect(detail.getByRole('heading', { name: /十月末腌制复核/ })).toBeVisible()
  expect(opened).toBe(2)
  await detail.setViewportSize({ width: 320, height: 780 })
  const firstWeek = detail.getByRole('table', { name: '腌制消耗 2026-10-19 至 2026-10-25' })
  const secondWeek = detail.getByRole('table', { name: '腌制消耗 2026-10-26 至 2026-11-01' })
  await expect(firstWeek.getByRole('row').first().getByRole('columnheader')).toHaveText(['周一', '周二', '周三', '周四', '周五', '周六', '周日'])
  await expect(firstWeek.getByRole('columnheader', { name: '10/25', exact: true })).toBeInViewport()
  const chicken = firstWeek.getByRole('rowheader', { name: '九块鸡（包）', exact: true })
  await expect(chicken.locator('.marinade-week-unit')).toHaveCSS('white-space', 'nowrap')
  expect(await chicken.evaluate(label => {
    const text = document.createRange()
    text.selectNodeContents(label)
    return new Set(Array.from(text.getClientRects(), rect => Math.round(rect.top))).size
  })).toBe(1)
  const firstRow = firstWeek.getByRole('row').filter({ has: detail.getByRole('rowheader', { name: '辣肉（包）', exact: true }) })
  await expect(firstRow.getByRole('cell')).toHaveText(['—', '—', '—', '—', '—', '1.2', '—'])
  const secondRow = secondWeek.getByRole('row').filter({ has: detail.getByRole('rowheader', { name: '辣肉（包）', exact: true }) })
  await expect(secondRow.getByRole('cell')).toHaveText(['0.0', '-0.5', '—', '—', '—', '—', '—'])
  for (const week of [firstWeek, secondWeek]) {
    const dimensions = await week.evaluate(table => ({
      table: table.scrollWidth,
      container: table.parentElement!.clientWidth,
    }))
    expect(dimensions.table).toBeLessThanOrEqual(dimensions.container)
    const headingWidths = await week.getByRole('row').first().getByRole('columnheader').evaluateAll(headers => headers.map(header => header.getBoundingClientRect().width))
    const materialHeader = week.getByRole('rowheader', { name: '星期', exact: true })
    expect((await materialHeader.boundingBox())!.width).toBeGreaterThan(headingWidths[0]! * 1.5)
  }
  expect(await detail.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await detail.getByRole('tab', { name: /待核对销售/ }).click()
  const issuesTable = detail.getByRole('table', { name: '待核对的销售记录' })
  expect(await issuesTable.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await detail.close()
  await page.setViewportSize({ width: 360, height: 800 })
  await page.reload()
  await expect(saved).toBeVisible()
  expect(await saved.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  const remove = saved.getByRole('button', { name: '删除腌制消耗 十月末腌制复核', exact: true })
  await remove.click()
  const confirmation = page.getByRole('dialog', { name: '删除腌制消耗记录', exact: true })
  await expect(confirmation).toContainText('每日缓存会保留')
  await confirmation.getByRole('button', { name: '取消', exact: true }).click()
  expect(deleted).toBe(false)
  await expect(remove).toBeEnabled()
  await remove.click()
  await confirmation.getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByText('暂无腌制消耗记录。', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '导出 Excel', exact: true })).toHaveCount(0)
  expect(deleted).toBe(true)
})

for (const width of [1280, 320]) {
  test(`腌制 AI 分析读取当前记录并区分本地结果（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 820 })
    const id = 'd11fec2a-3b30-4345-a281-6ceff3374f2d'
    const path = `/api/manyibao-accounts/11/sales/marinade/${id}`
    const date = '2026-10-24'
    await page.route(/^https?:\/\/[^/]+\/api\//, route => {
      const url = new URL(route.request().url())
      if (url.pathname === '/api/auth/me') return route.fulfill({ json: { id: 3, username: 'member', roles: ['USER'], permissions: ['marinade:access', 'ai:use'], enabled: true } })
      if (url.pathname === '/api/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
      if (url.pathname === path + '/open') return route.fulfill({ json: {
        record: { id, startDate: date, endDate: date, name: '周末腌制消耗', version: 3, lineCount: 1, savedAt: date },
        report: { items: [{ name: '辣肉', unit: '包', rule: '25 片 / 包' }], days: [{ date, cached: true, quantities: ['3.2'] }], issues: [], details: [] },
      } })
      if (url.pathname === path + '/analysis/stream') {
        expect(url.searchParams.get('version')).toBe('3')
        expect(route.request().headers()['x-csrf-token']).toBe('csrf')
        const result = {
          conversationId: id,
          facts: { period: date, metrics: ['有销售天数', '无销售天数', '非零品类', '待核对销售']
            .map((label, i) => ({ label, value: [1, 0, 1, 0][i] })), details: ['辣肉（包）· 合计 3.2，日均 3.2，最高 3.2（2026-10-24）'] },
          analysis: '', notice: '尚未配置 DeepSeek，当前仅展示本地统计。', retryable: false,
        }
        return route.fulfill({ contentType: 'text/event-stream', body: `event:done\ndata:${JSON.stringify(result)}\n\n` })
      }
      return route.fulfill({ status: 404 })
    })
    await page.goto(`/marinade/accounts/11/records/${id}`)
    await page.getByRole('button', { name: 'AI 分析' }).click()
    const dialog = page.getByRole('dialog', { name: '腌制消耗分析' })
    await dialog.getByRole('button', { name: '开始分析' }).click()
    await expect(dialog).toContainText('仅展示本地统计')
    await expect(dialog).toContainText('日均 3.2')
    await expect(dialog.getByText('DeepSeek 解读')).toHaveCount(0)
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth && el.getBoundingClientRect().right <= innerWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('marinade-ai.png'), animations: 'disabled' })
    await page.keyboard.press('Escape')
    await expect(dialog).toBeHidden()
    await page.route('**/api/auth/me', route => route.fulfill({ json: {
      id: 3, username: 'member', roles: ['USER'], permissions: ['marinade:access'], enabled: true,
    } }))
    await page.reload()
    await expect(page.getByRole('heading', { name: '周末腌制消耗' })).toBeVisible()
    await expect(page.getByRole('button', { name: '导出 Excel' })).toBeEnabled()
    await expect(page.getByRole('button', { name: 'AI 分析' })).toHaveCount(0)
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  })
}
