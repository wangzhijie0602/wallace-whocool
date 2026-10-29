import type { DemandDelivery } from '../types/demand'

export type DemandFormat = 'merged' | 'single'
export interface DemandGroup {
  key: string
  orderNo: string
  format: DemandFormat
  info: DemandDelivery
  children: DemandDelivery[]
}
// 与 hls月盘相同：只有 YH 来源单按门店、来源单号、日期、供应商、业务类型合并。
export function groupDemand(rows: DemandDelivery[]): DemandGroup[] {
  const groups = new Map<string, DemandGroup>()
  for (const row of rows) {
    const merged = row.upBillNo.startsWith('YH')
    const orderNo = row.upBillNo || row.billNo
    const key = JSON.stringify([row.storeId, orderNo, row.deliverDate,
      row.supplierId || row.supplierName, row.billType, merged ? '' : row.id])
    let group = groups.get(key)
    if (!group) {
      group = { key, orderNo, format: merged ? 'merged' : 'single', info: row, children: [] }
      groups.set(key, group)
    }
    group.children.push(row)
  }
  // 规范化的 YYYY-MM-DD 日期可直接比较；同日保留原始顺序，分页追加后统一重排。
  return [...groups.values()].sort((a, b) => b.info.deliverDate.localeCompare(a.info.deliverDate))
}
