import type { InventoryLedger, InventoryMaterial, Numeric } from '../types/inventory'
import { calculateInventoryRow, formatQuantity, inputColumns, ledgerColumns, parseQuantity } from './inventory-calculator'

export interface LedgerExportData {
  name: string
  username: string
  storeName: string
  orgCode: string
  inventoryDate: string
  period: string
  billNo: string
  unsaved: boolean
  rows: { source: InventoryMaterial; cells: Numeric[] }[]
}

// 异步导出前捕获全部物料和当前填写，不受页面搜索筛选影响。
export function captureLedgerExport(ledger: InventoryLedger, inputs: Record<string, Record<string, string>>, username: string, unsaved: boolean): LedgerExportData {
  return {
    name: ledger.name, username, storeName: ledger.info.storeName, orgCode: ledger.info.orgCode,
    inventoryDate: ledger.inventoryDate, period: ledger.period, billNo: ledger.info.billNo, unsaved,
    rows: ledger.rows.map(({ source, referencePrice }) => {
      const values: Record<string, string> = {}
      for (const column of inputColumns) {
        const value = formatQuantity(parseQuantity(inputs[source.index]?.[column] || ''))
        if (value !== null) values[column] = value
      }
      if (values.O == null && referencePrice != null) values.O = referencePrice
      const calculated = calculateInventoryRow(source, values)
      return { source: { ...source }, cells: ledgerColumns.map(([column]) => values[column] ?? calculated[column] ?? null) }
    }),
  }
}

export const rawHeaders = ['物料编码', '物料名称', '单位', '实盘数量', '理论数量', '调整数量', '累计数量']

export { exportLedgerExcel, exportLedgerPdf } from './inventory-export-reports'
