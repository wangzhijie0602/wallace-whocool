import type { ScheduleCell, ScheduleContent, ScheduleShift } from '../types/schedule'

export function dateText(date: Date) {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
}
// 用中午的本地日期做日历运算，避免 UTC 转换及夏令时让日期偏移。
export function addDays(date: string, days: number) {
  const value = new Date(`${date}T12:00:00`)
  value.setDate(value.getDate() + days)
  return dateText(value)
}
export function daysBetween(start: string, end: string) {
  return Math.round((Date.parse(`${end}T12:00:00Z`) - Date.parse(`${start}T12:00:00Z`)) / 86400000)
}
export function datesInRange(start: string, end: string) {
  return Array.from({ length: Math.max(0, Math.min(93, daysBetween(start, end) + 1)) }, (_, i) => addDays(start, i))
}
export function weekStart(date: string) {
  const day = new Date(`${date}T12:00:00`).getDay()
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
