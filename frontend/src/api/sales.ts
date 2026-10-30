import { http } from './http'

export interface SalesReport {
  startDate: string
  endDate: string
  fetchedAt: string
  rows: { code: string; name: string; quantity: string }[]
}

export const salesApi = {
  query: (accountId: number, startDate: string, endDate: string, signal: AbortSignal) =>
    http.post<SalesReport>(`/manyibao-accounts/${accountId}/sales/query`,
      { startDate, endDate }, { signal, timeout: 180000 }),
}
