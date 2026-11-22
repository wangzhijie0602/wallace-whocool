import { http } from './http'
import { backgroundPost } from './background-tasks'
import type { SalesRecord, SalesReport } from '../types/sales'
export type { SalesRecord, SalesReport } from '../types/sales'

/** 销售查询按门店和日期提交，原始数量与耗用数量均保留为十进制字符串。 */
export const salesApi = {
  list: (accountId: number, page: number, signal: AbortSignal) =>
    http.get<{ items: SalesRecord[]; total: number; page: number; size: number }>(`/manyibao-accounts/${accountId}/sales`, { params: { page }, signal }),
  get: (accountId: number, id: string, signal: AbortSignal) =>
    http.get<SalesReport>(`/manyibao-accounts/${accountId}/sales/${id}`, { signal, timeout: 30000 }),
  rename: (accountId: number, id: string, version: number, name: string) =>
    http.patch<SalesRecord>(`/manyibao-accounts/${accountId}/sales/${id}/name`, { version, name }),
  remove: (accountId: number, id: string) =>
    http.delete<void>(`/manyibao-accounts/${accountId}/sales/${id}`),
  query: (accountId: number, startDate: string, endDate: string, signal: AbortSignal) =>
    backgroundPost<SalesReport>(`/manyibao-accounts/${accountId}/sales/query`, { startDate, endDate }, { signal }),
}
