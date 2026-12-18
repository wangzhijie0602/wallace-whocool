import { http } from './http'
import type { PageResult } from '../types/inventory'
import type { ScheduleCell, CreateSchedule, ScheduleContent, ScheduleDetail, ScheduleRecord } from '../types/schedule'

/** 可用名单按班次明确勾选，人数包含已排同模板员工。 */
export interface StaffingNeed { position: string; shiftId: string; count: number; available: string[] }

/** 覆盖情况与需求顺序一致，新增安排尚未保存。 */
export interface SchedulePreview {
  draft: {
    additions: ScheduleCell[]
    coverage: { existing: number; occupied: number; blocked: number; eligible: number; assigned: number; missing: number }[]
  }
  analysis: string
  notice: string
}

/** 仅 explain 为真时调用模型，排班归属和版本由后端复核。 */
export async function previewSchedule(record: ScheduleRecord, date: string, restMinutes: number,
  needs: StaffingNeed[], explain: boolean, signal: AbortSignal) {
  return (await http.post<SchedulePreview>(`/schedules/${record.id}/ai/plan`,
    { version: record.version, date, restMinutes, needs, explain }, { signal, timeout: 120000 })).data
}

/** 读写会话用户的排班，保存时携带读取快照的版本以防覆盖并发修改。 */
export const scheduleApi = {
  list: (page = 1, signal?: AbortSignal) => http.get<PageResult<ScheduleRecord>>('/schedules', { params: { page }, signal }),
  get: (id: string, signal?: AbortSignal) => http.get<ScheduleDetail>(`/schedules/${id}`, { signal }),
  create: (body: CreateSchedule) => http.post<ScheduleDetail>('/schedules', body),
  save: (record: ScheduleRecord, content: ScheduleContent, name = record.name, status = record.status) =>
    http.put<ScheduleDetail>(`/schedules/${record.id}`, { name, version: record.version, status, content }),
  remove: (id: string, version: number) => http.delete<void>(`/schedules/${id}`, { params: { version } }),
}
