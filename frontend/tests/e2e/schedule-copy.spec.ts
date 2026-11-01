import { expect, test, type Page } from '@playwright/test'
import type { ScheduleSegment } from '../../src/types/schedule'
import { setup, summarize, planId, employeeId, otherId, dayId } from './helpers/schedule-fixture'

function period(startMinute = 1080, endMinute = 1200): ScheduleSegment {
  return { id: crypto.randomUUID(), startMinute, endMinute, breakMinutes: 15, label: '晚间补位', color: 'purple', note: '补位备注' }
}
async function fixture(page: Page) {
  const state = await setup(page), value = state.plans.get(planId)!
  value.content.cells = [{ employeeId, date: '2026-11-02', shiftIds: [dayId], segments: [period()], rest: false, note: '交接说明' }]
  summarize(value)
  return state
}
async function openCopy(page: Page) {
  await page.getByRole('button', { name: '复制当天排班 张晓', exact: true }).click()
  return page.getByRole('dialog', { name: '复制当天排班', exact: true })
}

test('可将当天全部时段复制给其他员工，备注保留且后续能独立修改', async ({ page }) => {
  const state = await fixture(page), original = structuredClone(state.plans.get(planId)!.content.cells[0]!)
  await page.goto('/schedules')
  const dialog = await openCopy(page)
  await expect(dialog.getByLabel('来源排班')).toContainText('2 段')
  await expect(dialog.getByLabel('来源排班')).toContainText('补位备注')
  await dialog.getByRole('checkbox', { name: '目标员工 李明 002', exact: true }).check()
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  const content = state.plans.get(planId)!.content
  expect(content.cells.find(cell => cell.employeeId === employeeId)).toEqual(original)
  const copied = content.cells.find(cell => cell.employeeId === otherId)!
  expect(copied.shiftIds).toEqual([])
  expect(copied.segments).toHaveLength(2)
  expect(copied.segments![1]!.note).toBe('补位备注')
  expect(copied.note).toBe('交接说明')
  await page.getByRole('button', { name: '编辑时段 李明 08:00–16:00', exact: true }).click()
  const editor = page.getByRole('dialog', { name: '编辑工作时段', exact: true })
  await editor.getByLabel('时段名称', { exact: true }).fill('独立调整')
  await editor.getByRole('button', { name: '保存时段', exact: true }).click()
  await expect(editor).toBeHidden()
  expect(state.plans.get(planId)!.content.cells.find(cell => cell.employeeId === employeeId)).toEqual(original)
  expect(state.plans.get(planId)!.content.shifts[0]!.name).toBe('早班')
})

test('可复制给本人多个日期，自动跳过来源日且每处时段 ID 独立', async ({ page }) => {
  const state = await fixture(page)
  await page.goto('/schedules')
  const dialog = await openCopy(page)
  await dialog.getByRole('button', { name: '仅本人', exact: true }).click()
  await expect(dialog.getByRole('button', { name: '复制并保存', exact: true })).toBeDisabled()
  await dialog.getByRole('checkbox', { name: '目标日期 2026-11-03', exact: true }).check()
  await dialog.getByRole('checkbox', { name: '目标日期 2026-11-05', exact: true }).check()
  await expect(dialog).toContainText('来源本人当天已自动跳过')
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  const cells = state.plans.get(planId)!.content.cells
  expect(cells).toHaveLength(3)
  const ids = cells.flatMap(cell => (cell.segments || []).map(segment => segment.id))
  expect(new Set(ids).size).toBe(5)
  await page.getByRole('button', { name: '后一天', exact: true }).click()
  await expect(page.getByRole('button', { name: '编辑时段 张晓 08:00–16:00', exact: true })).toBeAttached()
  await page.reload()
  const date = page.getByLabel('时间轴日期', { exact: true })
  await date.fill('2026-11-05'); await date.press('Tab')
  await expect(page.getByRole('button', { name: '编辑时段 张晓 18:00–20:00', exact: true })).toBeAttached()
})

test('一次复制给多位员工时，追加保留原有安排并提示休息转为工作', async ({ page }) => {
  const state = await fixture(page), value = state.plans.get(planId)!, thirdId = crypto.randomUUID()
  value.content.employees.push({ id: thirdId, name: '王佳', number: '003', position: '前台' })
  const early = { ...period(360, 420), breakMinutes: 0, label: '原有时段' }
  value.content.cells.push({ employeeId: otherId, date: '2026-11-02', shiftIds: [], segments: [early], rest: false, note: '原备注' },
    { employeeId: thirdId, date: '2026-11-02', shiftIds: [], segments: [], rest: true, note: '' })
  summarize(value)
  await page.goto('/schedules')
  const dialog = await openCopy(page)
  await dialog.getByRole('button', { name: '其他员工', exact: true }).click()
  await expect(dialog).toContainText('将保留 2 处已有安排')
  await expect(dialog).toContainText('1 处休息将改为工作')
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  const cells = state.plans.get(planId)!.content.cells
  expect(cells.find(cell => cell.employeeId === otherId)!.segments![0]).toEqual(early)
  expect(cells.find(cell => cell.employeeId === otherId)!.segments).toHaveLength(3)
  expect(cells.find(cell => cell.employeeId === otherId)!.note).toBe('原备注；交接说明')
  expect(cells.find(cell => cell.employeeId === thirdId)!.rest).toBe(false)
  expect(cells.find(cell => cell.employeeId === thirdId)!.segments).toHaveLength(2)
})

test('追加有冲突时不发送保存请求，选择替换后可完整替换目标当天', async ({ page }) => {
  const state = await fixture(page), value = state.plans.get(planId)!, old = period(600, 720)
  value.content.cells.push({ employeeId: otherId, date: '2026-11-02', shiftIds: [], segments: [old], rest: false, note: '旧安排' })
  summarize(value)
  await page.goto('/schedules')
  const dialog = await openCopy(page)
  await dialog.getByRole('checkbox', { name: '目标员工 李明 002', exact: true }).check()
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('时间重叠')
  expect(state.writes).toHaveLength(0)
  expect(state.plans.get(planId)!.content.cells[1]!.segments![0]).toEqual(old)
  await dialog.getByRole('radio', { name: '替换当天排班', exact: true }).check()
  await expect(dialog).toContainText('将替换 1 处已有安排')
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  expect(state.plans.get(planId)!.content.cells[1]!.segments).toHaveLength(2)
  expect(state.plans.get(planId)!.content.cells[1]!.segments!.some(segment => segment.id === old.id)).toBe(false)
  expect(state.writes).toHaveLength(1)
})

test('跨夜与相邻日期冲突时整批拒绝，不部分写入无冲突目标', async ({ page }) => {
  const state = await fixture(page), value = state.plans.get(planId)!
  value.content.cells = [{ employeeId, date: '2026-11-02', shiftIds: [], segments: [period(1320, 1980)], rest: false, note: '' },
    { employeeId: otherId, date: '2026-11-03', shiftIds: [], segments: [period(480, 600)], rest: false, note: '' }]
  summarize(value)
  await page.goto('/schedules')
  const dialog = await openCopy(page)
  await dialog.getByRole('checkbox', { name: '目标员工 李明 002', exact: true }).check()
  await dialog.getByRole('checkbox', { name: '目标日期 2026-11-04', exact: true }).check()
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('2026-11-03')
  expect(state.writes).toHaveLength(0)
  expect(state.plans.get(planId)!.content.cells).toHaveLength(2)
  await dialog.getByRole('checkbox', { name: '目标日期 2026-11-02', exact: true }).uncheck()
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  expect(state.plans.get(planId)!.content.cells.find(cell => cell.employeeId === otherId && cell.date === '2026-11-04')!.segments![0]!.endMinute).toBe(1980)
})

test('版本冲突保留复制选择，空排班不能复制，已发布来源可复制到新周期', async ({ page }) => {
  const state = await fixture(page)
  await page.route(`**/api/schedules/${planId}`, route => route.request().method() === 'PUT'
    ? route.fulfill({ status: 409, json: { message: '排班表已在其他页面更新，请刷新后重试' } }) : route.fallback())
  await page.goto('/schedules')
  await expect(page.getByRole('button', { name: '复制当天排班 李明', exact: true })).toBeDisabled()
  const dialog = await openCopy(page)
  await dialog.getByRole('checkbox', { name: '目标员工 李明 002', exact: true }).check()
  await dialog.getByRole('checkbox', { name: '目标日期 2026-11-04', exact: true }).check()
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('其他页面更新')
  await expect(dialog.getByRole('checkbox', { name: '目标员工 李明 002', exact: true })).toBeChecked()
  await expect(dialog.getByRole('checkbox', { name: '目标日期 2026-11-04', exact: true })).toBeChecked()
  await expect(dialog.getByRole('button', { name: '复制并保存', exact: true })).toBeEnabled()
  await dialog.getByRole('button', { name: '取消', exact: true }).click()
  expect(state.plans.get(planId)!.content.cells).toHaveLength(1)
  expect(state.writes).toHaveLength(0)
  state.plans.get(planId)!.record.status = 'PUBLISHED'
  await page.reload()
  await expect(page.getByRole('button', { name: '复制当天排班 张晓', exact: true })).toBeEnabled()
  const publishedCopy = await openCopy(page)
  await expect(publishedCopy.getByLabel('目标排班表', { exact: true })).toHaveValue('__new__')
  await expect(publishedCopy.getByLabel('目标周期开始日期', { exact: true })).toHaveValue('2026-11-09')
})

test('复制弹窗在桌面和手机均可操作，姓名列不因新增操作而溢出', async ({ page }) => {
  const state = await fixture(page)
  const errors: string[] = []; page.on('pageerror', error => errors.push(error.message))
  await page.setViewportSize({ width: 1600, height: 1100 }); await page.goto('/schedules')
  const dialog = await openCopy(page)
  await dialog.getByRole('checkbox', { name: '目标员工 李明 002', exact: true }).check()
  await dialog.getByRole('checkbox', { name: '目标日期 2026-11-04', exact: true }).check()
  await page.screenshot({ path: '../tmp/schedule-copy-day-desktop.png', fullPage: true, animations: 'disabled' })
  await page.setViewportSize({ width: 390, height: 844 })
  expect((await dialog.locator('.el-dialog').boundingBox())!.width).toBeLessThanOrEqual(358)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.screenshot({ path: '../tmp/schedule-copy-day-mobile.png', fullPage: true, animations: 'disabled' })
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  expect(state.plans.get(planId)!.content.cells).toHaveLength(3)
  expect(errors).toEqual([])
})
