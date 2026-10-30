export interface SalesRow { code: string; name: string; quantity: string }
export interface SalesRecord { id: string; startDate: string; endDate: string; fetchedAt: string; lineCount: number }
export interface SalesReport {
  record: SalesRecord
  rows: SalesRow[]
  usage: {
    materials: { code: string; name: string; unit: string; quantity: string }[]
    details: { productCode: string; productName: string; salesQuantity: string; materialCode: string; materialName: string; unit: string; recipeQuantity: string; quantity: string }[]
    categories: { label: string; rows: SalesRow[]; materials: SalesReport['usage']['materials']; details: SalesReport['usage']['details'] }[]
    issues: (SalesRow & { reason: string })[]
  }
  rawResponseJson: string
}
