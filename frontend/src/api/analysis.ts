import { http } from './http'
import { inventoryLedgerPath } from './inventory'

export type AnalysisKind = 'inventory' | 'marinade'

/** 统计由服务端生成。模型未启用或失败时，analysis 为空，notice 提供原因。 */
export interface AnalysisReport {
  conversationId: string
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

/** 提供会话标识时沿用同一记录的历史上下文，否则新建会话。离开页面时取消等待，后端可能已向模型发出请求。 */
export async function analyzeRecord(kind: AnalysisKind, accountId: number, id: string, version: number,
  signal: AbortSignal, conversationId?: string) {
  const path = kind === 'inventory'
    ? inventoryLedgerPath(accountId, id)
    : `/manyibao-accounts/${accountId}/sales/marinade/${id}`
  const { data } = await http.post<AnalysisReport>(`${path}/analysis`, undefined, {
    params: { version, conversationId }, signal, timeout: 55000,
  })
  return data
}
