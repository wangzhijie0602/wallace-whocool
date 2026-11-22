import { expect, test } from '@playwright/test'
import type { ScheduleCell, ScheduleContent, ScheduleSegment } from '../../src/types/schedule'
import { copyScheduleDay, type DayCopyRequest } from '../../src/utils/schedule-copy'
import { addDays, datesInRange, isScheduleRange, weekStart } from '../../src/utils/schedule'
import { plan, employeeId, otherId, dayId } from './helpers/schedule-fixture'

function segment(startMinute = 1080, endMinute = 1200): ScheduleSegment {
  return { id: crypto.randomUUID(), startMinute, endMinute, breakMinutes: 15, label: '晚间补位', color: 'purple', note: '时段备注' }
}
function fixture() {
  const content = plan().content
  content.cells = [{ employeeId, date: '2026-11-02', shiftIds: [dayId], segments: [segment()], rest: false, note: '当天交接说明' }]
  return content
}
function request(extra: Partial<DayCopyRequest> = {}): DayCopyRequest {
  return { sourceEmployeeId: employeeId, sourceDate: '2026-11-02', employeeIds: [otherId], dates: ['2026-11-02'],
    mode: 'append', startDate: '2026-11-02', endDate: '2026-11-08', ...extra }
}
function target(content: ScheduleContent, employee = otherId, date = '2026-11-02') { return content.cells.find(cell => cell.employeeId === employee && cell.date === date)! }
function existing(period: ScheduleSegment, note = ''): ScheduleCell { return { employeeId: otherId, date: '2026-11-02', shiftIds: [], segments: [period], rest: false, note } }

test('排班日期保留四位年份，并检查真实日期与 93 天的含首尾边界', () => {
  expect(weekStart('0001-01-02')).toBe('0001-01-01')
  expect(datesInRange('0001-12-31', '0002-01-02')).toEqual(['0001-12-31', '0002-01-01', '0002-01-02'])
  expect(addDays('2024-02-28', 1)).toBe('2024-02-29')
  expect(isScheduleRange('2024-01-01', '2024-04-02')).toBe(true)
  expect(isScheduleRange('2024-01-01', '2024-04-03')).toBe(false)
  expect(isScheduleRange('2025-02-29', '2025-03-01')).toBe(false)
  expect(isScheduleRange('0000-12-31', '0001-01-01')).toBe(false)
  expect(isScheduleRange('9998-12-31', '9999-01-01')).toBe(false)

  const content = fixture()
  const source = { ...content.cells[0]!, date: '0001-01-01' }
  const result = copyScheduleDay({ ...content, cells: [source] }, request({
    sourceDate: '0001-01-01', dates: ['0001-01-02'], startDate: '0001-01-01', endDate: '0001-01-02',
  }))
  expect(result.content.cells).toContainEqual(expect.objectContaining({ employeeId: otherId, date: '0001-01-02' }))
})

test('整天复制生成独立时段 ID，保留时间、跨夜、休息、颜色与备注，不改动来源', () => {
  const content = fixture(), original = structuredClone(content)
  const result = copyScheduleDay(content, request({ employeeIds: [employeeId, otherId, otherId], dates: ['2026-11-02', '2026-11-03', '2026-11-03'] }))
  expect(result.targetCount).toBe(3)
  expect(result.periodCount).toBe(2)
  expect(content).toEqual(original)
  expect(target(result.content, employeeId)).toEqual(original.cells[0])
  const copies = result.content.cells.filter(cell => cell.employeeId !== employeeId || cell.date !== '2026-11-02')
  const ids = copies.flatMap(cell => cell.segments!.map(segment => segment.id))
  expect(new Set(ids).size).toBe(6)
  expect(ids).not.toContain(content.cells[0]!.segments![0]!.id)
  expect(copies.every(cell => cell.shiftIds.length === 0)).toBe(true)
  expect(copies[0]!.segments![0]).toMatchObject({ startMinute: 480, endMinute: 960, breakMinutes: 60, label: '早班', color: 'green' })
  expect(copies[0]!.segments![1]).toMatchObject({ startMinute: 1080, endMinute: 1200, breakMinutes: 15, color: 'purple', note: '时段备注' })
  copies[0]!.segments![1]!.label = '单独修改'
  expect(copies[1]!.segments![1]!.label).toBe('晚间补位')
  expect(content.cells[0]!.segments![0]!.label).toBe('晚间补位')
})

test('追加保留已有时段与备注，替换只作用于选中的目标', () => {
  const content = fixture(), early = { ...segment(360, 450), breakMinutes: 0, label: '原有工作' }
  content.cells.push(existing(early, '原有备注'))
  const appended = copyScheduleDay(content, request()).content
  expect(target(appended).segments).toHaveLength(3)
  expect(target(appended).segments![0]).toEqual(early)
  expect(target(appended).note).toBe('原有备注；当天交接说明')
  const replaced = copyScheduleDay(content, request({ mode: 'replace' })).content
  expect(target(replaced).segments).toHaveLength(2)
  expect(target(replaced).note).toBe('当天交接说明')
  expect(target(replaced).segments!.some(segment => segment.id === early.id)).toBe(false)
  expect(content.cells[1]!.segments).toEqual([early])
})

test('追加冲突与跨夜冲突整批拒绝，单个目标通过也不会部分保存', () => {
  const content = fixture()
  content.cells.push(existing(segment(600, 720)))
  const original = structuredClone(content)
  expect(() => copyScheduleDay(content, request({ dates: ['2026-11-02', '2026-11-04'] }))).toThrow('时间重叠')
  expect(content).toEqual(original)
  expect(() => copyScheduleDay(content, request({ mode: 'replace' }))).not.toThrow()
  content.cells = [{ employeeId, date: '2026-11-02', shiftIds: [], segments: [segment(1320, 1980)], rest: false, note: '' },
    { ...existing(segment(480, 600)), date: '2026-11-03' }]
  expect(() => copyScheduleDay(content, request({ dates: ['2026-11-02', '2026-11-04'] }))).toThrow('时间重叠')
  expect(content.cells.some(cell => cell.date === '2026-11-04')).toBe(false)
})

test('只复制归属当天的时段，不复制前日跨夜延续；复制跨夜保留相对分钟', () => {
  const content = fixture()
  content.cells.push({ employeeId, date: '2026-11-01', shiftIds: [], segments: [segment(1320, 1860)], rest: false, note: '前日跨夜' })
  const copied = copyScheduleDay(content, request({ startDate: '2026-11-01' }))
  expect(copied.periodCount).toBe(2)
  expect(target(copied.content).segments!.some(segment => segment.startMinute === 1320)).toBe(false)
  content.cells = [{ employeeId, date: '2026-11-02', shiftIds: [], segments: [segment(1350, 1575)], rest: false, note: '' }]
  const night = copyScheduleDay(content, request({ dates: ['2026-11-04'] })).content
  expect(target(night, otherId, '2026-11-04').segments![0]).toMatchObject({ startMinute: 1350, endMinute: 1575, breakMinutes: 15 })
})

test('非法日期、员工、空来源和只选来源本人当天不会生成复制结果', () => {
  const content = fixture()
  expect(() => copyScheduleDay(content, request({ dates: ['2026-11-09'] }))).toThrow('排班周期')
  expect(() => copyScheduleDay(content, request({ dates: ['2026-02-30'] }))).toThrow('有效日期')
  expect(() => copyScheduleDay(content, request({ employeeIds: ['unknown'] }))).toThrow('员工不存在')
  expect(() => copyScheduleDay(content, request({ employeeIds: [employeeId] }))).toThrow('来源本人当天会自动跳过')
  expect(() => copyScheduleDay(content, request({ employeeIds: [] }))).toThrow('请选择其他员工')
  content.cells[0]!.rest = true
  expect(() => copyScheduleDay(content, request())).toThrow('没有工作时段')
})

test('超过时段上限或合并备注上限时不截断数据', () => {
  const content = fixture()
  content.cells.push({ ...existing(segment()), segments: Array.from({ length: 47 }, (_, index) => ({ ...segment(index * 2, index * 2 + 1), breakMinutes: 0 })) })
  expect(() => copyScheduleDay(content, request())).toThrow('超过 48 段')
  content.cells[0]!.note = '源'.repeat(120)
  content.cells[1] = existing({ ...segment(360, 450), breakMinutes: 0 }, '旧')
  expect(() => copyScheduleDay(content, request())).toThrow('合并备注超过 120 个字符')
  expect(() => copyScheduleDay(content, request({ mode: 'replace' }))).not.toThrow()
})

test('跨周期使用来源的班次和目标的员工，源日期可在目标周期之外', () => {
  const source = fixture(), destination = plan().content, targetEmployee = crypto.randomUUID()
  destination.employees = [{ id: targetEmployee, name: '张晓', number: '001', position: '前台' }]
  destination.shifts = []
  const original = structuredClone(source)
  const result = copyScheduleDay(destination, request({ employeeIds: [targetEmployee], dates: ['2026-11-09', '2026-11-11'],
    startDate: '2026-11-09', endDate: '2026-11-15' }), source)
  expect(result.targetCount).toBe(2)
  expect(result.content.cells.every(cell => cell.employeeId === targetEmployee && cell.shiftIds.length === 0)).toBe(true)
  expect(result.content.cells[0]!.segments![0]).toMatchObject({ startMinute: 480, endMinute: 960, breakMinutes: 60, label: '早班' })
  expect(result.content.cells[1]!.segments![1]!.note).toBe('时段备注')
  expect(source).toEqual(original)
  expect(destination.cells).toEqual([])
})

test('另一张表即使员工编号和日期相同也不跳过，且禁止不存在的目标员工', () => {
  const source = fixture(), destination = plan().content
  const copied = copyScheduleDay(destination, request({ employeeIds: [employeeId] }), source)
  expect(copied.targetCount).toBe(1)
  expect(copied.content.cells[0]!.segments).toHaveLength(2)
  destination.employees = [{ id: crypto.randomUUID(), name: '另一张表的员工', number: '010', position: '' }]
  expect(() => copyScheduleDay(destination, request({ employeeIds: [employeeId] }), source)).toThrow('目标员工不存在')
})

test('跨周期复制检查目标周期及相邻日期的冲突', () => {
  const source = fixture(), destination = plan().content
  source.cells = [{ employeeId, date: '2026-11-02', shiftIds: [], segments: [segment(1320, 1980)], rest: false, note: '' }]
  destination.cells = [{ employeeId: otherId, date: '2026-11-12', shiftIds: [], segments: [segment(480, 600)], rest: false, note: '' }]
  expect(() => copyScheduleDay(destination, request({ dates: ['2026-11-11'], startDate: '2026-11-09', endDate: '2026-11-15' }), source)).toThrow('时间重叠')
  expect(() => copyScheduleDay(destination, request({ dates: ['2026-11-16'], startDate: '2026-11-09', endDate: '2026-11-15' }), source)).toThrow('目标排班周期')
  expect(destination.cells).toHaveLength(1)
})
