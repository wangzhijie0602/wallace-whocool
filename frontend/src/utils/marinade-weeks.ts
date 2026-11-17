import type { MarinadeDay } from '../api/marinade'

const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

function weekdayIndex(date: string) {
  return (new Date(date).getUTCDay() + 6) % 7
}

export function weekdayLabel(date: string) {
  return weekdays[weekdayIndex(date)]
}

function offsetDate(date: string, offset: number) {
  const result = new Date(date)
  result.setUTCDate(result.getUTCDate() + offset)
  return result.toISOString().slice(0, 10)
}

export function marinadeWeeks(days: MarinadeDay[], fillWeek = false) {
  const first = days[0]?.date, last = days.at(-1)?.date
  if (!first || !last) return []
  const byDate = new Map(days.map(day => [day.date, day]))
  const firstMonday = offsetDate(first, -weekdayIndex(first))
  const lastMonday = offsetDate(last, -weekdayIndex(last))
  const useWeekBoundaries = fillWeek || firstMonday !== lastMonday
  const result: { start: string; end: string; columns: { date: string; sales?: MarinadeDay }[] }[] = []
  for (let monday = firstMonday; monday <= lastMonday; monday = offsetDate(monday, 7)) {
    const start = useWeekBoundaries ? monday : first
    const end = useWeekBoundaries ? offsetDate(monday, 6) : last
    const columns = []
    for (let date = start; date <= end; date = offsetDate(date, 1)) columns.push({ date, sales: byDate.get(date) })
    result.push({ start, end, columns })
  }
  return result
}
