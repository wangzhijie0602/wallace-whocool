import type { DemandDelivery } from '../types/demand'

export const demandReportPageSize = 13

export type DemandFormat = 'merged' | 'single'
export interface DemandGroup {
  key: string
  orderNo: string
  format: DemandFormat
  info: DemandDelivery
  children: DemandDelivery[]
}
export function selectedDemandGroups(groups: DemandGroup[], retained: DemandGroup[], selected: Set<string>) {
  return [...new Map([...retained, ...groups].map(group => [group.key, group])).values()]
    .filter(group => selected.has(group.key))
}

export function demandFormatLabel(group: DemandGroup): string {
  if (group.format === 'single') return '逐条配送'
  return group.orderNo.startsWith('YS') ? '司机送货单' : '合并要货'
}

// 按完整来源单号分组，保留 YS 单号的后缀。
export function groupDemand(rows: DemandDelivery[]): DemandGroup[] {
  const groups = new Map<string, DemandGroup>()
  for (const row of rows) {
    const merged = row.upBillNo.startsWith('YH') || row.upBillNo.startsWith('YS')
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
