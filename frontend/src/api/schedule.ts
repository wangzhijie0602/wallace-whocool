import { http } from './http'
import type { PageResult } from '../types/inventory'
import type { CreateSchedule, ScheduleContent, ScheduleDetail, ScheduleRecord } from '../types/schedule'

export const scheduleApi = {
  list: (page = 1, signal?: AbortSignal) => http.get<PageResult<ScheduleRecord>>('/schedules', { params: { page }, signal }),
  get: (id: string, signal?: AbortSignal) => http.get<ScheduleDetail>(`/schedules/${id}`, { signal }),
  create: (body: CreateSchedule) => http.post<ScheduleDetail>('/schedules', body),
  save: (record: ScheduleRecord, content: ScheduleContent, name = record.name, status = record.status) =>
    http.put<ScheduleDetail>(`/schedules/${record.id}`, { name, version: record.version, status, content }),
  remove: (id: string, version: number) => http.delete<void>(`/schedules/${id}`, { params: { version } }),
}
