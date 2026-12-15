import { http } from './http'
import { inventoryLedgerPath } from './inventory'

export type AnalysisKind = 'inventory' | 'marinade'

/** 统计由服务端生成。模型未启用或失败时，analysis 为空，notice 提供原因。 */
export interface AnalysisReport {
  facts: {
    topic: string
    period: string
    metrics: { label: string; value: number }[]
    details: string[]
  }
  analysis: string
  notice: string
  retryable: boolean
}

/** 仅提交保存记录的标识和版本。离开页面时取消等待，后端可能已向模型发出请求。 */
export async function analyzeRecord(kind: AnalysisKind, accountId: number, id: string, version: number, signal: AbortSignal) {
  const path = kind === 'inventory'
    ? inventoryLedgerPath(accountId, id)
    : `/manyibao-accounts/${accountId}/sales/marinade/${id}`
  const { data } = await http.post<AnalysisReport>(`${path}/analysis`, undefined, {
    params: { version }, signal, timeout: 55000,
  })
  return data
}
