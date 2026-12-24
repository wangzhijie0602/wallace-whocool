import type { AxiosResponse } from 'axios'

const offlineInterval = 1500
// 服务端通知队列满时允许丢弃刷新提示，连接正常也需要低频补查。
const safetyInterval = 15000
const burstDelay = 40

type Result = AxiosResponse<unknown>
type Listener = { resolve: (response: Result) => void; reject: (reason: unknown) => void }
type Pending = {
  controller: AbortController
  listeners: Set<Listener>
  timer?: ReturnType<typeof setTimeout>
  reading: boolean
  notified: boolean
}

/** 同一登录会话按回执共享读取，终态不缓存。SSE 仅提示重新鉴权查询，不传输业务数据。 */
export function createTaskResults(read: (id: string, signal: AbortSignal) => Promise<Result>) {
  const pending = new Map<string, Pending>()
  let connected = false

  function remove(id: string, task: Pending) {
    pending.delete(id)
    clearTimeout(task.timer)
  }

  function schedule(id: string, task: Pending, delay: number) {
    clearTimeout(task.timer)
    task.timer = setTimeout(() => void check(id, task), delay)
  }

  async function check(id: string, task: Pending) {
    task.reading = true
    task.notified = false
    const { signal } = task.controller
    try {
      const response = await read(id, signal)
      if (signal.aborted) return
      if (response.status === 202) {
        // 查询在途时收到的终态提示可能比旧的 202 先到，合并为一次尾随查询。
        task.reading = false
        schedule(id, task, task.notified ? burstDelay : connected ? safetyInterval : offlineInterval)
        return
      }
      remove(id, task)
      task.listeners.forEach(listener => listener.resolve(response))
    } catch (error) {
      if (signal.aborted) return
      remove(id, task)
      task.listeners.forEach(listener => listener.reject(error))
    }
  }

  /** 一个页面离开只撤销自己的等待，最后一个等待者退出才取消 GET，后台任务继续。 */
  function wait<T>(id: string, signal?: AbortSignal): Promise<AxiosResponse<T>> {
    return new Promise((resolve, reject) => {
      signal?.throwIfAborted()
      let task = pending.get(id)
      if (!task) {
        task = { controller: new AbortController(), listeners: new Set(), reading: false, notified: false }
        pending.set(id, task)
      }
      const current = task
      const cancel = () => {
        current.listeners.delete(listener)
        if (!current.listeners.size) {
          remove(id, current)
          current.controller.abort()
        }
        reject(signal?.reason)
      }
      const listener: Listener = {
        resolve(response) {
          signal?.removeEventListener('abort', cancel)
          resolve(response as AxiosResponse<T>)
        },
        reject(error) {
          signal?.removeEventListener('abort', cancel)
          reject(error)
        },
      }
      current.listeners.add(listener)
      signal?.addEventListener('abort', cancel, { once: true })
      // 提交响应抵达前可能已经发出了完成事件，注册后立即补查一次。
      if (current.listeners.size === 1) void check(id, current)
    })
  }

  function notify() {
    pending.forEach((task, id) => {
      if (task.notified) return
      task.notified = true
      if (!task.reading) schedule(id, task, burstDelay)
    })
  }

  function setConnected(online: boolean) {
    if (online === connected) return
    connected = online
    if (online) notify()
    else pending.forEach((task, id) => {
      if (!task.reading && !task.notified) schedule(id, task, offlineInterval)
    })
  }

  function reset() {
    connected = false
    pending.forEach((task, id) => {
      remove(id, task)
      task.controller.abort()
      task.listeners.forEach(listener => listener.reject(task.controller.signal.reason))
    })
  }

  return { wait, notify, setConnected, reset }
}
