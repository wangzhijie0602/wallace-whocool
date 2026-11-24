import { isAxiosError } from 'axios'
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
  /** 下载单张司机货单的原始 PDF。二进制响应模式下仍保留服务端的 JSON 错误文案。 */
  downloadDriverPdf: async (account: number, deliveryId: string, signal?: AbortSignal) => {
    try {
      return await http.post<Blob>(`/manyibao-accounts/${account}/demand/deliveries/${encodeURIComponent(deliveryId)}/pdf`,
        null, { responseType: 'blob', signal, timeout: 90000 })
    } catch (error) {
      if (isAxiosError(error) && error.response?.data instanceof Blob && error.response.data.type.includes('json')) {
        const body = await error.response.data.text()
        try {
          error.response.data = JSON.parse(body)
        } catch {
          // 无法解析时由调用方按通用接口错误展示。
        }
      }
      throw error
    }
  },
  query: (account: number, page: number, signal?: AbortSignal, month?: string | null, dateRange?: [string, string] | null) =>
    http.post<DemandPage>(`/manyibao-accounts/${account}/demand/query`, null, {
      params: { page, source: 'driver', month, startDate: dateRange?.[0], endDate: dateRange?.[1] }, signal, timeout: 90000,
    }),
}
