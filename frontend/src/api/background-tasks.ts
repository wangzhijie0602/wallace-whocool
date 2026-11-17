import type { AxiosRequestConfig } from 'axios'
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
const endpoint = '/background-tasks'
const apiRoot = (import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, '')

export const backgroundTasks = {
  list: (signal: AbortSignal) => http.get<TaskNotice[]>(endpoint, { signal }),
  subscribe: () => new EventSource(`${apiRoot}${endpoint}/events`, { withCredentials: true }),
  read: (id: string, signal: AbortSignal) => http.post(`${endpoint}/${id}/read`, null, { signal }),
  result: <T>(id: string, signal?: AbortSignal) => http.get<T>(`${endpoint}/${id}/result`, { signal }),
}

type BackgroundRequest = Pick<AxiosRequestConfig, 'timeout' | 'params'> & { signal?: AbortSignal }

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
    return result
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
