import { http } from './http'
import { backgroundPost, receiptId } from './background-tasks'

import type {
  InventoryDocument,
  InventorySnapshot,
  InventoryLedger,
  LedgerSummary,
  PageResult,
  LedgerChanges,
} from '../types/inventory'
export type * from '../types/inventory'
const root = (account: number) => `/manyibao-accounts/${account}/inventory`
/** 台账保存接口路径，供普通保存和关闭页面时的补传使用。 */
export const inventoryLedgerPath = (account: number, id: string) => `${root(account)}/ledgers/${id}`
const options = (signal?: AbortSignal) => ({ signal, timeout: 90000 })

/** 确保盘点明细已缓存，再生成独立台账。返回实际台账提醒 ID 供结果展示后确认已读。 */
export async function createLedgerFromDocument(
  account: number, document: Pick<InventoryDocument, 'id' | 'hasDetails'>, signal: AbortSignal, noticeId?: string,
) {
  const receipt = document.hasDetails ? undefined : await inventoryApi.fetchDetail(account, document.id, signal)
  const taskId = noticeId ?? (receipt && receiptId(receipt))
  if (signal.aborted) throw signal.reason
  document.hasDetails = true
  const response = await inventoryApi.createLedger(account, document.id, signal, taskId)
  // 旧服务端未返回台账回执时，继续使用获取明细的任务 ID。
  return { ledger: response.data, noticeId: receiptId(response) ?? taskId }
}
/** 台账保存和重命名提交读取时的版本，手填数量和逐行备注一并保存。业务数量保留十进制字符串。 */
export const inventoryApi = {
  query: (account: number, page = 1, signal?: AbortSignal) =>
    backgroundPost<PageResult<InventoryDocument>>(`${root(account)}/query`, null, {
      signal,
      params: { page },
    }),
  list: (account: number, page = 1, signal?: AbortSignal) =>
    http.get<PageResult<InventoryDocument>>(root(account), {
      ...options(signal),
      params: { page, size: 10 },
    }),
  sync: (account: number, signal?: AbortSignal) =>
    backgroundPost<InventoryDocument[]>(
      `${root(account)}/sync`,
      null,
      { signal },
    ),
  /** 仅读取已获取的盘点明细，适用于系统消息直达。 */
  detail: (account: number, document: number, signal?: AbortSignal) =>
    http.get<InventorySnapshot>(`${root(account)}/${document}`, options(signal)),
  fetchDetail: (account: number, document: number, signal?: AbortSignal) =>
    backgroundPost<InventorySnapshot>(
      `${root(account)}/${document}/fetch`,
      null,
      { signal },
    ),
  createLedger: (account: number, document: number, signal?: AbortSignal, taskId?: string) =>
    http.post<InventoryLedger>(
      `${root(account)}/${document}/ledgers`,
      null,
      { ...options(signal), params: { taskId } },
    ),
  ledgers: (account: number, page = 1, signal?: AbortSignal) =>
    http.get<PageResult<LedgerSummary>>(`${root(account)}/ledgers`, {
      ...options(signal),
      params: { page, size: 10 },
    }),
  ledger: (account: number, id: string, signal?: AbortSignal) =>
    http.get<InventoryLedger>(
      `${root(account)}/ledgers/${id}`,
      options(signal),
    ),
  rename: (account: number, id: string, version: number, name: string) =>
    http.patch<LedgerSummary>(`${root(account)}/ledgers/${id}/name`, { version, name }),
  deleteLedger: (account: number, id: string, version: number) =>
    http.delete<void>(`${root(account)}/ledgers/${id}`, { params: { version } }),
  save: (
    account: number,
    id: string,
    version: number,
    changes: LedgerChanges,
    signal?: AbortSignal,
  ) =>
    http.put<InventoryLedger>(
      inventoryLedgerPath(account, id),
      { version, ...changes },
      options(signal),
    ),
}
