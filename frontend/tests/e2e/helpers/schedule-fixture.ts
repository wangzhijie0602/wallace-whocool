import { expect, type Page } from '@playwright/test'
import type { ScheduleContent, ScheduleDetail, ScheduleShift } from '../../../src/types/schedule'

export const planId = '11111111-1111-4111-8111-111111111111'
export const employeeId = '22222222-2222-4222-8222-222222222222'
export const otherId = '33333333-3333-4333-8333-333333333333'
export const dayId = '44444444-4444-4444-8444-444444444444'
export const nightId = '55555555-5555-4555-8555-555555555555'
const user = { id: 1, username: 'member', email: 'member@example.com', displayName: '测试用户', enabled: true, createdAt: '2026-10-01T00:00:00Z', roles: ['USER'], permissions: ['schedules:access'] }
export function plan(): ScheduleDetail {
  return {
    record: { id: planId, name: '人民路店 · 第 1 周排班', version: 0, startDate: '2026-11-02', endDate: '2026-11-08', status: 'DRAFT', employeeCount: 2, assignedDays: 0, plannedMinutes: 0, createdAt: '2026-11-01T02:00:00Z', updatedAt: '2026-11-01T02:00:00Z' },
    content: { employees: [{ id: employeeId, name: '张晓', number: '001', position: '前台' }, { id: otherId, name: '李明', number: '002', position: '后厨' }], shifts: [
      { id: dayId, name: '早班', startTime: '08:00', endTime: '16:00', breakMinutes: 60, color: 'green' },
      { id: nightId, name: '夜班', startTime: '22:00', endTime: '09:00', breakMinutes: 60, color: 'purple' },
    ], cells: [], note: '高峰时段提前到岗，交接后再离店。' },
  }
}
export function summarize(value: ScheduleDetail) {
  const netMinutes = (shift: ScheduleShift) => {
    const start = Date.parse(`2026-11-02T${shift.startTime}:00Z`)
    let end = Date.parse(`2026-11-02T${shift.endTime}:00Z`)
    if (end < start) end += 86400000
    return (end - start) / 60000 - shift.breakMinutes
  }
  value.record.employeeCount = value.content.employees.length
  value.record.assignedDays = value.content.cells.length
  value.record.plannedMinutes = value.content.cells.reduce((sum, cell) => sum + cell.shiftIds.reduce((minutes, id) => minutes + netMinutes(value.content.shifts.find(shift => shift.id === id)!), 0) + (cell.segments || []).reduce((minutes, segment) => minutes + segment.endMinute - segment.startMinute - segment.breakMinutes, 0), 0)
  return value
}
export async function setup(page: Page, seed = true) {
  await page.clock.setFixedTime(new Date('2026-11-02T10:00:00Z'))
  const plans = new Map<string, ScheduleDetail>(), writes: unknown[] = []
  if (seed) plans.set(planId, plan())
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname, method = request.method()
    if (path === '/api/auth/me') return route.fulfill({ json: user })
    if (path === '/api/manyibao-accounts') return route.fulfill({ json: { items: [], total: 0 } })
    if (path === '/api/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'schedule-token' } })
    if (path.startsWith('/api/schedules') && method !== 'GET') expect(request.headers()['x-csrf-token']).toBe('schedule-token')
    if (path === '/api/schedules' && method === 'POST') {
      const body = request.postDataJSON() as { name: string; startDate: string; endDate: string; content?: ScheduleContent }
      const value = plan(); value.record.id = crypto.randomUUID(); value.record.name = body.name; value.record.startDate = body.startDate; value.record.endDate = body.endDate
      value.content = body.content || { employees: [], shifts: value.content.shifts, cells: [], note: '' }
      summarize(value); plans.set(value.record.id, value)
      return route.fulfill({ status: 201, json: value })
    }
    if (path === '/api/schedules') {
      const page = Number(url.searchParams.get('page') || 1), values = [...plans.values()].reverse().map(value => value.record)
      return route.fulfill({ json: { items: values.slice((page - 1) * 8, page * 8), total: values.length, page, size: 8 } })
    }
    const match = path.match(/^\/api\/schedules\/([a-f0-9-]+)$/)
    if (match) {
      const value = plans.get(match[1]!)
      if (!value) return route.fulfill({ status: 404, json: { message: '排班表不存在或无权访问' } })
      if (method === 'GET') return route.fulfill({ json: value })
      if (method === 'PUT') {
        const body = request.postDataJSON() as { version: number; name: string; status: 'DRAFT' | 'PUBLISHED'; content: ScheduleContent }
        writes.push(body)
        if (body.version !== value.record.version) return route.fulfill({ status: 409, json: { message: '排班表已在其他页面更新，请刷新排班后重试；当前输入已保留' } })
        value.record = { ...value.record, name: body.name, status: body.status, version: value.record.version + 1 }
        value.content = body.content; summarize(value)
        return route.fulfill({ json: value })
      }
      if (method === 'DELETE') {
        if (Number(url.searchParams.get('version')) !== value.record.version) return route.fulfill({ status: 409, json: { message: '排班表已在其他页面更新' } })
        plans.delete(match[1]!); return route.fulfill({ status: 204 })
      }
    }
    return route.fulfill({ status: 404, json: { message: '测试接口不存在' } })
  })
  return { plans, writes }
}
