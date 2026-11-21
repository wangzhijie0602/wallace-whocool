import { http } from './http'
import { backgroundPost } from './background-tasks'
import type { ScrapBill, ScrapSummary } from '../types/scrap'
/** 保留报废编号与十进制数量字符串，汇总请求由服务端按账号核对单据归属。 */
export const scrapApi = {
  query: (account: number, page: number, signal?: AbortSignal) =>
    http.post<{ items: ScrapBill[]; total: number; page: number; size: number }>(`/manyibao-accounts/${account}/scrap/query`, null,
      { params: { page }, signal, timeout: 90000 }),
  summary: (account: number, billIds: string[], signal?: AbortSignal) =>
    backgroundPost<ScrapSummary>(`/manyibao-accounts/${account}/scrap/summary`, { billIds }, { signal }),
}
