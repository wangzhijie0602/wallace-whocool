import { http } from './http'
import type { AnalysisKind, AnalysisReport } from './analysis'
import { inventoryApi, type PageResult } from './inventory'
import { demandApi } from './demand'
import { scrapApi } from './scrap'
import { salesApi } from './sales'
import { listMarinadeRecords } from './marinade'

export interface AnalysisSource {
  id: string
  name: string
  version: number
  period: string
}

export type TurnStatus = 'RUNNING' | 'SUCCEEDED' | 'LOCAL' | 'FAILED' | 'CANCELLED'

export interface Conversation {
  id: string
  recordId: string
  version: number
  topic: string
  period: string
  status: TurnStatus
  updatedAt: string
}

export interface Turn {
  question: string
  answer: string
  status: TurnStatus
  createdAt: string
}

export interface ConversationDetail {
  facts: AnalysisReport['facts']
  messages: PageResult<Turn>
}

const root = (account: number, kind: AnalysisKind) => `/manyibao-accounts/${account}/ai/${kind}/conversations`

// 与台账的默认销售导入区间一致，先取月初再跨月，避免月末日期溢出。
function correlationPeriod(date: string) {
  const start = new Date(`${date.slice(0, 7)}-01T00:00:00Z`)
  start.setUTCMonth(start.getUTCMonth() + 1)
  return `来源 ${date} · 对照 ${start.toISOString().slice(0, 7)}`
}

/** 只读取已保存的记录列表，不重新同步上游数据。 */
export async function analysisSources(account: number, kind: AnalysisKind, page: number, signal: AbortSignal) {
  if (kind === 'inventory' || kind === 'correlation') {
    const { data } = await inventoryApi.ledgers(account, page, signal)
    return { ...data, items: data.items.map(({ id, name, version, inventoryDate }) =>
      ({ id, name, version, period: kind === 'correlation' ? correlationPeriod(inventoryDate) : inventoryDate })) }
  }
  if (kind === 'scrap' || kind === 'demand') {
    // 报废和要货快照使用数字主键，会话接口统一以字符串标识来源。
    const records = kind === 'demand' ? demandApi.records : scrapApi.records
    const { data } = await records(account, page, signal)
    return { ...data, items: data.items.map(({ id, name, version, startDate, endDate }) =>
      ({ id: String(id), name, version, period: startDate === endDate ? startDate : `${startDate} 至 ${endDate}` })) }
  }
  const { data } = kind === 'sales' ? await salesApi.list(account, page, signal)
    : await listMarinadeRecords(account, page, signal)
  return { ...data, items: data.items.map(({ id, name, version, startDate, endDate }) =>
    ({ id, name, version, period: startDate === endDate ? startDate : `${startDate} 至 ${endDate}` })) }
}

/** 按当前账号、模块读取最近活动的会话。 */
export async function listConversations(account: number, kind: AnalysisKind, page: number, signal: AbortSignal) {
  return (await http.get<PageResult<Conversation>>(root(account, kind), { params: { page, size: 10 }, signal })).data
}

/** 读取历史统计快照和问答，最新一轮在前。 */
export async function readConversation(account: number, kind: AnalysisKind, id: string, page: number, signal: AbortSignal) {
  return (await http.get<ConversationDetail>(`${root(account, kind)}/${encodeURIComponent(id)}`,
    { params: { page, size: 5 }, signal })).data
}

/** 只删除指定会话及其问答，原始业务记录不变。 */
export function deleteConversation(account: number, kind: AnalysisKind, id: string, signal: AbortSignal) {
  return http.delete<void>(`${root(account, kind)}/${encodeURIComponent(id)}`, { signal })
}
