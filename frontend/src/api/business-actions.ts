import { http } from './http'

/** 当前用户在单个门店的操作快照。只有待确认状态允许提交决定。 */
export interface BusinessAction {
  id: string
  accountId: number
  username: string
  module: 'sales' | 'inventory' | 'scrap' | 'demand'
  operation: 'RENAME' | 'DISMISS' | 'RESTORE'
  targetId: string
  targetVersion: number
  period: string
  beforeValue: string
  afterValue: string
  state: 'PENDING' | 'CANCELLED' | 'EXECUTED' | 'EXPIRED' | 'STALE'
  createdAt: string
  expiresAt: string
  decidedAt: string | null
}

const root = (account: number) => `/manyibao-accounts/${account}/ai/actions`

/** 生成预览时提交原句，确认和取消只传不可修改的凭据编号。 */
export const businessActions = {
  preview: (account: number, command: string, useAi: boolean, signal: AbortSignal) =>
    http.post<BusinessAction>(root(account) + '/preview', { command, useAi }, { signal, timeout: 120000 }),
  decide: (account: number, id: string, choice: 'confirm' | 'cancel', signal: AbortSignal) =>
    http.post<BusinessAction>(`${root(account)}/${id}/${choice}`, null, { signal }),
  history: (account: number, signal: AbortSignal) => http.get<BusinessAction[]>(root(account), { signal }),
}
