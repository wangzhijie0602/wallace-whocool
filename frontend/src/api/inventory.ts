import { http } from './http'
import { backgroundPost } from './background-tasks'

import type {
  InventoryDocument,
  InventorySnapshot,
  InventoryLedger,
  LedgerSummary,
  PageResult,
  LedgerInputs,
} from '../types/inventory'
export type * from '../types/inventory'
const root = (account: number) => `/manyibao-accounts/${account}/inventory`
const options = (signal?: AbortSignal) => ({ signal, timeout: 90000 })
/** 台账保存和重命名提交读取时的版本，业务数量保留十进制字符串。 */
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
  detail: (account: number, document: number, signal?: AbortSignal) =>
    http.get<InventorySnapshot>(
      `${root(account)}/${document}`,
      options(signal),
    ),
  fetchDetail: (account: number, document: number, signal?: AbortSignal) =>
    backgroundPost<InventorySnapshot>(
      `${root(account)}/${document}/fetch`,
      null,
      { signal },
    ),
  createLedger: (account: number, document: number, signal?: AbortSignal) =>
    http.post<InventoryLedger>(
      `${root(account)}/${document}/ledgers`,
      null,
      options(signal),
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
    inputs: LedgerInputs,
    signal?: AbortSignal,
  ) =>
    http.put<InventoryLedger>(
      `${root(account)}/ledgers/${id}`,
      { version, inputs },
      options(signal),
    ),
}
