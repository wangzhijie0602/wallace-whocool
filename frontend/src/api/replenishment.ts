import { http } from './http'

/** 已授权销售与配送资料的快照。数量使用十进制字符串，日耗为空时须手填。 */
export interface Basis {
  fingerprint: string
  period: string
  days: number
  issues: number
  categories: number
  items: {
    code: string
    name: string
    unit: string
    daily: string | null
    packs: { code: string; unit: string; size: string }[]
  }[]
}

/** 空字符串仅用于编辑。提交时转为 null，避免将未知库存算作零。 */
export interface Draft {
  code: string
  pack: string
  daily: string
  safety: string
  stock: string
  transit: string
  life: string
}

/** 整包数为 null 时不能给出建议，字符串 0 表示无需补货。 */
export interface Plan {
  lines: {
    code: string
    expected: string | null
    gap: string | null
    packs: string | null
    quantity: string | null
    warnings: string[]
  }[]
  analysis: string
  notice: string
}

const path = (account: number, id: string) => `/manyibao-accounts/${account}/sales/${encodeURIComponent(id)}/replenishment`

/** 获取同店销售记录的配方耗用和可用配送规格，不触发外部调用。 */
export async function loadBasis(account: number, id: string, signal: AbortSignal) {
  return (await http.get<Basis>(path(account, id), { signal })).data
}

/** 同一快照下重新试算，只有显式请求解读时才允许调用模型。 */
export async function previewPlan(account: number, id: string, fingerprint: string, cycle: number,
  drafts: Draft[], explain: boolean, signal: AbortSignal) {
  const rows = drafts.map(row => ({
    code: row.code, pack: row.pack || null, daily: row.daily || null, stock: row.stock || null,
    transit: row.transit || null, safety: row.safety || null, life: row.life ? Number(row.life) : null,
  }))
  return (await http.post<Plan>(path(account, id), { fingerprint, cycle, rows, explain }, { signal, timeout: 120000 })).data
}
