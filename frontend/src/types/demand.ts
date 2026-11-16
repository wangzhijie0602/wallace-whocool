export interface DemandDelivery {
  id: string
  storeId: string
  storeName: string
  billNo: string
  upBillNo: string
  deliverDate: string
  supplierId: string
  supplierName: string
  billType: string
}
export interface DemandPage {
  items: DemandDelivery[]
  total: number
  page: number
  size: number
}
export interface DemandLine {
  materialId?: string
  supplierName?: string
  deliveryBillNo?: string
  id: string
  code: string
  name: string
  specification: string
  unit: string
  quantity: string | null
  requireQty: string | null
  price: string | null
  amount: string | null
}
export interface DemandLedgerRow {
  purchaseDate: string
  productName: string
  specification: string
  quantity: string | null
  quantityUnit: string
  supplier: string
  phone: string
  batchNumber: string
  storageCondition: string
}

export interface DemandLedger {
  frozen: DemandLedgerRow[]
  dry: DemandLedgerRow[]
  unclassified: { materialId: string; productName: string; count: number; deliveryCode?: string }[]
}

export interface DemandSavedRecord {
  id: number
  name: string
  version: number
  savedAt: string
  startDate: string
  endDate: string
  orderCount: number
  lineCount: number
  deliveryDates: string[]
}

export interface DemandSnapshot {
  summary: DemandSummary
  ledger: DemandLedger
}

export interface DemandMapping {
  materialCode: string
  materialName: string
  standardUnit: string
  factor: string | null
  conversionUnit: string
  quantity: string | null
  status: string
  correction?: string
}
export interface DemandGoods {
  code: string
  name: string
  specification: string
  unit: string
  quantity: string | null
  missingQuantityLines: number
  mapping: DemandMapping
  price: string | null
  amount: string | null
  priceVaries: boolean
  unitPrice: string | null
}
export interface DemandStock {
  code: string
  name: string
  unit: string
  quantity: string | null
  issueLines: number
}
export interface DemandSource {
  info: DemandDelivery
  fetchedAt: string
  previouslyCached: boolean
  lines: DemandLine[]
}
export interface DemandSummary {
  orderCount: number
  deliveryCount: number
  lineCount: number
  cachedCount: number
  fetchedCount: number
  goods: DemandGoods[]
  stock: DemandStock[]
  sources: DemandSource[]
}
