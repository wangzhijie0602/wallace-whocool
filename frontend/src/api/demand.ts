import { http } from './http'
import { backgroundPost } from './background-tasks'
import type { DemandLedger, DemandPage, DemandSavedRecord, DemandSnapshot, DemandSummary } from '../types/demand'
export type { DemandDelivery, DemandPage } from '../types/demand'

/** 要货明细编号和业务小数保留为字符串。历史写入由服务端校验账号归属和记录版本。 */
export const demandApi = {
  records: (account: number, page: number, signal?: AbortSignal) =>
    http.get<{ items: DemandSavedRecord[]; total: number; page: number; size: number }>(`/manyibao-accounts/${account}/demand/records`, { params: { page }, signal }),
  record: (account: number, recordId: number, signal?: AbortSignal) =>
    http.get<DemandSnapshot>(`/manyibao-accounts/${account}/demand/records/${recordId}`, { signal }),
  renameRecord: (account: number, recordId: number, version: number, name: string, signal?: AbortSignal) =>
    http.patch<DemandSavedRecord>(`/manyibao-accounts/${account}/demand/records/${recordId}/name`, { version, name }, { signal }),
  deleteRecord: (account: number, recordId: number, signal?: AbortSignal) =>
    http.delete<void>(`/manyibao-accounts/${account}/demand/records/${recordId}`, { signal }),
  reportUnmatched: (account: number, deliveryIds: string[], signal?: AbortSignal) =>
    http.post<{ reportedCount: number; existingCount: number }>(`/manyibao-accounts/${account}/demand/report-unmatched`, { deliveryIds }, { signal, timeout: 0 }),
  ledger: (account: number, deliveryIds: string[], signal?: AbortSignal) =>
    backgroundPost<DemandLedger>(`/manyibao-accounts/${account}/demand/ledger`, { deliveryIds }, { signal }),
  summary: async (account: number, deliveryIds: string[], signal?: AbortSignal) => {
    const response = await backgroundPost<DemandSummary | DemandSnapshot>(
      `/manyibao-accounts/${account}/demand/summary`, { deliveryIds }, { signal },
    )
    if ('summary' in response.data) return { ...response, data: response.data.summary, ledger: response.data.ledger }
    return { ...response, data: response.data, ledger: null }
  },
  query: (account: number, page: number, signal?: AbortSignal, month?: string | null, dateRange?: [string, string] | null) =>
    http.post<DemandPage>(`/manyibao-accounts/${account}/demand/query`, null, {
      params: { page, source: 'driver', month, startDate: dateRange?.[0], endDate: dateRange?.[1] }, signal, timeout: 90000,
    }),
}
