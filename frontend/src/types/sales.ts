export interface SalesRow { code: string; name: string; quantity: string }
export interface SalesRecord { id: string; startDate: string; endDate: string; fetchedAt: string; lineCount: number; name: string; version: number }
export interface SalesReport {
  record: SalesRecord
  rows: SalesRow[]
  usage: {
    materials: { code: string; name: string; unit: string; quantity: string }[]
    details: { productCode: string; productName: string; salesQuantity: string; materialCode: string; materialName: string; unit: string; recipeQuantity: string; quantity: string }[]
    categories: { label: string; rows: SalesRow[] }[]
    issues: (SalesRow & { reason: string })[]
  }
  rawResponseJson: string
}
