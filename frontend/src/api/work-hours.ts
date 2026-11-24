import { http } from './http'
import type { PageResult } from '../types/inventory'
import type { WorkHoursDetail, WorkHoursRecord, WorkHoursHourlyRates, WorkHoursHourlyRate } from '../types/work-hours'
export type * from '../types/work-hours'

/** 计薪设置保存路径，供普通保存和关闭页面时的补传使用。 */
export const workHoursRatesPath = (id: string) => `/work-hours/${id}/hourly-rates`

/** 工时接口按当前网站账号归属。计薪设置使用独立于重命名和删除的版本号。 */
export const workHoursApi = {
  list: (page = 1, signal?: AbortSignal) => http.get<PageResult<WorkHoursRecord>>('/work-hours', { params: { page }, signal }),
  get: (id: string, signal?: AbortSignal) => http.get<WorkHoursDetail>(`/work-hours/${id}`, { signal, timeout: 30000 }),
  calculate: (file: File, tripleDates: string[]) => {
    const body = new FormData()
    body.append('file', file)
    body.append('tripleDates', tripleDates.join(','))
    return http.post<WorkHoursDetail>('/work-hours', body, { timeout: 120000 })
  },
  saveHourlyRates: (id: string, version: number, hourlyRates: WorkHoursHourlyRate[], subsidyStandard: string) =>
    http.put<WorkHoursHourlyRates>(workHoursRatesPath(id), { version, hourlyRates, subsidyStandard }),
  rename: (id: string, version: number, name: string) => http.patch<WorkHoursRecord>(`/work-hours/${id}/name`, { version, name }),
  remove: (id: string, version: number) => http.delete<void>(`/work-hours/${id}`, { params: { version } }),
}
