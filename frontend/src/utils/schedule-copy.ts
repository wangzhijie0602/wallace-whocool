import type { ScheduleContent } from '../types/schedule'
import { assignmentError, cloneContent, daysBetween } from './schedule'
import { timelineItems } from './schedule-timeline'

export type DayCopyMode = 'append' | 'replace'
export interface DayCopyRequest {
  sourceEmployeeId: string
  sourceDate: string
  employeeIds: string[]
  dates: string[]
  mode: DayCopyMode
  startDate: string
  endDate: string
}

export function dayCopyTargets(sourceEmployeeId: string, sourceDate: string, employeeIds: string[], dates: string[], skipSource = true) {
  return [...new Set(employeeIds)].flatMap(employeeId => [...new Set(dates)].sort()
    .filter(date => !skipSource || employeeId !== sourceEmployeeId || date !== sourceDate)
    .map(date => ({ employeeId, date })))
}

function validDate(value: string) {
  if (!/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value)) return false
  const date = new Date(`${value}T12:00:00Z`)
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value
}

/** 先构建并检查整批结果，成功后再通过现有版本接口一次保存。 */
export function copyScheduleDay(content: ScheduleContent, request: DayCopyRequest, sourceContent?: ScheduleContent) {
  const { sourceEmployeeId, sourceDate, mode, startDate, endDate } = request
  const sourceData = sourceContent ?? content
  const sameSchedule = sourceContent === undefined
  if (!validDate(startDate) || !validDate(endDate) || endDate < startDate || daysBetween(startDate, endDate) >= 93)
    throw new Error('排班周期无效，请重新打开排班表。')
  if (!validDate(sourceDate) || !request.dates.every(date => validDate(date) && date >= startDate && date <= endDate)
    || (sameSchedule && (sourceDate < startDate || sourceDate > endDate)))
    throw new Error('请选择目标排班周期内的有效日期。')
  const employees = new Map(content.employees.map(employee => [employee.id, employee]))
  if (!sourceData.employees.some(employee => employee.id === sourceEmployeeId) || !request.employeeIds.every(id => employees.has(id)))
    throw new Error('复制的来源或目标员工不存在，请重新选择。')
  if (mode !== 'append' && mode !== 'replace') throw new Error('请选择追加或替换方式。')
  const source = sourceData.cells.find(cell => cell.employeeId === sourceEmployeeId && cell.date === sourceDate)
  if (!source || source.rest) throw new Error('来源员工当天没有工作时段可复制。')
  const periods = timelineItems(sourceData, sourceDate, sourceEmployeeId).filter(item => !item.adjacent).map(item => item.segment)
  if (!periods.length || periods.length !== source.shiftIds.length + (source.segments || []).length)
    throw new Error('来源工作时段不完整，请刷新排班表后重试。')
  const targets = dayCopyTargets(sourceEmployeeId, sourceDate, request.employeeIds, request.dates, sameSchedule)
  if (!targets.length) throw new Error('请选择其他员工或其他日期，来源本人当天会自动跳过。')

  const result = cloneContent(content)
  const cells = new Map(result.cells.map(cell => [`${cell.employeeId}/${cell.date}`, cell]))
  for (const { employeeId, date } of targets) {
    const key = `${employeeId}/${date}`, existing = cells.get(key)
    const append = mode === 'append' && existing
    const shiftIds = append ? [...existing.shiftIds] : []
    const segments = append ? [...(existing.segments || [])] : []
    if (shiftIds.length + segments.length + periods.length > 48)
      throw new Error(`${employees.get(employeeId)!.name}在 ${date} 的工作时段将超过 48 段，请缩小复制范围或选择替换。`)
    const note = [...new Set([append ? existing.note.trim() : '', source.note.trim()].filter(Boolean))].join('；')
    if (note.length > 120)
      throw new Error(`${employees.get(employeeId)!.name}在 ${date} 的合并备注超过 120 个字符，请缩短备注或选择替换当天排班。`)
    // 每个目标生成独立 ID；模板班次也保存为时间快照，后续可以单独拖动。
    segments.push(...periods.map(segment => ({ ...segment, id: crypto.randomUUID() })))
    segments.sort((a, b) => a.startMinute - b.startMinute)
    cells.set(key, { employeeId, date, shiftIds, segments, rest: false, note })
  }
  result.cells = [...cells.values()]
  if (result.cells.length > 18600) throw new Error('复制后超出当前排班表的人日安排上限。')
  const conflict = assignmentError(result)
  if (conflict) throw new Error(`${conflict}。请调整目标日期或复制方式，本次复制未保存。`)
  return { content: result, targetCount: targets.length, periodCount: periods.length }
}
