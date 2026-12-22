import { expect, test } from '@playwright/test'
import { dayId, employeeId, planId, setup } from './helpers/schedule-fixture'

for (const width of [1280, 320]) {
  test(`按岗试排与确认保存（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    const state = await setup(page)
    await page.route('**/api/auth/me', route => route.fulfill({ json: {
      id: 1, username: 'member', enabled: true, roles: ['USER'], permissions: ['ai:use', 'schedules:access'],
    } }))
    const calls: boolean[] = []
    await page.route(`**/api/schedules/${planId}/ai/plan`, route => {
      const body = route.request().postDataJSON()
      expect(route.request().headers()['x-csrf-token']).toBe('schedule-token')
      expect(body.needs).toEqual([{ position: '前台', shiftId: dayId, count: 2, available: [employeeId] }])
      expect(body.version).toBe(0)
      expect(body.restMinutes).toBe(600)
      calls.push(body.explain)
      return route.fulfill({ json: {
        draft: {
          additions: [{ date: body.date, employeeId, shiftIds: [dayId], segments: [], note: '', rest: false }],
          coverage: [{ existing: 0, occupied: 0, blocked: 0, eligible: 1, assigned: 1, missing: 1 }],
        }, analysis: body.explain ? '先核查可调班人选' : '', notice: '',
      } })
    })
    await page.goto('/schedules')
    await page.getByRole('button', { name: 'AI 排班辅助' }).click()
    const dialog = page.getByRole('dialog', { name: 'AI 排班辅助' })
    await dialog.getByLabel('需求人数').fill('2')
    await dialog.getByRole('checkbox', { name: /张晓/ }).check()
    await page.screenshot({ path: info.outputPath('inputs.png'), animations: 'disabled' })
    await dialog.getByRole('button', { name: '生成草案' }).click()
    await expect(dialog).toContainText('缺 1 人次')
    await expect(dialog).toContainText('新增 张晓（001）')
    await expect(dialog).toContainText('勾选人数不足')
    await dialog.getByRole('button', { name: /AI 解读/ }).click()
    await expect(dialog).toContainText('先核查可调班人选')
    expect(state.writes).toHaveLength(0)
    expect(calls).toEqual([false, true])
    await page.screenshot({ path: info.outputPath('draft.png'), animations: 'disabled' })
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth)).toBeTruthy()
    await dialog.getByRole('button', { name: '确认保存草稿' }).click()
    await expect(dialog).toBeHidden()
    expect(state.writes).toHaveLength(1)
    expect(state.plans.get(planId)?.record.status).toBe('DRAFT')
    expect(state.plans.get(planId)?.content.cells).toHaveLength(1)
  })
}

test('无 AI 权限保留手工排班', async ({ page }) => {
  await setup(page)
  await page.goto('/schedules')
  await expect(page.getByRole('button', { name: '批量排班' })).toBeEnabled()
  await expect(page.getByRole('button', { name: 'AI 排班辅助' })).toHaveCount(0)
})
