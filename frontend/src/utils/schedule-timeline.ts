import type { ScheduleContent, ScheduleSegment } from '../types/schedule'
import { addDays, cloneContent, daysBetween } from './schedule'

export interface SegmentSource { employeeId: string; date: string; kind: 'segment' | 'shift'; id: string }
export interface TimelineItem { key: string; source: SegmentSource; segment: ScheduleSegment; start: number; end: number; adjacent: boolean }
export const timelineColors = [
  { value: 'green', label: '绿色', hex: '#39866b' }, { value: 'blue', label: '蓝色', hex: '#4c83bd' },
  { value: 'amber', label: '橙色', hex: '#bd8732' }, { value: 'purple', label: '紫色', hex: '#8e6abc' },
  { value: 'rose', label: '粉色', hex: '#ba6a86' }, { value: 'slate', label: '灰色', hex: '#738394' },
] as const

export function timeMinute(value: string) { return Number(value.slice(0, 2)) * 60 + Number(value.slice(3, 5)) }
export function minuteTime(value: number) { return `${String(Math.floor(value / 60) % 24).padStart(2, '0')}:${String(value % 60).padStart(2, '0')}` }
export function minuteLabel(value: number) { return `${value >= 1440 ? '次日 ' : ''}${minuteTime(value)}` }
export function sourceKey(source: SegmentSource) { return `${source.employeeId}/${source.date}/${source.kind}/${source.id}` }

export function timelineItems(content: ScheduleContent, date: string, employeeId: string, showNextDay = false): TimelineItem[] {
  const dates = new Set([addDays(date, -1), date, ...(showNextDay ? [addDays(date, 1)] : [])])
  return content.cells.filter(cell => cell.employeeId === employeeId && dates.has(cell.date)).flatMap(cell => {
    const offset = daysBetween(date, cell.date) * 1440
    const segments: { source: SegmentSource; segment: ScheduleSegment }[] = [
      ...(cell.segments || []).map(segment => ({ source: { employeeId, date: cell.date, kind: 'segment' as const, id: segment.id }, segment })),
      ...cell.shiftIds.flatMap(id => {
        const shift = content.shifts.find(value => value.id === id)
        if (!shift) return []
        const start = timeMinute(shift.startTime)
        let end = timeMinute(shift.endTime)
        if (end <= start) end += 1440
        return [{ source: { employeeId, date: cell.date, kind: 'shift' as const, id }, segment: {
          id, startMinute: start, endMinute: end, breakMinutes: shift.breakMinutes, label: shift.name, color: shift.color, note: cell.note,
        } }]
      }),
    ]
    return segments.map(({ source, segment }) => ({ key: sourceKey(source), source, segment,
      start: offset + segment.startMinute, end: offset + segment.endMinute, adjacent: cell.date !== date }))
      .filter(item => item.end > 0 && item.start < (showNextDay ? 2880 : 1440))
  }).sort((a, b) => a.start - b.start)
}

/** 修改的是单个时段；拖动旧班次时将这一条安排转换成独立时段，不改动班次模板。 */
export function replaceTimelineSegment(content: ScheduleContent, source: SegmentSource | null, employeeId: string, date: string, segment: ScheduleSegment | null) {
  const result = cloneContent(content)
  if (source) {
    const cell = result.cells.find(cell => cell.employeeId === source.employeeId && cell.date === source.date)
    if (cell) {
      if (source.kind === 'shift') cell.shiftIds = cell.shiftIds.filter(id => id !== source.id)
      else cell.segments = (cell.segments || []).filter(value => value.id !== source.id)
    }
  }
  if (segment) {
    let cell = result.cells.find(cell => cell.employeeId === employeeId && cell.date === date)
    if (!cell) { cell = { employeeId, date, shiftIds: [], rest: false, note: '', segments: [] }; result.cells.push(cell) }
    cell.rest = false
    cell.segments = [...(cell.segments || []), { ...segment }].sort((a, b) => a.startMinute - b.startMinute)
  }
  result.cells = result.cells.filter(cell => cell.rest || cell.shiftIds.length > 0 || (cell.segments || []).length > 0)
  return result
}

/** 校验分钟边界与相邻日期重叠。移动时忽略正在替换的原时段。 */
export function timelineConflict(content: ScheduleContent, employeeId: string, date: string, segment: ScheduleSegment, source: SegmentSource | null) {
  if (!Number.isInteger(segment.startMinute) || !Number.isInteger(segment.endMinute) || segment.startMinute < 0 || segment.startMinute >= 1440 || segment.endMinute <= segment.startMinute || segment.endMinute - segment.startMinute >= 1440)
    return '时段须从当日开始，且短于 24 小时'
  if (!Number.isInteger(segment.breakMinutes) || segment.breakMinutes < 0 || segment.breakMinutes >= segment.endMinute - segment.startMinute)
    return '时段长度须大于休息时长'
  const start = Date.parse(`${date}T00:00:00Z`) / 60000 + segment.startMinute
  const end = start + segment.endMinute - segment.startMinute
  const sourceId = source ? sourceKey(source) : ''
  // 相邻日期也参与检查，避免跨夜排班与次日早班重叠。
  const items = timelineItems(content, date, employeeId, true)
  const match = items.find(item => item.key !== sourceId
    && start < Date.parse(`${date}T00:00:00Z`) / 60000 + item.end
    && end > Date.parse(`${date}T00:00:00Z`) / 60000 + item.start)
  return match ? `与${match.source.date === date ? '' : `${match.source.date} `}${match.segment.label} ${minuteLabel(match.segment.startMinute)}–${minuteLabel(match.segment.endMinute)}时间重叠` : ''
}
