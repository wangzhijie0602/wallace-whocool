import { http } from './http'

/** 来源和数值按请求的门店顺序排列。缺失项不参与中位数，真实零值为字符串 0。 */
export interface StoreComparison {
  summary: {
    title: string
    sources: { id: string | null; salesId: string | null; items: number; note: string }[]
    excluded: number
    rows: {
      code: string
      name: string
      unit: string
      median: string
      coverage: number
      points: { value: string | null; delta: string | null }[]
    }[]
  }
  analysis: string
  notice: string
}

/** 只读同期已保存记录，不发送历史会话。进价仅在本次本地展示。 */
export async function compareStores(accounts: number[], module: string, start: string, end: string,
  explain: boolean, signal: AbortSignal) {
  return (await http.post<StoreComparison>('/ai/store-comparison', { accounts, module, start, end, explain },
    { signal, timeout: 120000 })).data
}
