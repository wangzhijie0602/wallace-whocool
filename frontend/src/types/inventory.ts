export type Numeric = string | null
export interface InventoryInfo {
  remoteId: string
  storeId: string
  storeName: string
  orgCode: string
  busiDate: string
  billNo: string
  status: string
}
export interface InventoryDocument extends InventoryInfo {
  id: number
  accountId: number
  hasDetails: boolean
  fetchedAt: string
  ledgers: { id: string; name: string }[]
}
export interface InventoryMaterial {
  index: number
  code: string
  name: string
  unit: string
  factQty: Numeric
  theryQty: Numeric
  adjustedQty: Numeric
  accQty: Numeric
}
export interface InventorySnapshot {
  info: InventoryInfo
  rows: InventoryMaterial[]
}
export interface LedgerSummary {
  id: string
  accountId: number
  documentId: number
  version: number
  createdAt: string
  updatedAt: string
  name: string
  inventoryDate: string
  module: string
}
export interface InventoryLedger extends LedgerSummary {
  info: InventoryInfo
  period: string
  rows: {
    source: InventoryMaterial
    inputs: Record<string, Numeric>
    calculated: Record<string, Numeric>
    referencePrice?: Numeric
  }[]
}
export interface PageResult<T> {
  items: T[]
  total: number
  page: number
  size: number
}
export type LedgerInputs = Record<string, Record<string, Numeric>>
