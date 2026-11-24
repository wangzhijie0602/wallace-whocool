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
/** 合并所选主单的已知子单。日期筛选重新分页时，当前页可能只含其中一部分。 */
export function selectedDemandGroups(groups: DemandGroup[], retained: DemandGroup[], selected: Set<string>) {
  const selections = new Map(retained.filter(group => selected.has(group.key)).map(group => [group.key, group]))
  for (const group of groups) {
    if (!selected.has(group.key)) continue
    const previous = selections.get(group.key)
    const children = previous
      ? [...new Map([...previous.children, ...group.children].map(child => [child.id, child])).values()]
      : group.children
    selections.set(group.key, { ...group, children })
  }
  return [...selections.values()]
}

export function demandFormatLabel(group: DemandGroup): string {
  if (group.format === 'single') return '逐条配送'
  return group.orderNo.startsWith('YS') ? '司机送货单' : '合并要货'
}

/** 按完整来源单号及业务身份分组，保留 YS 单号的后缀。 */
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
