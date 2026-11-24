export interface ScrapBill {
  id: string
  storeId: string
  storeName: string
  billNo: string
  billDate: string
  status: string
  reason: string
  amount: string | null
}
export interface ScrapLine {
  id: string
  materialId: string
  code: string
  name: string
  unit: string
  quantity: string
  price: string | null
  amount: string | null
}
export interface ScrapGoods {
  materialId: string
  code: string
  name: string
  unit: string
  quantity: string
  amount: string | null
  missingAmountLines: number
}
export interface ScrapSavedRecord {
  id: number
  name: string
  version: number
  savedAt: string
  startDate: string
  endDate: string
  orderCount: number
  lineCount: number
  billDates: string[]
}

export interface ScrapSummary {
  billCount: number
  lineCount: number
  cachedCount: number
  fetchedCount: number
  goods: ScrapGoods[]
  sources: { info: ScrapBill; lines: ScrapLine[]; fetchedAt: string; previouslyCached: boolean }[]
}
