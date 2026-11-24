import { http } from './http'
import { backgroundPost } from './background-tasks'
import type { ScrapBill, ScrapSavedRecord, ScrapSummary } from '../types/scrap'
/** 保留报废编号与十进制数量字符串，汇总请求由服务端按账号核对单据归属。 */
export const scrapApi = {
  records: (account: number, page: number, signal?: AbortSignal) =>
    http.get<{ items: ScrapSavedRecord[]; total: number; page: number; size: number }>(`/manyibao-accounts/${account}/scrap/records`, { params: { page }, signal }),
  record: (account: number, id: number, signal?: AbortSignal) =>
    http.get<ScrapSummary>(`/manyibao-accounts/${account}/scrap/records/${id}`, { signal }),
  renameRecord: (account: number, id: number, version: number, name: string, signal?: AbortSignal) =>
    http.patch<ScrapSavedRecord>(`/manyibao-accounts/${account}/scrap/records/${id}/name`, { version, name }, { signal }),
  deleteRecord: (account: number, id: number, signal?: AbortSignal) =>
    http.delete<void>(`/manyibao-accounts/${account}/scrap/records/${id}`, { signal }),
  /** 省略月份和日期范围时查询全部报废单。指定筛选时，每页使用相同的条件。 */
  query: (account: number, page: number, signal?: AbortSignal, month?: string | null, dateRange?: [string, string] | null) =>
    http.post<{ items: ScrapBill[]; total: number; page: number; size: number }>(`/manyibao-accounts/${account}/scrap/query`, null,
      { params: { page, month: month || undefined, startDate: dateRange?.[0], endDate: dateRange?.[1] }, signal, timeout: 90000 }),
  summary: (account: number, billIds: string[], signal?: AbortSignal, save = false) =>
    backgroundPost<ScrapSummary>(`/manyibao-accounts/${account}/scrap/summary`, { billIds }, { signal, params: save ? { save: true } : undefined }),
}
