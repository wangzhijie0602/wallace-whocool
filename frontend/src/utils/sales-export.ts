import type { SalesReport, SalesRow } from '../types/sales'
import type { Content, TableCell, TDocumentDefinitions } from 'pdfmake/interfaces'

type Cell = string | number
type Report = { title: string; headers: string[]; widths: number[]; numeric: number[]; rows: Cell[][] }
// Excel最多可靠保留15位有效数字；超出范围或显示精度的数量按文本保留。
function excelQuantity(value: string): Cell {
  const digits = value.replace(/^[+-]/, '').replace('.', '').replace(/^0+/, '').length
  const scale = value.split('.')[1]?.length || 0
  return digits <= 15 && scale <= 30 && Number.isFinite(Number(value)) ? Number(value) : value
}
function reports(data: SalesReport, excel: boolean): Report[] {
  const number = excel ? excelQuantity : (value: string) => value
  const materials = (title: string, rows: SalesReport['usage']['materials']): Report => ({ title,
    headers: ['物料编码', '原材料名称', '单位', '耗用数量'], widths: [22, 40, 12, 24], numeric: [3],
    rows: rows.map(row => [row.code, row.name, row.unit, number(row.quantity)]) })
  const details = (title: string, rows: SalesReport['usage']['details']): Report => ({ title,
    headers: ['菜品编码', '菜品名称', '销量', '物料编码', '原材料名称', '单份用量', '单位', '耗用数量'],
    widths: [22, 34, 20, 22, 34, 22, 12, 24], numeric: [2, 5, 7],
    rows: rows.map(row => [row.productCode, row.productName, number(row.salesQuantity), row.materialCode, row.materialName, number(row.recipeQuantity), row.unit, number(row.quantity)]) })
  const sales = (title: string, rows: SalesRow[]): Report => ({ title,
    headers: ['菜品编码', '菜品名称', '销量'], widths: [24, 48, 24], numeric: [2],
    rows: rows.map(row => [row.code, row.name, number(row.quantity)]) })
  return [materials('原材料耗用', data.usage.materials), details('耗用明细', data.usage.details), sales('原始销售', data.rows),
    { title: '无配方与待完善', headers: ['菜品编码', '菜品名称', '销量', '原因'], widths: [22, 38, 20, 48], numeric: [2],
      rows: data.usage.issues.map(row => [row.code, row.name, number(row.quantity), row.reason]) },
    ...(data.usage.categories || []).flatMap(category => [materials(`${category.label}-耗用`, category.materials),
      details(`${category.label}-明细`, category.details), sales(`${category.label}-销售`, category.rows)]),
  ]
}
function download(blob: Blob, name: string) {
  const url = URL.createObjectURL(blob), link = document.createElement('a')
  link.href = url; link.download = name
  document.body.append(link); link.click(); link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 60000)
}
const filename = (data: SalesReport) => `销售_${data.record.startDate}_${data.record.endDate}_${data.record.id.slice(0, 8)}`
const period = (data: SalesReport) => `${data.record.startDate} 至 ${data.record.endDate}`
const fetched = (data: SalesReport) => new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium' }).format(new Date(data.record.fetchedAt))

export async function exportSalesExcel(data: SalesReport) {
  const { default: ExcelJS } = await import('exceljs')
  const workbook = new ExcelJS.Workbook()
  workbook.creator = 'Wallace WhoCool'; workbook.title = `销售 ${period(data)}`
  const used = new Set<string>()
  for (const report of reports(data, true)) {
    const base = report.title.replace(/[\\/*?:\[\]\x00-\x1f]/g, '-').replace(/^'+|'+$/g, '').slice(0, 31) || '销售'
    let name = base, suffix = 1
    while (used.has(name.toLocaleLowerCase())) { const tail = `-${++suffix}`; name = base.slice(0, 31 - tail.length) + tail }
    used.add(name.toLocaleLowerCase())
    const sheet = workbook.addWorksheet(name, { views: [{ state: 'frozen', ySplit: 3 }] })
    sheet.columns = report.widths.map(width => ({ width }))
    sheet.mergeCells(1, 1, 1, report.headers.length)
    sheet.getCell('A1').value = `${report.title} · ${period(data)} · 获取时间 ${fetched(data)}`
    sheet.getCell('A1').font = { name: 'Microsoft YaHei', size: 12, bold: true, color: { argb: 'FF25675A' } }
    sheet.getCell('A1').alignment = { vertical: 'middle', wrapText: true }
    sheet.getRow(1).height = 34; sheet.getRow(2).height = 10
    sheet.getRow(3).values = report.headers
    sheet.addRows(report.rows)
    const lastColumn = String.fromCharCode(64 + report.headers.length)
    sheet.autoFilter = `A3:${lastColumn}${Math.max(3, sheet.rowCount)}`
    sheet.pageSetup = { paperSize: 9, orientation: 'landscape', fitToPage: true, fitToWidth: 1, fitToHeight: 0, printTitlesRow: '1:3', printArea: `A1:${lastColumn}${Math.max(3, sheet.rowCount)}` }
    sheet.headerFooter.oddFooter = '&R第 &P 页 / 共 &N 页'
    sheet.eachRow((row, index) => {
      if (index < 3) return
      let height = 28
      row.eachCell((cell, column) => {
        const width = report.widths[column - 1]! - 2
        const text = String(cell.value ?? '')
        const lines = text.split('\n').reduce((total, line) => total + Math.max(1, Math.ceil([...line].reduce((size, char) => size + (char.charCodeAt(0) > 255 ? 2 : 1), 0) / width)), 0)
        height = Math.max(height, lines * 15 + 10)
        cell.font = { name: 'Microsoft YaHei', size: 10, bold: index === 3, color: { argb: index === 3 ? 'FFFFFFFF' : 'FF273D36' } }
        cell.alignment = { vertical: 'middle', horizontal: report.numeric.includes(column - 1) ? 'right' : 'left', wrapText: true }
        cell.numFmt = typeof cell.value === 'string' ? '@' : '0.##############################'
        cell.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: index === 3 ? 'FF25675A' : index % 2 ? 'FFF0F5F1' : 'FFFFFFFF' } }
      })
      row.height = height
    })
  }
  const buffer = await workbook.xlsx.writeBuffer()
  download(new Blob([new Uint8Array(buffer)], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), filename(data) + '.xlsx')
}

export async function exportSalesPdf(data: SalesReport) {
  const { default: pdfMake } = await import('pdfmake/build/pdfmake')
  const font = new URL(`${import.meta.env.BASE_URL}fonts/NotoSansCJKsc-Regular.otf`, location.origin).href
  pdfMake.addFonts({ NotoCJK: { normal: font, bold: font, italics: font, bolditalics: font } })
  const content: Content[] = reports(data, false).flatMap((report, index): Content[] => {
    const available = 841.89 - 48 - report.headers.length * 8 - (report.headers.length + 1) * .4
    const weight = report.widths.reduce((sum, width) => sum + width, 0)
    const rows: TableCell[][] = report.rows.length ? report.rows.map((row, rowIndex) => row.map((value, column): TableCell => ({ text: String(value), alignment: report.numeric.includes(column) ? 'right' : 'left', fillColor: rowIndex % 2 ? '#f0f5f1' : '#ffffff' })))
      : [report.headers.map((_, column): TableCell => column === 0 ? { text: '暂无记录', colSpan: report.headers.length, alignment: 'center', color: '#718177' } : { text: '' })]
    return [
      { text: report.title, fontSize: 15, margin: [0, 0, 0, 8], ...(index ? { pageBreak: 'before' as const } : {}) },
      { text: `${period(data)} · 获取时间 ${fetched(data)}`, fontSize: 9, color: '#597363', margin: [0, 0, 0, 12] },
      { table: { headerRows: 1, widths: report.widths.map(width => width / weight * available),
        body: [report.headers.map((text, column): TableCell => ({ text, fillColor: '#25675a', color: '#ffffff', alignment: report.numeric.includes(column) ? 'right' : 'left' })), ...rows] },
        layout: { hLineWidth: () => .4, vLineWidth: () => .4, hLineColor: () => '#dce6df', vLineColor: () => '#dce6df', paddingLeft: () => 4, paddingRight: () => 4, paddingTop: () => 7, paddingBottom: () => 7 } },
    ]
  })
  const definition: TDocumentDefinitions = {
    info: { title: `销售 ${period(data)}`, author: 'Wallace WhoCool' }, pageSize: 'A4', pageOrientation: 'landscape', pageMargins: [24, 24, 24, 32],
    defaultStyle: { font: 'NotoCJK', fontSize: 9, color: '#273d36' }, content,
    footer: (page, count) => ({ text: `第 ${page} / ${count} 页`, alignment: 'right', margin: [24, 8, 24, 0], fontSize: 8 }),
  }
  download(await pdfMake.createPdf(definition).getBlob(), filename(data) + '.pdf')
}
