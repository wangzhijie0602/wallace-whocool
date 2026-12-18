import type { AnalysisReport } from './analysis'
import type { ScheduleRecord } from '../types/schedule'
import { http } from './http'
import type { PageResult } from '../types/inventory'
import type { WorkHoursDetail, WorkHoursRecord, WorkHoursHourlyRates, WorkHoursHourlyRate } from '../types/work-hours'
export type * from '../types/work-hours'

/** 模型只接收 facts 中的脱敏统计，销售来源只在本次界面显示。 */
export interface EfficiencyReport extends Pick<AnalysisReport, 'facts' | 'analysis' | 'notice'> {
  salesId: string | null
}

/** 排班和销售均为可选来源。切换门店后须重新确认该表覆盖所选门店的完整期间。 */
export async function analyzeEfficiency(record: WorkHoursRecord, schedule: ScheduleRecord | undefined,
  accountId: number | undefined, confirmed: boolean, explain: boolean, signal: AbortSignal) {
  return (await http.post<EfficiencyReport>(`/work-hours/${record.id}/ai/efficiency`, {
    version: record.version, scheduleId: schedule?.id, scheduleVersion: schedule?.version, accountId, confirmed, explain,
  }, { signal, timeout: 120000 })).data
}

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
