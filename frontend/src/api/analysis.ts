import { http } from './http'
import { inventoryLedgerPath } from './inventory'

export type AnalysisKind = 'inventory' | 'marinade' | 'sales' | 'scrap' | 'demand' | 'correlation'

/** 统计由服务端生成。模型未启用或失败时，analysis 为空，notice 提供原因。 */
export interface AnalysisReport {
  conversationId: string
  facts: {
    topic: string
    period: string
    metrics: { label: string; value: number }[]
    details: string[]
    /** 仅跨月盘点分析包含此字段。 */
    review?: { basis: string; signals: string[]; checks: string[] }
  }
  /** 仅本次有查看单价权限的盘点、报废或进货终态返回，不进历史。 */
  amountReview?: string[]
  analysis: string
  notice: string
  retryable: boolean
}

interface StreamStart {
  conversationId: string
  requestId: string
  facts: AnalysisReport['facts']
}

// 字节块可能截断汉字或跨越多个事件。先增量解码，再按 SSE 空行分帧，忽略心跳注释。
async function* events(body: ReadableStream<Uint8Array>) {
  const reader = body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      const frames = buffer.split(/\r?\n\r?\n/)
      buffer = frames.pop() ?? ''
      for (const frame of frames) {
        const lines = frame.split(/\r?\n/)
        const name = lines.find(line => line.startsWith('event:'))?.slice(6).trim()
        const data = lines.filter(line => line.startsWith('data:')).map(line => line.slice(5)).join('\n')
        if (name && data) yield { name, data }
      }
    }
  } finally {
    await reader.cancel().catch(() => undefined)
    reader.releaseLock()
  }
}

/** 使用带 CSRF 的 POST 读取事件流。仅结束事件确认最终内容，中断时不自动重发模型请求。 */
export async function analyzeRecord(kind: AnalysisKind, accountId: number, id: string, version: number,
  signal: AbortSignal, progress: (report: AnalysisReport) => void, conversationId?: string) {
  const root = `/manyibao-accounts/${accountId}`
  const path = {
    correlation: `${inventoryLedgerPath(accountId, id)}/correlation`,
    inventory: inventoryLedgerPath(accountId, id),
    sales: `${root}/sales/${id}`,
    marinade: `${root}/sales/marinade/${id}`,
    demand: `${root}/demand/records/${id}`,
    scrap: `${root}/scrap/records/${id}`,
  }[kind]
  const { data } = await http.post<ReadableStream<Uint8Array>>(`${path}/analysis/stream`, undefined, {
    params: { version, conversationId }, signal, timeout: 55000, adapter: 'fetch', responseType: 'stream',
    headers: { Accept: 'text/event-stream, application/json' },
  })
  let current: AnalysisReport | undefined
  let cancelPath: string | undefined
  try {
    for await (const event of events(data)) {
      if (event.name === 'start') {
        const start: StreamStart = JSON.parse(event.data)
        const root = `/manyibao-accounts/${accountId}/ai/${kind}/conversations`
        cancelPath = `${root}/${encodeURIComponent(start.conversationId)}/streams/${encodeURIComponent(start.requestId)}/cancel`
        current = { conversationId: start.conversationId, facts: start.facts, analysis: '', notice: '', retryable: false }
        progress(current)
      } else if (event.name === 'delta' && current) {
        const delta: { text: string } = JSON.parse(event.data)
        current = { ...current, analysis: current.analysis + delta.text }
        progress(current)
      } else if (event.name === 'done' || event.name === 'error') {
        const result: AnalysisReport = JSON.parse(event.data)
        cancelPath = undefined
        return result
      }
    }
    throw new Error('分析连接已中断')
  } finally {
    // 取消请求使用独立信号。断网时依靠服务端心跳回收，无需重复发起取消。
    if (cancelPath) void http.post(cancelPath).catch(() => undefined)
  }
}
