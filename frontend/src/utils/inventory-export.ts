import type { InventoryLedger, InventoryMaterial, Numeric } from '../types/inventory'
import { calculateInventoryRow, formatQuantity, inputColumns, parseQuantity, visibleLedgerColumns } from './inventory-calculator'

export interface LedgerExportData {
  name: string
  username: string
  storeName: string
  orgCode: string
  inventoryDate: string
  period: string
  billNo: string
  unsaved: boolean
  columns: ReturnType<typeof visibleLedgerColumns>
  rows: { source: InventoryMaterial; cells: Numeric[] }[]
}

/** 捕获完整台账及当前手填值，包含未保存输入，并按导出权限选择显示列。 */
export function captureLedgerExport(ledger: InventoryLedger, inputs: Record<string, Record<string, string>>, username: string, unsaved: boolean, showPrices: boolean): LedgerExportData {
  const columns = visibleLedgerColumns(showPrices)
  return {
    name: ledger.name, username, storeName: ledger.info.storeName, orgCode: ledger.info.orgCode,
    inventoryDate: ledger.inventoryDate, period: ledger.period, billNo: ledger.info.billNo, unsaved, columns,
    rows: ledger.rows.map(({ source, referencePrice }) => {
      const values: Record<string, string> = {}
      for (const column of inputColumns) {
        if (column === 'O' && !showPrices) continue
        const value = formatQuantity(parseQuantity(inputs[source.index]?.[column] || ''))
        if (value !== null) values[column] = value
      }
      if (showPrices && values.O == null && referencePrice != null) values.O = referencePrice
      const calculated = calculateInventoryRow(source, values)
      return {
        source: { ...source },
        cells: columns.map(([column]) => column === 'remark'
          ? inputs[source.index]?.remark || null
          : values[column] ?? calculated[column] ?? null),
      }
    }),
  }
}


export { exportLedgerExcel, exportLedgerPdf } from './inventory-export-reports'
