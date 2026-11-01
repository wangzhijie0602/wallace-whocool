import { expect, test, type Locator, type Page } from '@playwright/test'
import type { ScheduleSegment } from '../../src/types/schedule'
import { setup, summarize, planId, employeeId, otherId, dayId } from './helpers/schedule-fixture'

function period(id = crypto.randomUUID(), startMinute = 480, endMinute = 720): ScheduleSegment {
  return { id, startMinute, endMinute, breakMinutes: 0, label: '工作', color: 'green', note: '' }
}
async function fitRange(page: Page, from: number, to: number, employee = '张晓') {
  const track = page.getByLabel(`${employee}的时间轴`, { exact: true })
  await track.scrollIntoViewIfNeeded()
  await page.getByLabel('员工排班时间轴', { exact: true }).evaluate((container, { from, to }) => {
    const axis = container.querySelector<HTMLElement>('.timeline-track')!
    const total = (container.querySelectorAll('.time-tick').length - 1) * 60
    const nameWidth = container.querySelector<HTMLElement>('.timeline-name')!.offsetWidth
    const visible = container.clientWidth - nameWidth
    const span = (to - from) / total * axis.offsetWidth
    container.scrollLeft = from / total * axis.offsetWidth - Math.max(35, (visible - span) / 2)
  }, { from, to })
  return track
}
async function point(page: Page, minute: number, employee = '张晓') {
  const track = page.getByLabel(`${employee}的时间轴`, { exact: true })
  const bounds = (await track.boundingBox())!
  const total = (await page.locator('.time-tick').count() - 1) * 60
  return { x: bounds.x + minute / total * bounds.width, y: bounds.y + bounds.height / 2 }
}
async function draw(page: Page, from: number, to: number, employee = '张晓') {
  await fitRange(page, Math.min(from, to), Math.max(from, to), employee)
  const start = await point(page, from, employee), end = await point(page, to, employee)
  await page.mouse.move(start.x, start.y); await page.mouse.down()
  await page.mouse.move(end.x, end.y, { steps: 12 }); await page.mouse.up()
}
async function dragTo(page: Page, handle: Locator, minute: number, employee = '张晓') {
  const bounds = (await handle.boundingBox())!, target = await point(page, minute, employee)
  await page.mouse.move(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2); await page.mouse.down()
  await page.mouse.move(target.x, target.y, { steps: 12 }); await page.mouse.up()
}

test('默认时间轴的姓名固定右侧，可拖出多个时段并在刷新后恢复', async ({ page }) => {
  const state = await setup(page)
  await page.setViewportSize({ width: 1600, height: 1100 }); await page.goto('/schedules')
  await expect(page.getByRole('button', { name: '时间轴', exact: true })).toHaveAttribute('aria-pressed', 'true')
  await draw(page, 480, 720)
  await expect(page.getByRole('button', { name: '编辑时段 张晓 08:00–12:00', exact: true })).toBeVisible()
  await draw(page, 840, 1080)
  await expect.poll(() => state.plans.get(planId)!.content.cells[0]?.segments?.length).toBe(2)
  expect(state.plans.get(planId)!.record.plannedMinutes).toBe(480)
  await page.reload()
  await expect(page.getByRole('button', { name: '编辑时段 张晓 14:00–18:00', exact: true })).toBeAttached()
  const container = page.getByLabel('员工排班时间轴', { exact: true })
  const name = page.locator(`[data-timeline-employee="${employeeId}"] .timeline-name`)
  const outer = (await container.boundingBox())!, pinned = (await name.boundingBox())!
  expect(Math.abs(pinned.x + pinned.width - outer.x - outer.width)).toBeLessThanOrEqual(2)
  await page.getByRole('button', { name: '周排班', exact: true }).click()
  await expect(page.getByRole('table', { name: '员工排班表', exact: true })).toContainText('08:00–12:00')
})

test('时段可移动、拉长缩短，并拖到另一位员工的行', async ({ page }) => {
  const state = await setup(page), first = period(), second = period(crypto.randomUUID(), 900, 1080)
  state.plans.get(planId)!.content.cells.push({ employeeId, date: '2026-11-02', shiftIds: [], rest: false, note: '', segments: [first, second] })
  summarize(state.plans.get(planId)!)
  await page.setViewportSize({ width: 1600, height: 1100 }); await page.goto('/schedules')
  await fitRange(page, 480, 840)
  await dragTo(page, page.getByRole('button', { name: '编辑时段 张晓 08:00–12:00', exact: true }), 660)
  await expect(page.getByRole('button', { name: '编辑时段 张晓 09:00–13:00', exact: true })).toBeAttached()
  await dragTo(page, page.getByRole('button', { name: '调整结束时间 张晓 13:00', exact: true }), 810)
  await expect(page.getByRole('button', { name: '编辑时段 张晓 09:00–13:30', exact: true })).toBeAttached()
  await dragTo(page, page.getByRole('button', { name: '调整开始时间 张晓 09:00', exact: true }), 510)
  await expect(page.getByRole('button', { name: '编辑时段 张晓 08:30–13:30', exact: true })).toBeAttached()
  await dragTo(page, page.getByRole('button', { name: '编辑时段 张晓 08:30–13:30', exact: true }), 660, '李明')
  await expect(page.getByRole('button', { name: '编辑时段 李明 08:30–13:30', exact: true })).toBeAttached()
  const content = state.plans.get(planId)!.content
  expect(content.cells.find(cell => cell.employeeId === employeeId)!.segments).toHaveLength(1)
  expect(content.cells.find(cell => cell.employeeId === otherId)!.segments![0]!.id).toBe(first.id)
})

test('重叠拖动会回退，Esc 取消手势不发送保存请求', async ({ page }) => {
  const state = await setup(page)
  state.plans.get(planId)!.content.cells.push({ employeeId, date: '2026-11-02', shiftIds: [], rest: false, note: '', segments: [period(), period(crypto.randomUUID(), 840, 1080)] })
  summarize(state.plans.get(planId)!)
  await page.setViewportSize({ width: 1600, height: 1100 }); await page.goto('/schedules')
  await draw(page, 420, 600)
  await expect(page.getByRole('alert')).toContainText('时间重叠')
  expect(state.writes).toHaveLength(0)
  await fitRange(page, 600, 960)
  await dragTo(page, page.getByRole('button', { name: '调整结束时间 张晓 12:00', exact: true }), 900)
  await expect(page.getByRole('button', { name: '编辑时段 张晓 08:00–12:00', exact: true })).toBeAttached()
  expect(state.writes).toHaveLength(0)
  await fitRange(page, 960, 1080, '李明')
  const start = await point(page, 960, '李明'), end = await point(page, 1080, '李明')
  await page.mouse.move(start.x, start.y); await page.mouse.down(); await page.mouse.move(end.x, end.y, { steps: 8 })
  await page.keyboard.press('Escape'); await page.mouse.up()
  await expect(page.locator('.preview-segment')).toHaveCount(0)
  expect(state.writes).toHaveLength(0)
})

test('15 分钟的短时段也可以从中间拖动移动', async ({ page }) => {
  const state = await setup(page)
  state.plans.get(planId)!.content.cells.push({ employeeId, date: '2026-11-02', shiftIds: [], rest: false, note: '', segments: [period(crypto.randomUUID(), 540, 555)] })
  summarize(state.plans.get(planId)!)
  await page.setViewportSize({ width: 1600, height: 1100 }); await page.goto('/schedules')
  await fitRange(page, 540, 660)
  await dragTo(page, page.getByRole('button', { name: '编辑时段 张晓 09:00–09:15', exact: true }), 607.5)
  await expect(page.getByRole('button', { name: '编辑时段 张晓 10:00–10:15', exact: true })).toBeAttached()
  expect(state.plans.get(planId)!.record.plannedMinutes).toBe(15)
})

test('旧班次拖动后只改变这一条安排，不修改模板或其他员工', async ({ page }) => {
  const state = await setup(page)
  state.plans.get(planId)!.content.cells.push(...[employeeId, otherId].map(employeeId => ({ employeeId, date: '2026-11-02', shiftIds: [dayId], rest: false, note: '旧安排' })))
  summarize(state.plans.get(planId)!)
  await page.setViewportSize({ width: 1600, height: 1100 }); await page.goto('/schedules')
  await fitRange(page, 600, 840)
  await dragTo(page, page.getByRole('button', { name: '编辑时段 张晓 08:00–16:00', exact: true }), 780)
  await expect(page.getByRole('button', { name: '编辑时段 张晓 09:00–17:00', exact: true })).toBeAttached()
  const content = state.plans.get(planId)!.content
  expect(content.shifts[0]!.startTime).toBe('08:00')
  expect(content.cells.find(cell => cell.employeeId === otherId)!.shiftIds).toEqual([dayId])
  expect(content.cells.find(cell => cell.employeeId === employeeId)!.shiftIds).toEqual([])
  expect(content.cells.find(cell => cell.employeeId === employeeId)!.segments![0]!.breakMinutes).toBe(60)
})

test('精确编辑支持跨夜、休息与备注，次日显示跨夜延续，删除只移除当前时段', async ({ page }) => {
  const state = await setup(page)
  await page.goto('/schedules')
  await page.getByRole('button', { name: '为张晓添加时段', exact: true }).click()
  const editor = page.getByRole('dialog', { name: '添加工作时段', exact: true })
  await editor.getByLabel('时段名称', { exact: true }).fill('夜间收尾')
  await editor.getByLabel('时段开始时间', { exact: true }).fill('22:30')
  await editor.getByLabel('时段结束时间', { exact: true }).fill('02:15')
  await editor.getByRole('checkbox', { name: '次日下班', exact: true }).check()
  await editor.getByLabel('时段休息分钟', { exact: true }).fill('15')
  await editor.getByLabel('时段备注', { exact: true }).fill('盘点交接')
  await editor.getByRole('button', { name: '保存时段', exact: true }).click()
  await expect(editor).toBeHidden()
  expect(state.plans.get(planId)!.record.plannedMinutes).toBe(210)
  await expect(page.getByRole('checkbox', { name: '显示次日', exact: true })).toBeChecked()
  await page.getByRole('button', { name: '后一天', exact: true }).click()
  await expect(page.locator('.adjacent-segment')).toContainText('前日跨夜')
  await page.getByRole('button', { name: '前一天', exact: true }).click()
  const block = page.getByRole('button', { name: '编辑时段 张晓 22:30–次日 02:15', exact: true })
  await block.focus(); await page.keyboard.press('Enter')
  const edit = page.getByRole('dialog', { name: '编辑工作时段', exact: true })
  await expect(edit.getByLabel('时段备注', { exact: true })).toHaveValue('盘点交接')
  await edit.getByRole('button', { name: '删除时段', exact: true }).click()
  await expect(edit).toBeHidden()
  expect(state.plans.get(planId)!.content.cells).toHaveLength(0)
})

test('保存冲突不保留未保存的色块，表单输入保留，发布后禁止拖动', async ({ page }) => {
  const state = await setup(page)
  await page.route(`**/api/schedules/${planId}`, route => route.request().method() === 'PUT'
    ? route.fulfill({ status: 409, json: { message: '排班表已在其他页面更新，请刷新排班后重试' } }) : route.fallback())
  await page.goto('/schedules')
  await draw(page, 480, 600)
  await expect(page.getByRole('alert').first()).toContainText('其他页面更新')
  await expect(page.locator('.timeline-segment')).toHaveCount(0)
  await page.getByRole('button', { name: '为张晓添加时段', exact: true }).click()
  const editor = page.getByRole('dialog', { name: '添加工作时段', exact: true })
  await editor.getByLabel('时段备注', { exact: true }).fill('未保存时保留')
  await editor.getByRole('button', { name: '保存时段', exact: true }).click()
  await expect(editor.getByRole('alert')).toContainText('其他页面更新')
  await expect(editor.getByLabel('时段备注', { exact: true })).toHaveValue('未保存时保留')
  await editor.getByRole('button', { name: '取消', exact: true }).click()
  state.plans.get(planId)!.record.status = 'PUBLISHED'
  await page.reload()
  const before = state.writes.length
  await draw(page, 480, 600)
  await expect(page.locator('.preview-segment')).toHaveCount(0)
  expect(state.writes).toHaveLength(before)
})

test('网络保存期间色块留在拖动位置，成功后转为已保存时段', async ({ page }) => {
  const state = await setup(page)
  let release!: () => void
  const response = new Promise<void>(resolve => { release = resolve })
  await page.route(`**/api/schedules/${planId}`, async route => {
    if (route.request().method() === 'PUT') await response
    await route.fallback()
  })
  await page.goto('/schedules')
  await draw(page, 480, 600)
  await expect(page.locator('.pending-preview')).toContainText('正在保存')
  expect(state.plans.get(planId)!.content.cells).toHaveLength(0)
  release()
  await expect(page.getByRole('button', { name: '编辑时段 张晓 08:00–10:00', exact: true })).toBeAttached()
  await expect(page.locator('.pending-preview')).toHaveCount(0)
  expect(state.plans.get(planId)!.record.plannedMinutes).toBe(120)
})

test('桌面和手机姓名保持在最右侧，横向滚动仅作用于时间轴', async ({ page }) => {
  const state = await setup(page), value = state.plans.get(planId)!
  value.content.employees.push(...['王佳', '陈晨', '刘洋', '赵悦'].map((name, index) => ({ id: crypto.randomUUID(), name, number: `00${index + 3}`, position: index % 2 ? '后厨' : '前台' })))
  for (const [index, employee] of value.content.employees.entries()) {
    value.content.cells.push({ employeeId: employee.id, date: '2026-11-02', shiftIds: [], rest: index === 4, note: '', segments: index === 4 ? [] : [
      { ...period(), startMinute: 450 + index * 30, endMinute: 720, label: '开店准备', color: 'green' },
      { ...period(), startMinute: 840, endMinute: 1080 + index * 15, label: '高峰时段', color: index % 2 ? 'blue' : 'purple' },
    ] })
  }
  summarize(value)
  const errors: string[] = []; page.on('pageerror', error => errors.push(error.message))
  await page.setViewportSize({ width: 1600, height: 1100 }); await page.goto('/schedules')
  await expect(page.getByLabel('员工排班时间轴', { exact: true })).toBeVisible()
  await page.screenshot({ path: '../tmp/schedule-timeline-desktop.png', fullPage: true, animations: 'disabled' })
  await page.setViewportSize({ width: 390, height: 844 })
  const scroll = page.getByLabel('员工排班时间轴', { exact: true })
  const names = page.locator(`[data-timeline-employee="${employeeId}"] .timeline-name`)
  await scroll.evaluate(element => { element.scrollLeft = 380 })
  const outer = (await scroll.boundingBox())!, pinned = (await names.boundingBox())!
  expect(Math.abs(pinned.x + pinned.width - outer.x - outer.width)).toBeLessThanOrEqual(2)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.screenshot({ path: '../tmp/schedule-timeline-mobile.png', fullPage: true, animations: 'disabled' })
  expect(errors).toEqual([])
})

test.describe('触屏拖动', () => {
  test.use({ hasTouch: true })
  test('手机可直接拖出工作时段', async ({ page }) => {
    const state = await setup(page)
    await page.setViewportSize({ width: 390, height: 844 }); await page.goto('/schedules')
    await fitRange(page, 540, 630)
    const start = await point(page, 540), end = await point(page, 630)
    const cdp = await page.context().newCDPSession(page)
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: start.x, y: start.y, id: 1 }] })
    for (let step = 1; step <= 10; step++) await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x: start.x + (end.x - start.x) * step / 10, y: start.y, id: 1 }] })
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
    await expect.poll(() => state.plans.get(planId)!.record.plannedMinutes).toBe(90)
    await cdp.detach()
  })
})
