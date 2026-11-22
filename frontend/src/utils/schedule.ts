import type { ScheduleCell, ScheduleContent, ScheduleShift } from '../types/schedule'

const MAX_SCHEDULE_DAYS = 93
const MILLISECONDS_PER_DAY = 86_400_000

/** 将当前本地日期格式化为表单与排班接口使用的 ISO 日期。 */
export function dateText(date: Date) {
  return `${String(date.getFullYear()).padStart(4, '0')}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
}
/** 在 UTC 日历上移动排班日期，避免浏览器时区跳过或重复本地日期。 */
export function addDays(date: string, days: number) {
  const value = new Date(date + 'T00:00:00Z')
  value.setUTCDate(value.getUTCDate() + days)
  return Number.isFinite(value.getTime()) ? value.toISOString().split('T')[0]! : ''
}
export function daysBetween(start: string, end: string) {
  return Math.round((Date.parse(`${end}T12:00:00Z`) - Date.parse(`${start}T12:00:00Z`)) / MILLISECONDS_PER_DAY)
}
/** 校验与服务端一致的年份、真实公历日期及最多 93 天的含首尾周期。 */
export function isScheduleRange(start: string, end: string) {
  return isScheduleDate(start) && isScheduleDate(end) && start <= end && daysBetween(start, end) < MAX_SCHEDULE_DAYS
}

/** 校验 YYYY-MM-DD 日期及服务端允许的年份。 */
export function isScheduleDate(value: string) {
  if (!/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value) || value < '0001-01-01' || value > '9998-12-31') return false
  const date = new Date(value + 'T00:00:00Z')
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value
}

/** 返回排班日期对应的公历星期，供时间轴和复制日期选择器使用。 */
export function scheduleWeekday(date: string) {
  return new Date(date + 'T00:00:00Z').getUTCDay()
}

export function datesInRange(start: string, end: string) {
  return Array.from({ length: Math.max(0, Math.min(MAX_SCHEDULE_DAYS, daysBetween(start, end) + 1)) }, (_, i) => addDays(start, i))
}
export function weekStart(date: string) {
  const day = scheduleWeekday(date)
  // 周排班以周一为首日。
  return addDays(date, -(day === 0 ? 6 : day - 1))
}
export function shiftMinutes(shift: ScheduleShift) {
  const minute = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5))
  return (minute(shift.endTime) - minute(shift.startTime) + 1440) % 1440 - shift.breakMinutes
}
export function hours(minutes: number) { return (minutes / 60).toLocaleString('zh-CN', { maximumFractionDigits: 2 }) }
export function cellMinutes(cell: ScheduleCell, shifts: ScheduleShift[]) {
  return cell.shiftIds.reduce((total, id) => total + (shifts.find(shift => shift.id === id) ? shiftMinutes(shifts.find(shift => shift.id === id)!) : 0), 0)
    + (cell.segments || []).reduce((total, segment) => total + segment.endMinute - segment.startMinute - segment.breakMinutes, 0)
}
export function cloneContent(content: ScheduleContent): ScheduleContent { return JSON.parse(JSON.stringify(content)) as ScheduleContent }
export function assignmentError(content: ScheduleContent): string {
  for (const employee of content.employees) {
    const intervals = content.cells.filter(cell => cell.employeeId === employee.id).flatMap(cell => {
      const day = Date.parse(`${cell.date}T00:00:00Z`) / 60000
      return [
        ...cell.shiftIds.flatMap(id => {
          const shift = content.shifts.find(value => value.id === id)
          if (!shift) return []
          const start = Date.parse(`${cell.date}T${shift.startTime}:00Z`) / 60000
          return [{ start, end: start + shiftMinutes(shift) + shift.breakMinutes, label: `${cell.date} ${shift.name}` }]
        }),
        ...(cell.segments || []).map(segment => ({ start: day + segment.startMinute, end: day + segment.endMinute, label: `${cell.date} ${segment.label}` })),
      ]
    }).sort((a, b) => a.start - b.start)
    for (let i = 1; i < intervals.length; i++) {
      if (intervals[i]!.start < intervals[i - 1]!.end)
        return `${employee.name}的班次时间重叠：${intervals[i - 1]!.label} 与 ${intervals[i]!.label}`
    }
  }
  return ''
}
