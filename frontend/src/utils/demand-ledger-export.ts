import type { DemandLedger, DemandLedgerRow } from '../types/demand'
import { demandReportPageSize } from './demand'
import { download, excelQuantity } from './demand-export'

const headers = ['进货日期', '产品名称', '规格', '数量', '供应商', '联系电话', '生产日期或批号', '保质期限', '保存条件', '验收情况', '验收人']
const widths = [10.63, 16.63, 12.54, 9.43, 14.61, 12.43, 25.08, 15.54, 9.81, 9.93, 11.99]
const isoDate = /^(\d{4})-(\d{2})-(\d{2})$/

export type LedgerDownload = 'frozen' | 'dry' | 'zip'

function dateLabel(value: string) {
  const date = isoDate.exec(value)
  return date ? [Number(date[1]) % 100, Number(date[2]), Number(date[3])].join('.') : value
}

function sheetName(date: string, names: Set<string>) {
  const base = (date.replace(/[*/:\\?\[\]]/g, '-').slice(0, 31).replace(/^'+|'+$/g, '') || '台账')
  let name = base
  for (let index = 2; names.has(name.toLowerCase()) || name.toLowerCase() === 'history'; index++) {
    const suffix = '_' + index
    name = base.slice(0, 31 - suffix.length) + suffix
  }
  names.add(name.toLowerCase())
  return name
}

async function ledgerWorkbook(rows: DemandLedgerRow[], category: '冻货' | '干货', inspector: string) {
  const { default: ExcelJS } = await import('exceljs')
  const workbook = new ExcelJS.Workbook()
  workbook.creator = 'Wallace WhoCool'
  workbook.title = category
  const usedNames = new Set<string>()
  const edge = { style: 'thin' as const }
  const border = { top: edge, left: edge, bottom: edge, right: edge }
  for (let start = 0; start < Math.max(1, rows.length); start += demandReportPageSize) {
    const page = rows.slice(start, start + demandReportPageSize)
    const title = page[0] ? dateLabel(page[0].purchaseDate) : category
    const sheet = workbook.addWorksheet(sheetName(title, usedNames))
    sheet.columns = headers.map((header, index) => ({ header, width: widths[index] }))
    for (const entry of page) {
      const quantity = entry.quantity === null ? null
        : entry.quantityUnit ? `${entry.quantity}${entry.quantityUnit}` : excelQuantity(entry.quantity)
      sheet.addRow([dateLabel(entry.purchaseDate), entry.productName, entry.specification,
        quantity, entry.supplier, entry.phone, entry.batchNumber,
        '1年', entry.storageCondition, '正常', inspector].map(value => value === '' ? null : value))
    }
    sheet.eachRow((row, index) => {
      row.height = index === 1 ? 38.25 : 32
      row.eachCell({ includeEmpty: true }, cell => {
        cell.font = index === 1 ? { bold: true, size: 11 } : { size: 10, color: { argb: 'FFFF0000' } }
        cell.alignment = { horizontal: 'center', vertical: 'middle', wrapText: true }
        cell.border = border
        if (index > 1 && typeof cell.value === 'string') cell.numFmt = '@'
      })
    })
  }
  return workbook.xlsx.writeBuffer()
}

export async function exportDemandLedger(ledger: DemandLedger, inspector: string, format: LedgerDownload, deliveryDates: string[]) {
  const dates = deliveryDates.filter(date => isoDate.test(date)).sort()
  const first = dates[0], last = dates.at(-1)
  const shortDate = (date: string) => date.slice(2).replaceAll('-', '')
  let prefix = first ? shortDate(first) : ''
  if (last && first !== last) prefix += `-${shortDate(last)}`
  const workbookName = (category: string) => `${prefix}${category}.xlsx`
  const name = inspector.trim()
  if (format !== 'zip') {
    const category = format === 'frozen' ? '冻货' : '干货'
    const buffer = await ledgerWorkbook(ledger[format], category, name)
    download(new Blob([new Uint8Array(buffer)], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), workbookName(category))
    return
  }

  const { default: JSZip } = await import('jszip')
  const zip = new JSZip()
  zip.file(workbookName('冻货'), new Uint8Array(await ledgerWorkbook(ledger.frozen, '冻货', name)))
  zip.file(workbookName('干货'), new Uint8Array(await ledgerWorkbook(ledger.dry, '干货', name)))
  download(await zip.generateAsync({ type: 'blob' }), `${prefix}进货台账.zip`)
}
