import { demandApi } from '../api/demand'
import { scrapApi } from '../api/scrap'

/** 包含起止日的 YYYY-MM-DD 日期范围。 */
export type OrderDateRange = [string, string]

/** 未选日期时返回 null，月份转换为包含首尾日期的完整范围。 */
export function resolveOrderDateRange(value: string | OrderDateRange | null): OrderDateRange | null {
  return Array.isArray(value) ? value : orderMonthRange(value)
}

/** 返回指定月份的完整日期范围。未选择或月份无效时返回 null。 */
export function orderMonthRange(month: string | null): OrderDateRange | null {
  if (!month || !/^\d{4}-(0[1-9]|1[0-2])$/.test(month)) return null
  const end = new Date(month + '-01T00:00:00Z')
  end.setUTCMonth(end.getUTCMonth() + 1, 0)
  return [month + '-01', end.toISOString().slice(0, 10)]
}

const MAX_ORDER_COUNT = 15_000

/** 单据列表无法组成同一批完整结果时给出的用户提示。 */
export class OrderPageError extends Error {}

/** 校验列表分页连续、总数稳定且单据 ID 唯一，避免汇总或导入部分结果。 */
export function matchesOrderPage(
  data: { page: number; size: number; total: number; items: { id: string }[] },
  page: number, pageSize: number, previousTotal: number | undefined, known: Set<string>,
) {
  const pageIds = new Set(data.items.map(row => row.id))
  return data.page === page && data.size === pageSize && Number.isSafeInteger(data.total) && data.total >= 0
    && data.items.length === Math.min(pageSize, Math.max(0, data.total - (page - 1) * pageSize))
    && (previousTotal === undefined || previousTotal === data.total)
    && pageIds.size === data.items.length && [...pageIds].every(id => !known.has(id))
}

/** 按日期读完全部分页。空结果返回空数组，分页或日期不一致时抛出可重试的错误。 */
export async function fetchOrderIds(kind: 'demand' | 'scrap', accountId: number, range: OrderDateRange, signal: AbortSignal) {
  const ids = new Set<string>()
  const pageSize = kind === 'demand' ? 30 : 10
  const query = kind === 'demand' ? demandApi.query : scrapApi.query
  const [start, end] = range
  let total: number | undefined
  for (let page = 1; total === undefined || ids.size < total; page++) {
    signal.throwIfAborted()
    const { data } = await query(accountId, page, signal, null, range)
    signal.throwIfAborted()
    if (data.total > MAX_ORDER_COUNT || !matchesOrderPage(data, page, pageSize, total, ids)
      || data.items.some(row => {
        const date = 'deliverDate' in row ? row.deliverDate : row.billDate
        return date < start || date > end
      })) {
      throw new OrderPageError(`${kind === 'demand' ? '货单' : '报废单'}列表发生变化或分页不完整，请重新计算。`)
    }
    for (const row of data.items) ids.add(row.id)
    total = data.total
  }
  return [...ids]
}
