import { isAxiosError, type AxiosRequestConfig, type AxiosResponse } from 'axios'
import { nextTick } from 'vue'
import { http } from './http'

export const taskLabels = {
  DEMAND_SUMMARY: '要货汇总',
  DEMAND_LEDGER: '进货台账',
  SALES: '销售查询',
  MARINADE: '腌制消耗',
  INVENTORY_PAGE: '获取盘点单',
  INVENTORY_SYNC: '同步盘点单',
  INVENTORY_DETAIL: '获取盘点明细',
  SCRAP_SUMMARY: '报废汇总',
} as const

export interface TaskNotice {
  id: string
  accountId: number
  kind: keyof typeof taskLabels
  status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'
  createdAt: string
  finishedAt: string | null
  unread: boolean
  error: string | null
  documentId?: number
}

export const taskChangedEvent = 'background-tasks:changed'
export const taskReadEvent = 'background-tasks:read'
const endpoint = '/background-tasks'
const apiRoot = (import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, '')

export const backgroundTasks = {
  list: (signal: AbortSignal) => http.get<TaskNotice[]>(endpoint, { signal }),
  subscribe: () => new EventSource(`${apiRoot}${endpoint}/events`, { withCredentials: true }),
  read: (id: string) => http.post(`${endpoint}/${id}/read`, null),
  result: <T>(id: string, signal?: AbortSignal) => http.get<T>(`${endpoint}/${id}/result`, { signal }),
}

type BackgroundRequest = Pick<AxiosRequestConfig, 'timeout' | 'params'> & { signal?: AbortSignal }
type TaskReceipt = Pick<AxiosResponse, 'headers'> & { taskId?: string }

export function receiptId(result: TaskReceipt): string | undefined {
  return result.taskId || result.headers['x-background-task'] || undefined
}

export function acknowledgeTaskError(error: unknown, signal: AbortSignal, isOpen?: () => boolean) {
  if (isAxiosError(error) && error.response) acknowledgeViewed(error.response, signal, isOpen)
}

export function acknowledgeViewed(receipt: TaskReceipt | string | undefined, signal: AbortSignal, isOpen = () => true) {
  const id = typeof receipt === 'string' || receipt === undefined ? receipt : receiptId(receipt)
  if (!id) return
  const afterRender = async () => {
    await nextTick()
    if (signal.aborted || !isOpen()) return
    if (document.hidden) {
      document.addEventListener('visibilitychange', afterRender, { once: true, signal })
      return
    }
    try {
      await backgroundTasks.read(id)
      window.dispatchEvent(new CustomEvent(taskReadEvent, { detail: id }))
    } catch {
      // 已读写入失败时保留提醒，用户仍能重新打开结果。
    }
  }
  void afterRender()
}

export async function backgroundPost<T>(url: string, data: unknown, config: BackgroundRequest = {}) {
  const response = await http.post<T | { taskId: string }>(url, data, {
    ...config, headers: { Prefer: 'respond-async' },
  })
  if (response.status !== 202) return { ...response, data: response.data as T }
  const { taskId } = response.data as { taskId: string }
  window.dispatchEvent(new Event(taskChangedEvent))
  const signal = config.signal

  for (;;) {
    await waitForPoll(signal)
    const result = await backgroundTasks.result<T>(taskId, signal)
    if (result.status === 202) continue
    window.dispatchEvent(new Event(taskChangedEvent))
    return { ...result, taskId }
  }
}

function waitForPoll(signal?: AbortSignal) {
  return new Promise<void>((resolve, reject) => {
    if (signal?.aborted) {
      reject(signal.reason)
      return
    }
    const abort = () => {
      window.clearTimeout(timer)
      reject(signal?.reason)
    }
    const timer = window.setTimeout(() => {
      signal?.removeEventListener('abort', abort)
      resolve()
    }, 1500)
    signal?.addEventListener('abort', abort, { once: true })
  })
}
