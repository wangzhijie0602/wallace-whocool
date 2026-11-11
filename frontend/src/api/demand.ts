import { http } from './http'
import type { DemandLedger, DemandPage, DemandSummary } from '../types/demand'
export type { DemandDelivery, DemandPage } from '../types/demand'

export const demandApi = {
  reportUnmatched: (account: number, deliveryIds: string[], signal?: AbortSignal) =>
    http.post<{ reportedCount: number; existingCount: number }>(`/manyibao-accounts/${account}/demand/report-unmatched`, { deliveryIds }, { signal, timeout: 0 }),
  ledger: (account: number, deliveryIds: string[], signal?: AbortSignal) =>
    http.post<DemandLedger>(`/manyibao-accounts/${account}/demand/ledger`, { deliveryIds }, { signal, timeout: 0 }),
  summary: (account: number, deliveryIds: string[], signal?: AbortSignal) =>
    http.post<DemandSummary>(`/manyibao-accounts/${account}/demand/summary`, { deliveryIds }, { signal, timeout: 0 }),
  query: (account: number, page: number, signal?: AbortSignal, month?: string | null, dateRange?: [string, string] | null) =>
    http.post<DemandPage>(`/manyibao-accounts/${account}/demand/query`, null, {
      params: { page, source: 'driver', month, startDate: dateRange?.[0], endDate: dateRange?.[1] }, signal, timeout: 90000,
    }),
}
