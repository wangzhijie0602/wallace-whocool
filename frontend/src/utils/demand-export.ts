import type { DemandSummary } from '../types/demand'
import { formatAmount, formatUnitPrice } from './demand-price'
import type { Content, TableCell, TDocumentDefinitions } from 'pdfmake/interfaces'

type ExportCell = string | number
type Report = { title: string; headers: string[]; widths: number[]; align: ('left' | 'center' | 'right')[]; rows: ExportCell[][] }
const quantity = (value: string | null) => value === null ? '-' : value.replace(/(\.\d*?[1-9])0+$|\.0+$/, '$1')
const correction = (value: string) => value.split('；').map(part => part.replace(/^按包装规格还原[：:]\s*/, '')).join('；')

/** 超出 Excel 数值精度的数量按文本导出，避免改变原始数字。 */
export function excelQuantity(value: string | null): ExportCell {
  if (value === null) return '-'
  const digits = value.replace(/^[+-]/, '').replace('.', '').replace(/^0+/, '').length
  return digits <= 15 ? Number(value) : value
}

function reports(summary: DemandSummary, excel: boolean, showPrices: boolean): Report[] {
  const numeric = excel ? excelQuantity : quantity
  const amount = (value: string | null) => value === null ? '-' : numeric(formatAmount(value))
  const reports: Report[] = [
    { title: '货物汇总', headers: ['配送编码', '货物名称', '规格', '配送数量', '配送单位', '数量', '单价'],
      widths: [15, 33, 48, 16, 15, 29, 26], align: ['center', 'left', 'left', 'right', 'center', 'right', 'right'],
      rows: summary.goods.map(row => [row.code, row.name, row.specification || '—', numeric(row.quantity), row.unit || '—',
        (row.mapping.quantity === null ? '-' : `${quantity(row.mapping.quantity)} ${row.mapping.standardUnit}`)
          + (row.mapping.correction ? `\n${correction(row.mapping.correction)}` : ''), row.unitPrice == null ? '-' : `${formatUnitPrice(row.unitPrice)} 元/${row.mapping.standardUnit}`]) },
    { title: '明细', headers: ['货单 / 配送单', '配送日期', '货物编码', '货物名称', '配送数量', '单位', '配送单价', '金额（元）'],
      widths: [35, 18, 16, 48, 16, 12, 26, 20], align: ['left', 'center', 'center', 'left', 'right', 'center', 'right', 'right'],
      rows: summary.sources.flatMap(({ info, lines }) => lines.map(line => [
        line.deliveryBillNo ? `${info.billNo}\n${line.deliveryBillNo}`
          : info.upBillNo && info.upBillNo !== info.billNo ? `${info.upBillNo}\n${info.billNo}` : info.billNo,
        info.deliverDate, line.code, line.name, numeric(line.quantity), line.unit || '—', numeric(line.price), amount(line.amount)])) },
  ]
  if (showPrices) return reports
  return reports.map(({ title, headers, widths, align, rows }) => ({
    title, headers: headers.slice(0, 6), widths: widths.slice(0, 6),
    align: align.slice(0, 6), rows: rows.map(row => row.slice(0, 6)),
  }))
}

export function download(blob: Blob, name: string) {
  const url = URL.createObjectURL(blob), link = document.createElement('a')
  link.href = url; link.download = name
  document.body.append(link); link.click(); link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 60000)
}
const filename = () => `货物汇总_${new Date().toISOString().replace(/[:.]/g, '-')}`

export async function exportDemandExcel(summary: DemandSummary, showPrices: boolean) {
  const { default: ExcelJS } = await import('exceljs')
  const workbook = new ExcelJS.Workbook()
  workbook.creator = 'Wallace WhoCool'; workbook.title = '货物汇总'
  for (const report of reports(summary, true, showPrices)) {
    const sheet = workbook.addWorksheet(report.title, { views: [{ state: 'frozen', ySplit: 1 }] })
    sheet.columns = report.headers.map((header, index) => ({ header, width: report.widths[index] }))
    sheet.addRows(report.rows)
    sheet.autoFilter = `A1:${String.fromCharCode(64 + report.headers.length)}${Math.max(1, sheet.rowCount)}`
    if (showPrices && report.title === '货物汇总') summary.goods.forEach((row, index) => {
      if (row.priceVaries && row.unitPrice != null) {
        sheet.getCell(index + 2, 7).note = '加权均价：汇总金额除以换算后的标准数量。'
      }
    })
    sheet.pageSetup = { paperSize: 9, orientation: 'landscape', fitToPage: true, fitToWidth: 1, fitToHeight: 0, printTitlesRow: '1:1' }
    sheet.headerFooter.oddFooter = '&R第 &P 页 / 共 &N 页'
    sheet.eachRow((row, rowIndex) => {
      let height = 28
      row.eachCell((cell, column) => {
        const text = String(cell.value ?? '')
        const lines = text.split('\n').reduce((total, line) => total + Math.max(1, Math.ceil([...line].reduce((size, char) => size + (char.charCodeAt(0) > 255 ? 2 : 1), 0) / (report.widths[column - 1]! - 2))), 0)
        height = Math.max(height, lines * 15 + 10)
        cell.font = { name: 'Microsoft YaHei', size: 10, bold: rowIndex === 1, color: { argb: rowIndex === 1 ? 'FFFFFFFF' : 'FF273D36' } }
        cell.alignment = { vertical: 'middle', horizontal: report.align[column - 1], wrapText: true }
        cell.numFmt = typeof cell.value === 'string' ? '@' : column === 8 ? '0.00' : '0.########'
        cell.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: rowIndex === 1 ? 'FF25675A' : rowIndex % 2 ? 'FFF0F5F1' : 'FFFFFFFF' } }
      })
      row.height = height
    })
  }
  const buffer = await workbook.xlsx.writeBuffer()
  download(new Blob([new Uint8Array(buffer)], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), filename() + '.xlsx')
}

export async function exportDemandPdf(summary: DemandSummary, showPrices: boolean) {
  const { default: pdfMake } = await import('pdfmake/build/pdfmake')
  const font = new URL(`${import.meta.env.BASE_URL}fonts/NotoSansCJKsc-Regular.otf`, location.origin).href
  pdfMake.addFonts({ NotoCJK: { normal: font, bold: font, italics: font, bolditalics: font } })
  const content: Content[] = reports(summary, false, showPrices).flatMap((report, index): Content[] => {
    const available = 841.89 - 48 - report.headers.length * 8 - (report.headers.length + 1) * .4
    const weight = report.widths.reduce((sum, width) => sum + width, 0)
    return [
      { text: report.title, fontSize: 15, margin: [0, 0, 0, 12], ...(index ? { pageBreak: 'before' as const } : {}) },
      { table: { headerRows: 1, widths: report.widths.map(width => width / weight * available),
        body: [report.headers.map((text, column): TableCell => ({ text, fillColor: '#25675a', color: '#ffffff', alignment: report.align[column] })),
          ...report.rows.map((row, rowIndex) => row.map((text, column): TableCell => {
            const goods = summary.goods[rowIndex]
            const weighted = index === 0 && column === 6 && goods?.priceVaries && goods.unitPrice != null
            return {
              text: String(text) + (weighted ? '\n加权均价' : ''),
              alignment: report.align[column],
              fillColor: rowIndex % 2 ? '#f0f5f1' : '#ffffff',
            }
          }))],
      }, layout: { hLineWidth: () => .4, vLineWidth: () => .4, hLineColor: () => '#dce6df', vLineColor: () => '#dce6df', paddingLeft: () => 4, paddingRight: () => 4, paddingTop: () => 7, paddingBottom: () => 7 } },
    ]
  })
  const definition: TDocumentDefinitions = {
    info: { title: '货物汇总', author: 'Wallace WhoCool' }, pageSize: 'A4', pageOrientation: 'landscape', pageMargins: [24, 24, 24, 32],
    defaultStyle: { font: 'NotoCJK', fontSize: 9, color: '#273d36' }, content,
    footer: (page, count) => ({ text: `第 ${page} / ${count} 页`, alignment: 'right', margin: [24, 8, 24, 0], fontSize: 8 }),
  }
  download(await pdfMake.createPdf(definition).getBlob(), filename() + '.pdf')
}
