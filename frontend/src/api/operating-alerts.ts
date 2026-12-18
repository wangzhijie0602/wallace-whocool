import { http } from './http'

/** 过往进价证据不存价格，报废率附带同期销售记录。 */
interface Source {
  id: string
  start: string
  end: string
  salesId: string | null
  value: string | null
}

/** fresh 为 false 时仅代表上次判断，当前资料不足以认定恢复。 */
export interface OperatingAlert {
  id: string
  version: number
  state: 'ACTIVE' | 'DISMISSED' | 'RECOVERED'
  direction: 'HIGH' | 'LOW' | 'NORMAL'
  firstDay: string
  fresh: boolean
  check: string
  evidence: { name: string; code: string; unit: string; baseline: string | null; current: Source; history: Source[] }
}

/** 仅包含已授权指标，样本数不含本期。 */
export interface AlertSection {
  module: string
  title: string
  rule: string
  latest: string | null
  samples: number
  comparable: number
  currentItems: number
  alerts: OperatingAlert[]
}

const root = (account: number) => `/manyibao-accounts/${account}/ai/alerts`

/** 扫描本店已结束的记录并合并预警，无模型调用。 */
export async function scanAlerts(account: number, signal: AbortSignal) {
  return (await http.post<AlertSection[]>(root(account) + '/scan', null, { signal, timeout: 120000 })).data
}

/** 按所见版本标记或撤销误报。 */
export async function updateAlert(account: number, alert: OperatingAlert, dismiss: boolean, signal: AbortSignal) {
  await http.post(`${root(account)}/${alert.id}/feedback`, null, { signal, params: { version: alert.version, dismiss } })
}

/** 仅解读指定版本的待核查预警。 */
export async function explainAlert(account: number, alert: OperatingAlert, signal: AbortSignal) {
  return (await http.post<{ analysis: string; notice: string }>(`${root(account)}/${alert.id}/explain`,
    null, { signal, params: { version: alert.version }, timeout: 120000 })).data
}
