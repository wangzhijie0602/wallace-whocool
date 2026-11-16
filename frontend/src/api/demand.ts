import { http } from './http'
import type { DemandLedger, DemandPage, DemandSavedRecord, DemandSnapshot, DemandSummary } from '../types/demand'
export type { DemandDelivery, DemandPage } from '../types/demand'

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
    http.post<DemandLedger>(`/manyibao-accounts/${account}/demand/ledger`, { deliveryIds }, { signal, timeout: 0 }),
  summary: (account: number, deliveryIds: string[], signal?: AbortSignal) =>
    http.post<DemandSummary>(`/manyibao-accounts/${account}/demand/summary`, { deliveryIds }, { signal, timeout: 0 }),
  query: (account: number, page: number, signal?: AbortSignal, month?: string | null, dateRange?: [string, string] | null) =>
    http.post<DemandPage>(`/manyibao-accounts/${account}/demand/query`, null, {
      params: { page, source: 'driver', month, startDate: dateRange?.[0], endDate: dateRange?.[1] }, signal, timeout: 90000,
    }),
}
