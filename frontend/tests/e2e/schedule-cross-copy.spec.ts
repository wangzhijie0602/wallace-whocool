import { calendarDay, dateTrigger, expectCalendarDaySelected, openCalendar, setCalendarDaySelected } from './helpers/calendar-date-picker'
import { expect, test, type Locator, type Page } from '@playwright/test'
import type { ScheduleSegment } from '../../src/types/schedule'
import { setup, plan, summarize, planId, employeeId, dayId } from './helpers/schedule-fixture'

const nextId = '77777777-7777-4777-8777-777777777777'
function period(startMinute = 1080, endMinute = 1200): ScheduleSegment {
  return { id: crypto.randomUUID(), startMinute, endMinute, breakMinutes: 15, label: '晚间补位', color: 'purple', note: '跨周备注' }
}
async function fixture(page: Page) {
  const state = await setup(page), source = state.plans.get(planId)!, next = plan()
  source.content.cells = [{ employeeId, date: '2026-11-02', shiftIds: [dayId], segments: [period()], rest: false, note: '来源交接说明' }]
  summarize(source)
  Object.assign(next.record, { id: nextId, name: '下周排班', startDate: '2026-11-09', endDate: '2026-11-15' })
  next.content = { employees: source.content.employees.map(employee => ({ ...employee, id: crypto.randomUUID() })), shifts: [], cells: [], note: '目标周期说明' }
  summarize(next); state.plans.set(nextId, next)
  return { ...state, source, next }
}
async function openCopy(page: Page) {
  await page.getByRole('button', { name: '复制当天排班 张晓', exact: true }).click()
  return page.getByRole('dialog', { name: '复制当天排班', exact: true })
}
async function openSource(page: Page) { await page.goto(`/schedules?plan=${planId}`) }
function targetPicker(dialog: Locator) { return dialog.getByRole('combobox', { name: '目标排班表' }) }
async function chooseTarget(page: Page, dialog: Locator, target: RegExp) {
  await dialog.locator('.target-label .el-select__wrapper').click()
  await page.getByRole('option', { name: target }).click()
}

test('复制到已有下周排班，按工号匹配独立员工并打开所选日期，来源不变', async ({ page }) => {
  const state = await fixture(page), original = structuredClone(state.source)
  await openSource(page)
  const dialog = await openCopy(page)
  await chooseTarget(page, dialog, /^下周排班/)
  await expect(dialog.getByRole('checkbox', { name: '目标员工 张晓 001', exact: true })).toBeChecked()
  await setCalendarDaySelected(page, '目标日期', '2026-11-09', false)
  await setCalendarDaySelected(page, '目标日期', '2026-11-11', true)
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page).toHaveURL(new RegExp(`plan=${nextId}`))
  await expect(dateTrigger(page, '时间轴日期')).toHaveText('2026-11-11')
  await expect(page.getByRole('button', { name: '编辑时段 张晓 08:00–16:00', exact: true })).toBeAttached()
  expect(state.plans.get(planId)).toEqual(original)
  const target = state.plans.get(nextId)!
  expect(target.content.shifts).toEqual([])
  expect(target.content.cells[0]!.employeeId).toBe(target.content.employees[0]!.id)
  expect(target.content.cells[0]!.employeeId).not.toBe(employeeId)
  expect(target.content.cells[0]!.segments).toHaveLength(2)
  expect(target.content.cells[0]!.segments![1]!.note).toBe('跨周备注')
  expect(target.record.version).toBe(1)
})

test('直接新建下个周期，只创建所选日的时段并沿用员工名单', async ({ page }) => {
  const state = await fixture(page), original = structuredClone(state.source)
  await openSource(page)
  const dialog = await openCopy(page)
  await chooseTarget(page, dialog, /新建下个周期/)
  await expect(dateTrigger(dialog, '目标周期开始日期')).toHaveText('2026-11-09')
  await expect(dateTrigger(dialog, '目标周期结束日期')).toHaveText('2026-11-15')
  await dialog.getByLabel('目标排班名称', { exact: true }).fill('下周补位安排')
  await setCalendarDaySelected(page, '目标日期', '2026-11-09', false)
  await setCalendarDaySelected(page, '目标日期', '2026-11-12', true)
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(page.getByRole('heading', { name: '下周补位安排', exact: true })).toBeVisible()
  await expect(dateTrigger(page, '时间轴日期')).toHaveText('2026-11-12')
  const added = [...state.plans.values()].find(plan => plan.record.name === '下周补位安排')!
  expect(added.content.employees).toEqual(original.content.employees)
  expect(added.content.cells).toHaveLength(1)
  expect(added.content.cells[0]!.date).toBe('2026-11-12')
  expect(added.record.status).toBe('DRAFT')
  expect(state.plans.get(planId)).toEqual(original)
})

test('目标没有对应员工时可一并加入员工，取消或失败不会留下员工', async ({ page }) => {
  const state = await fixture(page)
  state.next.content.employees = [state.next.content.employees[1]!]; summarize(state.next)
  await openSource(page)
  let dialog = await openCopy(page)
  await chooseTarget(page, dialog, /^下周排班/)
  await expect(dialog.getByRole('button', { name: '仅本人', exact: true })).toBeDisabled()
  await dialog.getByRole('checkbox', { name: '把来源员工加入目标排班表', exact: true }).check()
  await dialog.getByRole('button', { name: '取消', exact: true }).click()
  expect(state.plans.get(nextId)!.content.employees).toHaveLength(1)
  dialog = await openCopy(page)
  await chooseTarget(page, dialog, /^下周排班/)
  await dialog.getByRole('checkbox', { name: '把来源员工加入目标排班表', exact: true }).check()
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  const target = state.plans.get(nextId)!
  expect(target.content.employees).toHaveLength(2)
  const added = target.content.employees.find(employee => employee.number === '001')!
  expect(added.id).not.toBe(employeeId)
  expect(target.content.cells[0]!.employeeId).toBe(added.id)
  expect(state.plans.get(planId)!.content.employees).toHaveLength(2)
})

test('姓名相同但没有相同工号或编号时要求手动选择，避免选错员工', async ({ page }) => {
  const state = await fixture(page)
  state.source.content.employees[0]!.number = ''
  state.next.content.employees[0]!.number = ''
  await openSource(page)
  const dialog = await openCopy(page)
  await chooseTarget(page, dialog, /^下周排班/)
  await expect(dialog.getByRole('button', { name: '仅本人', exact: true })).toBeDisabled()
  await expect(dialog.getByRole('checkbox', { name: '目标员工 张晓', exact: true })).not.toBeChecked()
  await dialog.getByRole('checkbox', { name: '目标员工 张晓', exact: true }).check()
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  expect(state.plans.get(nextId)!.content.cells[0]!.employeeId).toBe(state.next.content.employees[0]!.id)
})

test('跨周期追加有冲突时整批拒绝，替换仅修改目标周期', async ({ page }) => {
  const state = await fixture(page), original = structuredClone(state.source)
  state.next.content.cells.push({ employeeId: state.next.content.employees[0]!.id, date: '2026-11-09', shiftIds: [], segments: [period(600, 720)], rest: false, note: '' })
  summarize(state.next)
  await openSource(page)
  const dialog = await openCopy(page)
  await chooseTarget(page, dialog, /^下周排班/)
  await setCalendarDaySelected(page, '目标日期', '2026-11-11', true)
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('时间重叠')
  expect(state.writes).toHaveLength(0)
  expect(state.plans.get(nextId)!.content.cells).toHaveLength(1)
  await dialog.getByRole('radio', { name: '替换当天排班', exact: true }).check()
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  expect(state.plans.get(nextId)!.content.cells).toHaveLength(2)
  expect(state.plans.get(planId)).toEqual(original)
})

test('目标版本冲突保留目标表、员工和日期，不覆盖其他页面的新内容', async ({ page }) => {
  const state = await fixture(page)
  await openSource(page)
  const dialog = await openCopy(page)
  await chooseTarget(page, dialog, /^下周排班/)
  await expect(dialog.getByRole('checkbox', { name: '目标员工 张晓 001', exact: true })).toBeChecked()
  state.next.record.version++
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('其他页面更新')
  await expect(dialog.locator('.target-label')).toContainText('下周排班')
  await expect(dialog.getByRole('checkbox', { name: '目标员工 张晓 001', exact: true })).toBeChecked()
  await expectCalendarDaySelected(page, '目标日期', '2026-11-09')
  expect(state.plans.get(nextId)!.content.cells).toHaveLength(0)
  expect(state.plans.get(planId)!.record.version).toBe(0)
})

test('新建周期失败或取消不留下空排班，修正后可重试', async ({ page }) => {
  const state = await fixture(page)
  await openSource(page)
  let dialog = await openCopy(page)
  await chooseTarget(page, dialog, /新建下个周期/)
  await dialog.getByRole('button', { name: '取消', exact: true }).click()
  expect(state.plans.size).toBe(2)
  await page.route('**/api/schedules', route => route.request().method() === 'POST'
    ? route.fulfill({ status: 503, json: { message: '目标排班暂时无法创建' } }) : route.fallback())
  dialog = await openCopy(page)
  await chooseTarget(page, dialog, /新建下个周期/)
  await dialog.getByLabel('目标排班名称', { exact: true }).fill('失败后保留的排班名称')
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('无法创建')
  await expect(dialog.getByLabel('目标排班名称', { exact: true })).toHaveValue('失败后保留的排班名称')
  expect(state.plans.size).toBe(2)
  await page.unroute('**/api/schedules')
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(page.getByRole('heading', { name: '失败后保留的排班名称', exact: true })).toBeVisible()
  expect(state.plans.size).toBe(3)
})

test('已发布来源可复制，目标已发布时阻止修改且不会自动撤回', async ({ page }) => {
  const state = await fixture(page)
  state.source.record.status = 'PUBLISHED'
  await page.route(`**/api/schedules/${nextId}`, route => route.request().method() === 'GET'
    ? route.fulfill({ json: { ...state.next, record: { ...state.next.record, status: 'PUBLISHED' } } }) : route.fallback())
  await openSource(page)
  const dialog = await openCopy(page)
  await expect(dialog.locator('.target-label')).toContainText('新建下个周期')
  await chooseTarget(page, dialog, /^下周排班/)
  await expect(dialog.getByRole('alert')).toContainText('目标排班已发布')
  await expect(dialog.getByRole('button', { name: '复制并保存', exact: true })).toBeDisabled()
  expect(state.writes).toHaveLength(0)
  await chooseTarget(page, dialog, /新建下个周期/)
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  expect(state.plans.get(planId)!.record.status).toBe('PUBLISHED')
  expect(state.plans.get(planId)!.record.version).toBe(0)
})

for (const width of [1099, 390]) test(`${width}px 可滚动加载排班后续页，切换目标后丢弃迟到的旧读取结果`, async ({ page }) => {
  await page.setViewportSize({ width, height: 901 })
  const state = await fixture(page)
  for (let index = 0; index < 9; index++) {
    const extra = plan(); extra.record.id = crypto.randomUUID(); extra.record.name = `其他排班 ${index}`
    state.plans.set(extra.record.id, extra)
  }
  let release!: () => void, delivered!: () => void
  const gate = new Promise<void>(resolve => { release = resolve }), completed = new Promise<void>(resolve => { delivered = resolve })
  await page.route(`**/api/schedules/${nextId}`, async route => {
    await gate
    try { await route.fulfill({ json: state.next }) } catch { /* 切换目标时浏览器会取消旧读取。 */ }
    delivered()
  })
  await openSource(page)
  const dialog = await openCopy(page)
  await dialog.locator('.target-label .el-select__wrapper').click()
  await expect(page.getByText('向下滚动加载下一页', { exact: true })).toBeVisible()
  const scroll = page.locator('.el-select-dropdown__wrap:visible')
  if (width === 1099) {
    await targetPicker(dialog).press('PageDown')
    await expect(page.getByRole('option', { name: /^下周排班/ })).toHaveCount(0)
    await targetPicker(dialog).press('PageDown')
  } else {
    await scroll.evaluate(element => {
      element.scrollTop = element.scrollHeight
      for (const [type, clientY] of [['touchstart', 500], ['touchmove', 400]] as const) {
        element.dispatchEvent(new TouchEvent(type, { touches: [new Touch({ identifier: 1, target: element, clientY })] }))
      }
    })
  }
  await expect(page.getByRole('option', { name: /^下周排班/ })).toBeVisible()
  await page.getByRole('option', { name: /^下周排班/ }).click()
  await expect(dialog.getByText('正在读取目标员工和排班…')).toBeVisible()
  await chooseTarget(page, dialog, /^当前：/)
  release(); await completed
  await expect(dialog.locator('.target-label')).toContainText('当前：')
  const datePicker = await openCalendar(page, '目标日期', dialog)
  await expect(calendarDay(datePicker, '2026-11-02')).toBeVisible()
  await expect(calendarDay(datePicker, '2026-11-09')).toHaveClass(/disabled/)
  await datePicker.getByRole('button', { name: '完成', exact: true }).click()
})

test('跨周期弹窗在手机可选择新周期并保存，输入框保持可读宽度', async ({ page }) => {
  const state = await fixture(page)
  const errors: string[] = []; page.on('pageerror', error => errors.push(error.message))
  await page.setViewportSize({ width: 1600, height: 1100 }); await openSource(page)
  const dialog = await openCopy(page)
  await chooseTarget(page, dialog, /新建下个周期/)
  await expect(dialog.getByRole('button', { name: '复制并保存', exact: true })).toBeInViewport()
  await page.screenshot({ path: '../tmp/schedule-cross-copy-desktop.png', fullPage: true, animations: 'disabled' })
  await page.setViewportSize({ width: 390, height: 844 })
  expect((await dialog.locator('.el-dialog').boundingBox())!.width).toBeLessThanOrEqual(358)
  expect((await dialog.getByLabel('目标排班名称', { exact: true }).boundingBox())!.width).toBeGreaterThan(200)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await expect(dialog.getByRole('button', { name: '复制并保存', exact: true })).toBeInViewport()
  await page.screenshot({ path: '../tmp/schedule-cross-copy-mobile.png', fullPage: true, animations: 'disabled' })
  await dialog.getByRole('button', { name: '复制并保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  expect(state.plans.size).toBe(3)
  expect(errors).toEqual([])
})
