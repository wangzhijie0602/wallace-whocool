import { expect, test, type Page } from '@playwright/test'
import { openNavigationMenu } from './helpers/main-navigation'
import { calendarDay, dateTrigger, openCalendar } from './helpers/calendar-date-picker'
import ExcelJS from 'exceljs'
import { managerWorkHoursPay, normalizeHourlyRate, sumWorkHours, sumWorkHoursWages, workHoursWage } from '../../src/utils/work-hours-pay'
import type { WorkHoursDetail } from '../../src/types/work-hours'

const firstId = '11111111-1111-4111-8111-111111111111'
const employee = { name: '员工甲', userId: '0001234567890123456789', department: '一店' }
const user = { id: 1, username: 'member', enabled: true, createdAt: '2026-10-01T00:00:00Z', roles: ['USER'], permissions: ['marinade:access', 'work-hours:access', 'schedules:access'] }
function report(id = firstId): WorkHoursDetail {
  return {
    record: { id, name: '八月考勤 工时', version: 0, sourceFilename: '八月考勤.xlsx', startDate: '2026-08-23', endDate: '2026-08-23', recordCount: 3, employeeCount: 1, totalHours: 4.5, nightHours: 2.5, tripleHours: 2.5, subsidyDays: 1, anomalyCount: 1, createdAt: '2026-10-30T02:00:00Z', updatedAt: '2026-10-30T02:00:00Z' },
    calculation: {
      ruleVersion: 'attendance-v1', dates: ['2026-08-23'], tripleDates: ['2026-08-24'],
      employees: [{ employee, hours: 4.5, nightHours: 2.5, tripleHours: 2.5, subsidyDays: 1, subsidyAmount: 3, subsidyDates: ['2026-08-23'] }],
      daily: [{ employee, date: '2026-08-23', punchCount: 3, pairCount: 1, rawHours: 4.75, hours: 4.5, subsidyDays: 1, punches: ['2026-08-23T22:00:00', '2026-08-24T02:45:00', '2026-08-24T04:00:00'] }],
      night: [{ employee, date: '2026-08-23', rawHours: 2.75, hours: 2.5, segments: [{ start: '2026-08-24T00:00:00', end: '2026-08-24T02:45:00' }] }],
      triple: [{ employee, date: '2026-08-24', rawHours: 2.75, hours: 2.5, segments: [{ start: '2026-08-24T00:00:00', end: '2026-08-24T02:45:00' }] }],
      pairs: [{ employee, date: '2026-08-23', number: 1, start: '2026-08-23T22:00:00', end: '2026-08-24T02:45:00', hours: 4.75 }],
      anomalies: [{ employee, date: '2026-08-23', unmatched: '2026-08-24T04:00:00', punches: ['2026-08-23T22:00:00', '2026-08-24T02:45:00', '2026-08-24T04:00:00'] }],
      punches: [{ sourceRow: 4, employee, attendanceDate: '2026-08-23', punchTime: '2026-08-23T22:00:00' }, { sourceRow: 5, employee, attendanceDate: '2026-08-23', punchTime: '2026-08-24T02:45:00' }, { sourceRow: 6, employee, attendanceDate: '2026-08-23', punchTime: '2026-08-24T04:00:00' }],
    },
  }
}
async function setup(page: Page, count = 0, superAdmin = false) {
  const reports = new Map<string, WorkHoursDetail>()
  const uploads: Buffer[] = []
  for (let n = 0; n < count; n++) {
    const id = n === 0 ? firstId : `${String(n).padStart(8, '0')}-1111-4111-8111-111111111111`
    const value = report(id); value.record.name = `八月工时 ${n}`; reports.set(id, value)
  }
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname, method = request.method()
    if (path === '/api/auth/me') return route.fulfill({ json: { ...user, roles: [superAdmin ? 'SUPER_ADMIN' : 'USER'], superAdmin } })
    if (path === '/api/manyibao-accounts') return route.fulfill({ json: { items: [], total: 0 } })
    if (path === '/api/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'test-hours-token' } })
    if (path === '/api/work-hours' && method === 'POST') {
      expect(request.headers()['x-csrf-token']).toBe('test-hours-token')
      expect(request.headers()['content-type']).toContain('multipart/form-data')
      uploads.push(request.postDataBuffer()!)
      const value = report(); reports.set(value.record.id, value)
      return route.fulfill({ status: 201, json: value })
    }
    if (path === '/api/work-hours') {
      const page = Number(url.searchParams.get('page') || 1), values = [...reports.values()].map(report => report.record)
      return route.fulfill({ json: { items: values.slice((page - 1) * 10, page * 10), page, total: values.length, size: 10 } })
    }
    const rateMatch = path.match(/^\/api\/work-hours\/([a-f0-9-]+)\/hourly-rates$/)
    if (rateMatch && method === 'PUT') {
      expect(request.headers()['x-csrf-token']).toBe('test-hours-token')
      const value = reports.get(rateMatch[1]!)
      if (!value) return route.fulfill({ status: 404, json: { message: '工时记录不存在' } })
      const body = request.postDataJSON()
      if (body.version !== (value.hourlyRatesVersion || 0)) return route.fulfill({ status: 409, json: { message: '工时记录已在其他页面更新，请刷新后重试' } })
      value.hourlyRates = body.hourlyRates
      value.subsidyStandard = body.subsidyStandard ?? value.subsidyStandard ?? '3'
      value.hourlyRatesVersion = (value.hourlyRatesVersion || 0) + 1
      return route.fulfill({ json: { hourlyRates: value.hourlyRates, hourlyRatesVersion: value.hourlyRatesVersion, subsidyStandard: value.subsidyStandard } })
    }
    const match = path.match(/^\/api\/work-hours\/([a-f0-9-]+)(\/name)?$/)
    if (match) {
      const value = reports.get(match[1]!)
      if (!value) return route.fulfill({ status: 404, json: { message: '工时记录不存在或无权访问' } })
      if (method === 'GET') return route.fulfill({ json: value })
      if (method === 'PATCH') {
        const body = request.postDataJSON() as { name: string; version: number }
        if (body.version !== value.record.version) return route.fulfill({ status: 409, json: { message: '工时记录已在其他页面更新，请刷新后重试' } })
        value.record = { ...value.record, name: body.name, version: value.record.version + 1 }
        return route.fulfill({ json: value.record })
      }
      if (method === 'DELETE') {
        if (Number(url.searchParams.get('version')) !== value.record.version) return route.fulfill({ status: 409, json: { message: '工时记录已在其他页面更新，请刷新后重试' } })
        reports.delete(match[1]!); return route.fulfill({ status: 204 })
      }
    }
    return route.fulfill({ status: 404, json: { message: '测试接口不存在' } })
  })
  return { reports, uploads }
}
async function workbook() {
  const workbook = new ExcelJS.Workbook(), sheet = workbook.addWorksheet('原始记录')
  sheet.addRow(['姓名', 'UserId', '部门', '考勤日期', '考勤时间'])
  sheet.addRow(['员工甲', employee.userId, '一店', '26-08-23 星期日', '2026-08-23 22:00'])
  sheet.addRow(['员工甲', employee.userId, '一店', '26-08-23 星期日', '2026-08-24 02:45'])
  return { name: '八月考勤.xlsx', mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', buffer: Buffer.from(await workbook.xlsx.writeBuffer()) }
}

for (const width of [1280, 320]) {
  test(`人效来源确认与切换（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 800 })
    await setup(page, 1)
    await page.route('**/api/auth/me', route => route.fulfill({ json: {
      ...user, permissions: [...user.permissions, 'sales:access', 'ai:use'],
    } }))
    await page.route('**/api/schedules?*', route => route.fulfill({ json: { total: 2, page: 1, size: 8, items: [
      { id: 'draft', name: '未发布班表', status: 'DRAFT', startDate: '2026-08-20', endDate: '2026-08-31' },
      { id: 'plan', name: '八月排班', status: 'PUBLISHED', startDate: '2026-08-20', endDate: '2026-08-31', version: 3 },
    ] } }))
    await page.route('**/api/manyibao-accounts?*', route => route.fulfill({ json: { total: 2, items: [
      { id: 11, username: 'east', storeName: '东店' }, { id: 22, username: 'west', storeName: '西店' },
    ] } }))
    const actions: boolean[] = []
    await page.route(`**/api/work-hours/${firstId}/ai/efficiency`, route => {
      const body = route.request().postDataJSON()
      expect(route.request().headers()['x-csrf-token']).toBe('test-hours-token')
      expect(JSON.stringify(body)).not.toContain(employee.name)
      if (actions.length) expect(body).toMatchObject({ accountId: 11, confirmed: true, scheduleId: 'plan', scheduleVersion: 3 })
      else expect(body.accountId).toBeUndefined()
      actions.push(body.explain)
      return route.fulfill({ json: { facts: {
        metrics: [{ label: '考勤天数', value: 1 }, { label: '跨日打卡对', value: 1 }, { label: '未配对人日', value: 1 }],
        details: ['配对工时 4.75 小时', body.accountId ? '不计算人效，缺少日期或打卡未配对。' : '未确认同店完整考勤与销售范围'],
      }, salesId: body.accountId ? firstId : null, analysis: body.explain ? '请优先核对落单打卡。' : '' } })
    })
    await page.goto(`/work-hours/${firstId}`)
    const panel = page.getByRole('region', { name: '工时与人效分析' })
    await panel.getByText('AI 工时与人效分析').click()
    await expect(panel).toContainText('配对工时 4.75')
    await panel.getByText('查找已发布排班').click()
    await panel.getByLabel('同期排班').selectOption('plan')
    await expect(panel.locator('option[value="draft"]')).toHaveCount(0)
    await panel.getByText('查找销售门店').click()
    await panel.getByLabel('销售门店').selectOption('11')
    await expect(panel.getByText('核对统计')).toBeDisabled()
    await panel.getByRole('checkbox').check()
    await panel.getByText('核对统计').click()
    await expect(panel).toContainText('不计算人效')
    await panel.getByText(/AI 解读/).click()
    await expect(panel).toContainText('请优先核对落单打卡')
    expect(actions).toEqual([false, false, true])
    await panel.screenshot({ path: info.outputPath('hours.png'), animations: 'disabled' })
    expect(await panel.evaluate(el => el.scrollWidth <= el.clientWidth)).toBeTruthy()
    await panel.getByLabel('销售门店').selectOption('22')
    await expect(panel.getByRole('checkbox')).not.toBeChecked()
    await expect(panel).not.toContainText('请优先核对落单打卡')
  })
}

test('首页和主导航可进入工时，上传计算后自动保存并可刷新重新打开', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/')
  const dailyOperations = await openNavigationMenu(page, '日常运营')
  await expect(dailyOperations.getByRole('menuitem')).toHaveText(['腌制', '工时', '排班'])
  await dailyOperations.getByRole('menuitem', { name: '工时', exact: true }).click()
  await expect(page.getByRole('heading', { name: '还没有工时记录' })).toBeVisible()
  await page.getByRole('button', { name: '开始计算', exact: true }).click()
  await expect(page.getByRole('button', { name: '计算并保存工时', exact: true })).toBeDisabled()
  await page.getByLabel('考勤 Excel', { exact: true }).setInputFiles(await workbook())
  await page.locator('label.el-checkbox').filter({ hasText: '三薪计算' }).click()
  await expect(page.getByRole('checkbox', { name: '三薪计算' })).toBeChecked()
  await page.getByRole('button', { name: '计算并保存工时', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('至少选择一个三薪日期')
  const triplePicker = await openCalendar(page, '三薪日期')
  await calendarDay(triplePicker, '24').click()
  await triplePicker.getByRole('button', { name: '完成', exact: true }).click()
  await expect(triplePicker).toBeHidden()
  await expect(page.getByRole('tabpanel', { name: '工时计算', exact: true }).getByRole('alert')).toHaveCount(0)
  await page.screenshot({ path: '../tmp/work-hours-upload.png', fullPage: true, animations: 'disabled' })
  await page.getByRole('button', { name: '计算并保存工时', exact: true }).click()
  await expect(page).toHaveURL(`/work-hours/${firstId}`)
  await expect(page.getByRole('navigation', { name: '主导航' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: /^当前门店：/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '账号菜单' })).toBeVisible()
  await expect(page.getByText('已保存', { exact: true })).toHaveCount(0)
  await expect(page.getByText(/来源：八月考勤\.xlsx/)).toHaveCount(0)
  await expect(page.getByRole('table', { name: '工时汇总', exact: true }).getByRole('columnheader', { name: 'UserId', exact: true })).toHaveCount(0)
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toContainText('4.5')
  await page.screenshot({ path: '../tmp/work-hours-result.png', fullPage: true, animations: 'disabled' })
  expect(state.uploads).toHaveLength(1)
  expect(state.uploads[0]!.toString()).toContain('name="tripleDates"')
  expect(state.uploads[0]!.toString()).toMatch(/name="tripleDates"\r\n\r\n\d{4}-\d{2}-24/)
  await page.reload()
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toContainText('员工甲')
  await page.goBack()
  await expect(page.getByRole('table', { name: '我的工时', exact: true })).toContainText('八月考勤 工时')
  await expect(page.getByRole('navigation', { name: '主导航' })).toBeVisible()
  await expect(page.getByRole('link', { name: '打开工时 八月考勤 工时' })).toHaveAttribute('target', '_blank')
})

test('按分类显示补贴、跨夜、三薪、配对、异常和原始记录，并支持员工筛选', async ({ page }) => {
  await setup(page, 1, true)
  await page.goto(`/work-hours/${firstId}`)
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '高级', exact: true })).toHaveCount(0)
  await page.goto('/')
  await page.getByRole('switch', { name: '显示调试信息' }).click()
  await page.goto(`/work-hours/${firstId}`)
  await page.getByRole('tab', { name: '高低温补贴', exact: true }).click()
  const subsidy = page.getByRole('table', { name: '高低温补贴', exact: true })
  await expect(subsidy.getByRole('columnheader', { name: '补贴日期', exact: true })).toHaveCount(0)
  await expect(subsidy.getByRole('columnheader')).toHaveCount(5)
  await subsidy.locator('.hours-subsidy-count').hover()
  await expect(page.getByRole('tooltip').filter({ hasText: '补贴日期：' })).toContainText('2026-08-23')
  const advanced = page.getByRole('button', { name: '高级', exact: true })
  await expect(advanced).toHaveAttribute('aria-expanded', 'false')
  await expect(page.getByRole('tab', { name: '夜宵工时', exact: true })).toHaveCount(0)
  for (const tab of ['夜宵工时', '三薪工时']) {
    await advanced.click()
    await page.getByRole('menuitem', { name: tab, exact: true }).click()
    await expect(advanced).toHaveAttribute('aria-expanded', 'false')
    await expect(page.getByRole('table', { name: tab, exact: true })).toContainText('2026-08-24 00:00:00')
    await expect(page.getByRole('table', { name: tab, exact: true })).toContainText('2.5')
    await expect(page.getByRole('button', { name: '展开每日计薪工时', exact: true })).toHaveCount(0)
    await expect(page.getByRole('table', { name: '每日计薪工时矩阵', exact: true })).toHaveCount(0)
  }
  await advanced.click()
  await page.getByRole('menuitem', { name: '配对明细', exact: true }).click()
  await expect(page.getByRole('table', { name: '配对明细', exact: true })).toContainText('4.75')
  await page.getByRole('tab', { name: '异常打卡（1）', exact: true }).click()
  await expect(page.getByRole('table', { name: '异常打卡（1）', exact: true })).toContainText('2026-08-24 04:00:00')
  await advanced.click()
  await page.getByRole('menuitem', { name: '原始记录', exact: true }).click()
  await expect(page.getByRole('table', { name: '原始记录', exact: true }).getByRole('row')).toHaveCount(4)
  await advanced.click()
  await page.keyboard.press('Escape')
  await expect(advanced).toHaveAttribute('aria-expanded', 'false')
  await expect(page.getByRole('table', { name: '原始记录', exact: true })).toBeVisible()
  await page.setViewportSize({ width: 360, height: 780 })
  await advanced.click()
  await page.getByRole('menuitem', { name: '每日工时', exact: true }).click()
  const daily = page.getByRole('table', { name: '每日工时', exact: true })
  await expect(daily).toBeVisible()
  expect(await daily.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await page.getByRole('tab', { name: '工时汇总', exact: true }).click()
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toBeVisible()

})

test('补贴标准默认3元，统一修改所有员工、顶部合计并自动保存', async ({ page }) => {
  await page.clock.install()
  const state = await setup(page, 1)
  const value = state.reports.get(firstId)!
  value.calculation.employees.push({ ...value.calculation.employees[0]!, employee: { ...employee, name: '员工乙', userId: 'other' } })
  value.record.subsidyDays = 2
  await page.goto(`/work-hours/${firstId}`)
  await page.getByRole('tab', { name: '高低温补贴', exact: true }).click()
  const table = page.getByRole('table', { name: '高低温补贴', exact: true })
  await expect(table.getByRole('columnheader', { name: 'UserId', exact: true })).toHaveCount(0)
  const standard = page.getByRole('textbox', { name: '统一补贴标准', exact: true })
  await expect(standard).toHaveValue('3')
  await standard.fill('5.25')
  for (const row of await table.locator('tbody tr').all()) {
    await expect(row.getByRole('cell').nth(3)).toHaveText('5.25')
    await expect(row.getByRole('cell').nth(4)).toHaveText('5.25')
  }
  await expect(page.locator('.hours-stats').getByText('10.50', { exact: false })).toBeVisible()
  await page.clock.fastForward(30_000)
  await expect.poll(() => state.reports.get(firstId)!.subsidyStandard).toBe('5.25')
  await page.reload()
  await page.getByRole('tab', { name: '高低温补贴', exact: true }).click()
  await expect(standard).toHaveValue('5.25')
  await standard.fill('-1')
  await expect(standard).toHaveAttribute('aria-invalid', 'true')
  const bubble = page.getByRole('tooltip').filter({ hasText: '补贴标准请输入' })
  await expect(bubble).toBeVisible()
  await expect(bubble).toHaveCSS('background-color', 'rgb(181, 77, 64)')
  await standard.fill('0')
  await expect(bubble).not.toBeVisible()
  await page.clock.fastForward(30_000)
  await expect.poll(() => state.reports.get(firstId)!.subsidyStandard).toBe('0')
  await expect(table.locator('tbody tr').first().getByRole('cell').nth(4)).toHaveText('0.00')
})

test('员工筛选仅显示姓名，跨分类同步且重置恢复全部', async ({ page }) => {
  const state = await setup(page, 1)
  const value = state.reports.get(firstId)!
  const other = { name: '员工甲', userId: 'other-user', department: '二店' }
  const third = { name: '员工乙', userId: 'third-user', department: '三店' }
  for (const person of [other, third]) {
    value.calculation.employees.push({ ...value.calculation.employees[0]!, employee: person, subsidyDates: ['2026-08-24'] })
    value.calculation.daily.push({ ...value.calculation.daily[0]!, employee: person })
  }
  await page.goto(`/work-hours/${firstId}`)
  const selector = page.getByRole('combobox', { name: '筛选员工', exact: true })
  const table = page.getByRole('table', { name: '工时汇总', exact: true })
  await expect(table.locator('tbody tr')).toHaveCount(3)
  await selector.focus()
  await selector.press('ArrowDown')
  await page.getByRole('option', { name: '员工甲', exact: true }).nth(0).click()
  await page.getByRole('option', { name: '员工甲', exact: true }).nth(1).click()
  await page.keyboard.press('Escape')
  await expect(table.locator('tbody tr')).toHaveCount(2)
  await expect(page.getByRole('table', { name: '每日计薪工时矩阵', exact: true })).toHaveCount(0)
  await selector.focus(); await selector.press('ArrowDown')
  await page.getByRole('option', { name: '员工甲', exact: true }).nth(0).click()
  await page.keyboard.press('Escape')
  await expect(table.locator('tbody tr')).toHaveCount(1)
  await expect(table).toContainText('二店')
  await expect(page.getByRole('table', { name: '每日计薪工时矩阵', exact: true })).toHaveCount(0)
  await page.getByRole('tab', { name: '高低温补贴', exact: true }).click()
  const subsidy = page.getByRole('table', { name: '高低温补贴', exact: true })
  await expect(subsidy.getByRole('row')).toHaveCount(2)
  await expect(subsidy).toContainText('二店')
  await subsidy.locator('.hours-subsidy-count').hover()
  await expect(page.getByRole('tooltip').filter({ hasText: '补贴日期：' })).toContainText('2026-08-24')
  await page.getByRole('button', { name: '重置筛选', exact: true }).click()
  await expect(subsidy.getByRole('row')).toHaveCount(4)
  await expect(page.getByPlaceholder('姓名、UserId 或部门')).toHaveCount(0)
  await page.getByRole('tab', { name: '工时汇总', exact: true }).click()
  await expect(table.locator('tbody tr')).toHaveCount(3)
  await expect(page.getByRole('table', { name: '每日计薪工时矩阵', exact: true })).toHaveCount(0)
})

test('工时工资使用十进制运算，零时薪有效且空白不计算', () => {
  expect(workHoursWage(4.5, '20.25')).toBe('91.13')
  expect(workHoursWage(0.5, '0.01')).toBe('0.01')
  expect(workHoursWage(4.5, '0')).toBe('0.00')
  expect(workHoursWage(4.5, '')).toBeNull()
  for (const rate of ['-1', '1.001', 'NaN', '1000001']) expect(normalizeHourlyRate(rate)).toBeNull()
  expect(normalizeHourlyRate('.5')).toBe('0.5')
  expect(sumWorkHours([0.1, 0.2])).toBe('0.3')
})

test('时薪自动保存且工资同步，离开前提交，刷新恢复，清空和零时薪均可保存', async ({ page }) => {
  await page.clock.install()
  const state = await setup(page, 1)
  await page.goto(`/work-hours/${firstId}`)
  const table = page.getByRole('table', { name: '工时汇总', exact: true })
  await expect(table.getByRole('columnheader')).toHaveText(['姓名', '部门', '计薪工时（小时）', '时薪 / 日薪（元）', '工资（元）', '夜宵工时（小时）', '三薪工时（小时）'])
  await expect(page.getByRole('button', { name: '保存时薪', exact: true })).toHaveCount(0)
  await expect(table.locator('tfoot')).toContainText('4.5')
  const rate = page.getByRole('textbox', { name: '员工甲时薪', exact: true })
  await rate.fill('20.25')
  await expect(table.locator('tbody tr').first().getByRole('cell').nth(4)).toHaveText('91.13')
  await expect(table.locator('tfoot').getByRole('cell', { name: /^总工资 / })).toHaveText('91.13')
  await page.getByRole('link', { name: '首页', exact: true }).click()
  await expect(page).toHaveURL('/')
  expect(state.reports.get(firstId)!.hourlyRates?.[0]?.rate).toBe('20.25')
  await page.goto(`/work-hours/${firstId}`)
  await expect(rate).toHaveValue('20.25')
  await rate.fill('0')
  await expect(table.locator('tbody tr').first().getByRole('cell').nth(4)).toHaveText('0.00')
  await page.clock.fastForward(30_000)
  await expect.poll(() => state.reports.get(firstId)!.hourlyRates?.[0]?.rate).toBe('0')
  await rate.fill('')
  await expect(table.locator('tbody tr').first().getByRole('cell').nth(4)).toHaveText('—')
  await page.clock.fastForward(30_000)
  await expect.poll(() => state.reports.get(firstId)!.hourlyRates).toEqual([])
  await expect(table.locator('tfoot').getByRole('cell', { name: /^总工资 / })).toHaveText('0.00')
})

test('总工时和总工资跨页汇总，并随部门和员工筛选更新', async ({ page }) => {
  const state = await setup(page, 1), value = state.reports.get(firstId)!
  const employees = Array.from({ length: 55 }, (_, i) => ({
    ...value.calculation.employees[0]!,
    employee: { name: `员工${i}`, userId: String(i), department: i < 52 ? '一店' : '二店' },
  }))
  employees[54]!.employee.department = ''
  value.calculation.employees = employees
  value.hourlyRates = value.calculation.employees.map(row => ({ employee: row.employee, rate: '10' }))
  await page.goto(`/work-hours/${firstId}`)
  const table = page.getByRole('table', { name: '工时汇总', exact: true })
  await expect(table.locator('tbody tr')).toHaveCount(50)
  await expect(table.locator('tfoot')).toContainText('247.5')
  await expect(table.locator('tfoot').getByRole('cell', { name: /^总工资 / })).toHaveText('2475.00')
  await expect(page.getByRole('button', { name: '展开每日计薪工时', exact: true })).toHaveCount(0)
  await expect(page.getByRole('table', { name: '每日计薪工时矩阵', exact: true })).toHaveCount(0)
  await page.getByRole('button', { name: '下一页', exact: true }).click()
  await expect(table.locator('tbody tr')).toHaveCount(5)
  const departmentFilter = page.getByRole('combobox', { name: '筛选部门', exact: true })
  await departmentFilter.focus()
  await departmentFilter.press('ArrowDown')
  await page.getByRole('option', { name: '二店', exact: true }).click()
  await page.keyboard.press('Escape')
  await expect(table.locator('tbody tr')).toHaveCount(2)
  await expect(table.locator('tfoot')).toContainText('9')
  await expect(table.locator('tfoot').getByRole('cell', { name: /^总工资 / })).toHaveText('90.00')

  const employeeFilter = page.getByRole('combobox', { name: '筛选员工', exact: true })
  await employeeFilter.focus()
  await employeeFilter.press('ArrowDown')
  await expect(page.getByRole('option')).toHaveText(['员工52', '员工53'])
  await page.getByRole('option', { name: '员工53', exact: true }).click()
  await page.keyboard.press('Escape')
  await expect(table.locator('tbody tr')).toHaveCount(1)
  await expect(table.locator('tfoot')).toContainText('4.5')
  await expect(table.locator('tfoot').getByRole('cell', { name: /^总工资 / })).toHaveText('45.00')

  await departmentFilter.focus()
  await departmentFilter.press('ArrowDown')
  await page.getByRole('option', { name: '未填写部门', exact: true }).click()
  await page.keyboard.press('Escape')
  await expect(table.locator('tbody tr')).toHaveCount(1)
  await expect(table.getByRole('cell', { name: '员工53', exact: true })).toBeVisible()

  await departmentFilter.focus()
  await departmentFilter.press('ArrowDown')
  await page.getByRole('option', { name: '二店', exact: true }).click()
  await page.keyboard.press('Escape')
  await expect(table.locator('tbody tr')).toHaveCount(1)
  await expect(table.getByRole('cell', { name: '员工54', exact: true })).toBeVisible()
  await employeeFilter.focus()
  await employeeFilter.press('ArrowDown')
  await expect(page.getByRole('option')).toHaveText(['员工54'])
  await page.keyboard.press('Escape')

  await page.getByRole('button', { name: '重置筛选', exact: true }).click()
  await expect(table.locator('tbody tr')).toHaveCount(50)
  await expect(table.locator('tfoot').getByRole('cell', { name: /^总工资 / })).toHaveText('2475.00')
})

test('无效时薪不自动保存，失败保留输入且可重试', async ({ page }) => {
  await page.clock.install()
  const state = await setup(page, 1)
  let failed = false
  await page.route('**/api/work-hours/*/hourly-rates', route => {
    if (failed) return route.fallback()
    failed = true
    return route.fulfill({ status: 503, json: { message: '时薪保存失败，请重试' } })
  })
  await page.goto(`/work-hours/${firstId}`)
  const rate = page.getByRole('textbox', { name: '员工甲时薪', exact: true })
  await rate.fill('-1')
  await page.clock.fastForward(30_000)
  expect(failed).toBe(false)
  await rate.fill('12.50')
  await page.clock.fastForward(30_000)
  await expect(page.getByRole('alert')).toContainText('时薪保存失败')
  await expect(rate).toHaveValue('12.50')
  await expect(rate).toBeEnabled()
  await page.getByRole('button', { name: '重试自动保存', exact: true }).click()
  await expect.poll(() => state.reports.get(firstId)!.hourlyRates?.[0]?.rate).toBe('12.5')
  await expect(page.getByRole('button', { name: '重试自动保存', exact: true })).toHaveCount(0)
})

test('保存期间继续输入时串行提交，旧响应不覆盖新输入', async ({ page }) => {
  await page.clock.install()
  const state = await setup(page, 1)
  let release = () => {}
  const gate = new Promise<void>(resolve => { release = resolve })
  const requests: { version: number; hourlyRates: { rate: string }[] }[] = []
  await page.route('**/api/work-hours/*/hourly-rates', async route => {
    requests.push(route.request().postDataJSON())
    if (requests.length === 1) await gate
    return route.fallback()
  })
  await page.goto(`/work-hours/${firstId}`)
  const rate = page.getByRole('textbox', { name: '员工甲时薪', exact: true })
  await rate.fill('1'); await rate.fill('10')
  await rate.press('Enter')
  await rate.blur()
  expect(requests).toHaveLength(0)
  await page.clock.fastForward(30_000)
  await expect.poll(() => requests.length).toBe(1)
  expect(requests[0]!.hourlyRates[0]!.rate).toBe('10')
  await expect(rate).toBeEnabled()
  await rate.fill('20')
  await page.clock.fastForward(30_000)
  expect(requests).toHaveLength(1)
  release()
  await expect.poll(() => page.evaluate(() => {
    const key = Object.keys(localStorage).find(value => value.startsWith('wallace-whocool:draft:'))
    return key ? JSON.parse(localStorage.getItem(key)!).version : undefined
  })).toBe(1)
  expect(requests).toHaveLength(1)
  await page.clock.fastForward(30_000)
  await expect.poll(() => state.reports.get(firstId)!.hourlyRates?.[0]?.rate).toBe('20')
  expect(requests.map(request => request.version)).toEqual([0, 1])
  await expect(rate).toHaveValue('20')
})

test('工时关闭页面时提交本机草稿，确认保存后清理草稿', async ({ page }) => {
  const state = await setup(page, 1)
  await page.goto(`/work-hours/${firstId}`)
  const token = page.waitForResponse('**/api/auth/csrf')
  const rate = page.getByRole('textbox', { name: '员工甲时薪', exact: true })
  await rate.fill('19.25')
  await token
  expect(state.reports.get(firstId)!.hourlyRates).toBeUndefined()
  await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pagehide')))
  await expect.poll(() => state.reports.get(firstId)!.hourlyRates?.[0]?.rate).toBe('19.25')
  await expect.poll(() => page.evaluate(() => Object.keys(localStorage).some(key => key.startsWith('wallace-whocool:draft:')))).toBe(false)
})

test('店长按每日4与8小时界限折算，填写日薪自动保存，取消后按时薪计算', async ({ page }) => {
  await page.clock.install()
  expect(managerWorkHoursPay([0, 3.99, 4, 7.99, 8, 12])).toEqual({ days: 3, hours: 24 })
  expect(sumWorkHoursWages(['91.13', '0.01', null, '0.00'])).toBe('91.14')
  const state = await setup(page, 1), value = state.reports.get(firstId)!
  value.calculation.daily = [3.99, 4, 7.99, 8, 12].map((rawHours, i) => ({ ...value.calculation.daily[0]!, date: `2026-08-${String(i + 1).padStart(2, '0')}`, rawHours }))
  value.hourlyRates = [{ employee, rate: '20' }]
  await page.goto(`/work-hours/${firstId}`)
  const table = page.getByRole('table', { name: '工时汇总', exact: true })
  const manager = page.getByRole('checkbox', { name: '员工甲店长', exact: true })
  await manager.check()
  await expect(table.locator('tbody tr').getByRole('cell').nth(2)).toHaveText('24')
  const dailyRate = page.getByRole('textbox', { name: '员工甲日薪', exact: true })
  await expect(dailyRate).toHaveValue('150')
  await expect(table.locator('tbody tr').getByRole('cell').nth(4)).toHaveText('450.00')
  await expect(table.locator('tfoot').getByRole('cell', { name: /^总工资 / })).toHaveText('450.00')
  await dailyRate.fill('180.5')
  await expect(table.locator('tbody tr').getByRole('cell').nth(4)).toHaveText('541.50')
  await page.clock.fastForward(30_000)
  await expect.poll(() => state.reports.get(firstId)!.hourlyRates?.[0]?.rate).toBe('180.5')
  await expect.poll(() => state.reports.get(firstId)!.hourlyRates?.[0]?.manager).toBe(true)
  await page.reload()
  await expect(manager).toBeChecked()
  await expect(dailyRate).toHaveValue('180.5')
  await expect(table.locator('tbody tr').getByRole('cell').nth(4)).toHaveText('541.50')
  await manager.uncheck()
  await expect(table.locator('tbody tr').getByRole('cell').nth(2)).toHaveText('4.5')
  await expect(page.getByRole('textbox', { name: '员工甲时薪', exact: true })).toHaveValue('180.5')
  await expect(table.locator('tbody tr').getByRole('cell').nth(4)).toHaveText('812.25')
  await page.clock.fastForward(30_000)
  await expect.poll(() => state.reports.get(firstId)!.hourlyRates?.[0]?.manager).toBe(false)
})

test('上传格式错误或服务器校验失败保留文件供重试，不创建工时', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/work-hours'); await page.getByRole('tab', { name: '工时计算', exact: true }).click()
  await page.getByLabel('考勤 Excel', { exact: true }).setInputFiles({ name: '旧考勤.xls', mimeType: 'application/vnd.ms-excel', buffer: Buffer.from('bad') })
  await expect(page.getByRole('alert')).toContainText('请上传普通 .xlsx 文件')
  await page.route('**/api/work-hours', route => route.request().method() === 'POST' ? route.fulfill({ status: 400, json: { message: '数据校验未通过：第 8 行：时间格式无效' } }) : route.fallback())
  await page.getByLabel('考勤 Excel', { exact: true }).setInputFiles(await workbook())
  await page.getByRole('button', { name: '计算并保存工时', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('第 8 行')
  await expect(page.getByRole('button', { name: '计算并保存工时', exact: true })).toBeEnabled()
  await expect(page.getByText(/已选择：八月考勤.xlsx/)).toBeVisible()
  expect(state.reports.size).toBe(0)
})

test('工时名称可保存、取消，版本冲突时保留输入', async ({ page }) => {
  const state = await setup(page, 1); await page.goto('/work-hours')
  await page.getByRole('button', { name: '重命名工时 八月工时 0', exact: true }).click()
  await page.getByRole('textbox', { name: '工时名称', exact: true }).fill(' ')
  await page.getByRole('button', { name: '保存名称', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('请输入 1–120')
  await page.getByRole('textbox', { name: '工时名称', exact: true }).fill('八月确认工时')
  await page.getByRole('textbox', { name: '工时名称', exact: true }).press('Enter')
  await expect(page.getByRole('button', { name: '重命名工时 八月确认工时', exact: true })).toBeVisible()
  expect(state.reports.get(firstId)!.record.version).toBe(1)
  await page.reload()
  await page.getByRole('button', { name: '重命名工时 八月确认工时', exact: true }).click()
  await page.getByRole('textbox', { name: '工时名称', exact: true }).fill('取消的名称')
  await page.getByRole('button', { name: '取消重命名', exact: true }).click()
  await expect(page.getByRole('button', { name: '重命名工时 八月确认工时', exact: true })).toBeVisible()
  await page.route('**/api/work-hours/*/name', route => route.fulfill({ status: 409, json: { message: '工时记录已在其他页面更新，请刷新后重试' } }))
  await page.getByRole('button', { name: '重命名工时 八月确认工时', exact: true }).click()
  await page.getByRole('textbox', { name: '工时名称', exact: true }).fill('冲突后保留')
  await page.getByRole('button', { name: '保存名称', exact: true }).click()
  await expect(page.getByRole('textbox', { name: '工时名称', exact: true })).toHaveValue('冲突后保留')
  await expect(page.getByRole('tabpanel', { name: '我的工时', exact: true }).getByRole('alert')).toContainText('其他页面更新')
})

test('删除需确认，末页删空返回上一页，版本冲突不会删除', async ({ page }) => {
  const state = await setup(page, 11); await page.goto('/work-hours')
  await page.getByRole('button', { name: '下一页' }).click()
  await page.getByRole('button', { name: '删除工时 八月工时 10', exact: true }).click()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  expect(state.reports.size).toBe(11)
  await page.getByRole('button', { name: '删除工时 八月工时 10', exact: true }).click()
  await page.getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByRole('table', { name: '我的工时', exact: true }).getByRole('row')).toHaveCount(11)
  expect(state.reports.size).toBe(10)
  const first = state.reports.get(firstId)!
  first.record.version++
  await page.getByRole('button', { name: '删除工时 八月工时 0', exact: true }).click()
  await page.getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByRole('tabpanel', { name: '我的工时', exact: true }).getByRole('alert')).toContainText('其他页面更新')
  expect(state.reports.size).toBe(10)
})

test('页码有效但结果为空时保留该页，不重复请求同一页', async ({ page }) => {
  await setup(page, 11)
  let requests = 0
  await page.route(url => url.pathname === '/api/work-hours' && url.searchParams.get('page') === '2', async route => {
    requests++
    if (requests > 1) return route.fallback()
    return route.fulfill({ json: { items: [], page: 2, total: 11, size: 10 } })
  })
  await page.goto('/work-hours')
  await page.getByRole('button', { name: '下一页' }).click()

  await expect(page.getByText('当前页没有工时记录。')).toBeVisible()
  expect(requests).toBe(1)
  await page.getByRole('button', { name: '上一页' }).click()
  await expect(page.getByRole('table', { name: '我的工时', exact: true }).getByRole('row')).toHaveCount(11)
})

test('手机三薪日期可在同一个日历中跨月多选', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 780 })
  await page.clock.setFixedTime(new Date('2026-11-25T04:00:00Z'))
  await setup(page)
  await page.goto('/work-hours')
  await page.getByRole('button', { name: '开始计算', exact: true }).click()
  await page.locator('label.el-checkbox').filter({ hasText: '三薪计算' }).click()
  const picker = await openCalendar(page, '三薪日期')
  await calendarDay(picker, '2026-11-24').click()
  await picker.getByRole('button', { name: '下个月', exact: true }).click()
  await calendarDay(picker, '2026-12-05').click()
  await expect(picker.getByRole('button', { name: '12 月', exact: true })).toBeVisible()
  await calendarDay(picker, '2026-12-12').click()
  const bounds = (await picker.boundingBox())!
  expect(bounds.x).toBeGreaterThanOrEqual(0)
  expect(bounds.x + bounds.width).toBeLessThanOrEqual(321)
  await picker.getByRole('button', { name: '完成', exact: true }).click()
  await expect(dateTrigger(page, '三薪日期')).toHaveText('已选 3 天')
})

test('工时独立页铺满宽度，手机记录和工时结果改用卡片', async ({ page }) => {
  await setup(page, 1)
  await page.setViewportSize({ width: 1920, height: 1000 })
  await page.goto('/work-hours')
  await expect(page.getByRole('table', { name: '我的工时', exact: true })).toBeVisible()
  expect((await page.locator('.workspace').boundingBox())!.width).toBe(1248)
  await page.goto(`/work-hours/${firstId}`)
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toBeVisible()
  const card = (await page.locator('.hours-detail').boundingBox())!
  const header = (await page.locator('.app-header').boundingBox())!
  const viewport = await page.evaluate(() => document.documentElement.clientWidth)
  expect(card.y - header.y - header.height).toBe(24)
  expect(card.x).toBe(24)
  expect(card.width).toBe(viewport - 48)
  await page.screenshot({ path: '../tmp/work-hours-full-width.png', fullPage: true, animations: 'disabled' })
  await expect(page.getByRole('link', { name: '← 我的工时', exact: true })).toHaveCount(0)
  await page.goBack()
  await expect(page.getByRole('table', { name: '我的工时', exact: true })).toBeVisible()
  expect((await page.locator('.workspace').boundingBox())!.width).toBe(1248)
  await page.setViewportSize({ width: 320, height: 780 })
  const records = page.getByRole('table', { name: '我的工时', exact: true })
  expect(await records.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await page.goto(`/work-hours/${firstId}`)
  const summary = page.getByRole('table', { name: '工时汇总', exact: true })
  await expect(summary).toBeVisible()
  const mobileCard = (await page.locator('.hours-detail').boundingBox())!
  const mobileHeader = (await page.locator('.app-header').boundingBox())!
  expect(mobileCard.y - mobileHeader.y - mobileHeader.height).toBe(20)
  expect(await summary.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await expect(summary.getByRole('textbox', { name: /时薪/ }).first()).toBeVisible()
  for (const label of ['总工时', '总工资']) {
    await expect(summary.getByRole('rowheader', { name: label, exact: true })).toHaveCSS('text-align', 'left')
  }
  await expect(summary.getByRole('cell', { name: /^总工资 / })).toHaveCSS('text-align', 'right')
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.screenshot({ path: '../tmp/work-hours-mobile.png', fullPage: true, animations: 'disabled' })
  await expect(page.getByRole('button', { name: '高级', exact: true })).toHaveCount(0)
  await page.getByRole('tab', { name: '高低温补贴', exact: true }).click()
  await page.getByRole('table', { name: '高低温补贴', exact: true }).locator('.hours-subsidy-count').first().click()
  await expect(page.getByRole('tooltip').filter({ hasText: '补贴日期：' })).toBeVisible()
})
