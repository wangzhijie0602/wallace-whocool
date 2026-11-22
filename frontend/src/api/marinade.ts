import { http } from './http'
import { backgroundPost } from './background-tasks'
import type { SalesReport, SalesRow } from '../types/sales'

export interface MarinadeDay {
  date: string
  cached: boolean
  quantities: string[] | null
}

export interface MarinadeReport {
  items: { name: string; unit: string; rule: string }[]
  days: MarinadeDay[]
  issues: { date: string; sale: SalesRow & { reason: string } }[]
  details: { date: string; ingredient: SalesReport['usage']['details'][number]; preparation: string; quantity: string; unit: string }[]
}

export interface MarinadeRecord {
  id: string
  startDate: string
  endDate: string
  savedAt: string
  lineCount: number
  name: string
  version: number
}

export interface SavedMarinadeReport { record: MarinadeRecord; report: MarinadeReport }

const endpoint = (accountId: number) => `/manyibao-accounts/${accountId}/sales/marinade`

/** 按门店提交包含首尾日期的腌制查询，服务端逐日获取销售并保存记录。 */
export function queryMarinade(accountId: number, startDate: string, endDate: string, signal: AbortSignal) {
  return backgroundPost<SavedMarinadeReport>(`${endpoint(accountId)}/query`, { startDate, endDate }, { signal })
}

export function listMarinadeRecords(accountId: number, page: number, signal: AbortSignal) {
  return http.get<{ items: MarinadeRecord[]; total: number; size: number }>(endpoint(accountId), { params: { page }, signal })
}

export function openMarinadeRecord(accountId: number, id: string, signal: AbortSignal) {
  return http.post<SavedMarinadeReport>(`${endpoint(accountId)}/${id}/open`, undefined, { signal })
}

export function renameMarinadeRecord(accountId: number, id: string, version: number, name: string) {
  return http.patch<MarinadeRecord>(`${endpoint(accountId)}/${id}/name`, { version, name })
}

export function deleteMarinadeRecord(accountId: number, id: string) {
  return http.delete<void>(`${endpoint(accountId)}/${id}`)
}
