import { expect, test, type Page } from '@playwright/test'
import ExcelJS from 'exceljs'
import type { WorkHoursDetail } from '../../src/types/work-hours'

const firstId = '11111111-1111-4111-8111-111111111111'
const employee = { name: '员工甲', userId: '0001234567890123456789', department: '一店' }
const user = { id: 1, username: 'member', email: 'member@example.com', displayName: '测试用户', enabled: true, createdAt: '2026-10-01T00:00:00Z', roles: ['USER'], permissions: [] }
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
async function setup(page: Page, count = 0) {
  const reports = new Map<string, WorkHoursDetail>()
  const uploads: Buffer[] = []
  for (let n = 0; n < count; n++) {
    const id = n === 0 ? firstId : `${String(n).padStart(8, '0')}-1111-4111-8111-111111111111`
    const value = report(id); value.record.name = `八月工时 ${n}`; reports.set(id, value)
  }
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname, method = request.method()
    if (path === '/api/auth/me') return route.fulfill({ json: user })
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

test('概览和主导航可进入工时，上传计算后自动保存并可刷新重新打开', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/')
  await page.getByRole('navigation').getByRole('link', { name: '工时', exact: true }).click()
  await expect(page.getByRole('heading', { name: '还没有工时记录' })).toBeVisible()
  await page.getByRole('button', { name: '开始计算', exact: true }).click()
  await expect(page.getByRole('button', { name: '计算并保存工时', exact: true })).toBeDisabled()
  await page.getByLabel('考勤 Excel', { exact: true }).setInputFiles(await workbook())
  await page.locator('label.el-checkbox').filter({ hasText: '三薪计算' }).click()
  await expect(page.getByRole('checkbox', { name: '三薪计算' })).toBeChecked()
  await page.getByRole('button', { name: '计算并保存工时', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('至少选择一个三薪日期')
  await page.getByPlaceholder('选择日期，可跨月多选').click()
  await page.locator('.el-picker-panel').getByText('24', { exact: true }).click()
  await page.getByRole('heading', { name: '工时计算', exact: true }).click()
  await expect(page.locator('.el-picker-panel')).toBeHidden()
  await expect(page.getByRole('tabpanel', { name: '工时计算', exact: true }).getByRole('alert')).toHaveCount(0)
  await page.screenshot({ path: '../tmp/work-hours-upload.png', fullPage: true, animations: 'disabled' })
  await page.getByRole('button', { name: '计算并保存工时', exact: true }).click()
  await expect(page).toHaveURL(`/work-hours/${firstId}`)
  await expect(page.getByRole('navigation', { name: '主导航' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '账号菜单' })).toBeVisible()
  await expect(page.getByText('已保存', { exact: true })).toBeVisible()
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toContainText(employee.userId)
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toContainText('4.5')
  await page.screenshot({ path: '../tmp/work-hours-result.png', fullPage: true, animations: 'disabled' })
  expect(state.uploads).toHaveLength(1)
  expect(state.uploads[0]!.toString()).toContain('name="tripleDates"')
  expect(state.uploads[0]!.toString()).toMatch(/name="tripleDates"\r\n\r\n\d{4}-\d{2}-24/)
  await page.reload()
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toContainText('员工甲')
  await page.getByRole('link', { name: '← 我的工时' }).click()
  await expect(page.getByRole('table', { name: '我的工时', exact: true })).toContainText('八月考勤 工时')
  await expect(page.getByRole('navigation', { name: '主导航' })).toBeVisible()
  await expect(page.getByRole('link', { name: '打开工时 八月考勤 工时' })).toHaveAttribute('target', '_blank')
})

test('按分类显示补贴、跨夜、三薪、配对、异常和原始记录，并支持员工筛选', async ({ page }) => {
  await setup(page, 1); await page.goto(`/work-hours/${firstId}`)
  await page.getByRole('tab', { name: '高低温补贴', exact: true }).click()
  await expect(page.getByRole('table', { name: '高低温补贴', exact: true })).toContainText('2026-08-23')
  for (const tab of ['夜宵工时', '三薪工时']) {
    await page.getByRole('tab', { name: tab, exact: true }).click()
    await expect(page.getByRole('table', { name: tab, exact: true })).toContainText('2026-08-24 00:00:00')
    await expect(page.getByRole('table', { name: tab, exact: true })).toContainText('2.5')
    await expect(page.getByRole('table', { name: '每日计薪工时矩阵', exact: true })).toBeVisible()
  }
  await page.getByRole('tab', { name: '配对明细', exact: true }).click()
  await expect(page.getByRole('table', { name: '配对明细', exact: true })).toContainText('4.75')
  await page.getByRole('tab', { name: '异常打卡（1）', exact: true }).click()
  await expect(page.getByRole('table', { name: '异常打卡（1）', exact: true })).toContainText('2026-08-24 04:00:00')
  await page.getByRole('tab', { name: '原始记录', exact: true }).click()
  await expect(page.getByRole('table', { name: '原始记录', exact: true }).getByRole('row')).toHaveCount(4)
  await page.getByPlaceholder('姓名、UserId 或部门').fill('不存在')
  await expect(page.getByText('没有匹配的记录。', { exact: true })).toBeVisible()
  await page.getByPlaceholder('姓名、UserId 或部门').fill('0001234567890123456789')
  await expect(page.getByRole('table', { name: '原始记录', exact: true }).getByRole('row')).toHaveCount(4)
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

test('工时独立页铺满宽度，列表保留留白，手机表格内部滚动', async ({ page }) => {
  await setup(page, 1)
  await page.setViewportSize({ width: 1920, height: 1000 })
  await page.goto('/work-hours')
  await expect(page.getByRole('table', { name: '我的工时', exact: true })).toBeVisible()
  expect((await page.locator('.workspace').boundingBox())!.width).toBe(1248)
  await page.goto(`/work-hours/${firstId}`)
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toBeVisible()
  const card = (await page.locator('.hours-detail').boundingBox())!
  const viewport = await page.evaluate(() => document.documentElement.clientWidth)
  expect(card.x).toBe(24)
  expect(card.width).toBe(viewport - 48)
  await page.screenshot({ path: '../tmp/work-hours-full-width.png', fullPage: true, animations: 'disabled' })
  await page.getByRole('link', { name: '← 我的工时', exact: true }).click()
  await expect(page.getByRole('table', { name: '我的工时', exact: true })).toBeVisible()
  expect((await page.locator('.workspace').boundingBox())!.width).toBe(1248)
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto(`/work-hours/${firstId}`)
  await expect(page.getByRole('table', { name: '工时汇总', exact: true })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.screenshot({ path: '../tmp/work-hours-mobile.png', fullPage: true, animations: 'disabled' })
  await page.getByRole('tab', { name: '每日工时', exact: true }).click()
  const table = page.getByRole('table', { name: '每日工时', exact: true })
  await expect(table).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
})
