import type { Worksheet, CellValue } from 'exceljs'
import type { TableCell, TDocumentDefinitions } from 'pdfmake/interfaces'
import type { InventoryMaterial, Numeric } from '../types/inventory'
import type { LedgerExportData } from './inventory-export'
import { editableLedgerColumns, ledgerColumns } from './inventory-calculator'

const sourceHeaders = ['序号', '物料编码', '名称', '单位', '实盘数量', '理论数量', '调整后数量', '账面数量']
const ledgerHeaders = (data: LedgerExportData) => ['名称', ...data.columns.map(([, label]) => label)]
const ledgerWidths = (data: LedgerExportData) => [42, ...data.columns.map(([column]) =>
  column === 'remark' ? 36 : ['J', 'K', 'L', 'M', 'N'].includes(column) ? 16 : 12)]
type LedgerColumn = typeof ledgerColumns[number][0]
// 存储键保持稳定，Excel 的实际列随显示顺序变化。
const excelColumns = Object.fromEntries(ledgerColumns.map(([column], index) => [column, String.fromCharCode(66 + index)])) as Record<LedgerColumn, string>
const lastExcelColumn = (data: LedgerExportData) => String.fromCharCode(65 + data.columns.length)
const sourceWidths = [14, 18, 38, 14, 14, 14, 14, 14]
const amountFormat = '0.00;[Red]-0.00;0.00'
const unitPriceFormat = '0.00######;[Red]-0.00######;0.00'
const theme = { text: '20283E', header: '24374C', adjustmentHeader: '63477E', border: 'CAD4E0', negative: 'C43C45' }
const rowLabel = (source: InventoryMaterial) => `${source.index + 1}-${source.name}${source.unit ? `（${source.unit}）` : ''}`
const textWidth = (text: string) => [...text].reduce((sum, char) => sum + (char.charCodeAt(0) > 255 ? 2 : 1), 0)
const rawValues = (source: InventoryMaterial) => [source.index + 1, source.code, source.name, source.unit, source.factQty, source.theryQty, source.adjustedQty, source.accQty]
const filename = (data: LedgerExportData) => (data.name.replace(/[<>:"/\\|?*\x00-\x1f]/g, '_').replace(/[. ]+$/, '').slice(0, 100) || '盘点台账')

function download(blob: Blob, name: string) {
  const url = URL.createObjectURL(blob), link = document.createElement('a')
  link.href = url
  link.download = name
  document.body.append(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 60000)
}

// 超出 Excel 15 位有效数字的值按文本保留，避免打开文件时静默损失精度。
function excelNumber(value: Numeric): number | string | null {
  if (value === null) return null
  const digits = value.replace(/^[+-]/, '').replace('.', '').replace(/^0+/, '').length
  return digits <= 15 ? Number(value) : value
}

function bodyColor(index: number, column: number, raw = false, key?: LedgerColumn) {
  const alternate = index % 2 === 1
  if (raw) return alternate ? 'E4EDF7' : 'FFFFFF'
  if (column <= 2) return alternate ? 'D4E1F0' : 'EAF0F7'
  if (editableLedgerColumns.some(input => input === key)) return alternate ? 'FFE6AC' : 'FFF6DC'
  if (key === 'M' || key === 'N' || key === 'P') return alternate ? 'DED1ED' : 'F1EBF8'
  return alternate ? 'E4EDF7' : 'FFFFFF'
}

// 按每行真实位置构造公式，计算规则与网页台账一致。
function formulas(row: number): Record<string, string> {
  const cell = (column: LedgerColumn) => excelColumns[column] + row
  const expectedStock = `${cell('D')}-${cell('E')}+SUM(${cell('transferIn')})-SUM(${cell('transferOut')})`
  // 将数量恢复到八位小数格点，避免 Excel 浮点残差把零差异算成损耗。
  const quantity = (expression: string) => `ROUND(${expression},8)`
  return {
    D: `IF(ISNUMBER(${cell('B')}),${quantity(`SUM(${cell('B')},${cell('C')})`)},"")`,
    F: `IF(COUNT(${cell('B')},${cell('C')},${cell('E')})=3,${quantity(expectedStock)},"")`,
    J: `IF(COUNT(${cell('F')},${cell('G')})=2,${quantity(`${cell('G')}-${cell('F')}+SUM(${cell('I')})`)},"")`,
    M: `IF(COUNT(${cell('G')},${cell('K')})>0,${quantity(`IF(ISNUMBER(${cell('K')}),${cell('K')},${cell('G')})+SUM(${cell('L')})`)},"")`,
    N: `IF(COUNT(${cell('F')},${cell('M')})=2,${quantity(`${cell('M')}-${cell('F')}+SUM(${cell('I')})`)},"")`,
    P: `IF(ISNUMBER(${cell('N')}),IF(${cell('N')}<0,IF(ISNUMBER(${cell('O')}),${cell('N')}*${cell('O')},""),0),"")`,
  }
}

function prepareSheet(sheet: Worksheet, data: LedgerExportData, raw: boolean) {
  const headers = raw ? sourceHeaders : ledgerHeaders(data), widths = raw ? sourceWidths : ledgerWidths(data)
  const headerRow = raw ? 1 : 3
  if (!raw) {
    sheet.mergeCells(1, 1, 1, headers.length)
    const cell = sheet.getCell(1, 1)
    cell.value = data.name
    cell.font = { name: 'Microsoft YaHei', size: 16, bold: true, color: { argb: 'FF' + theme.text } }
    cell.alignment = { vertical: 'middle', wrapText: true }
    sheet.getRow(1).height = 28
    sheet.getRow(2).height = 20
  }
  sheet.getRow(headerRow).values = headers
  sheet.getRow(headerRow).height = 30
  sheet.getRow(headerRow).eachCell((cell, column) => {
    cell.font = { name: 'Microsoft YaHei', size: 10, bold: true, color: { argb: 'FFFFFFFF' } }
    cell.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: 'FF' + (!raw && column < headers.length && column >= ledgerColumns.findIndex(([key]) => key === 'K') + 2 ? theme.adjustmentHeader : theme.header) } }
    cell.alignment = { horizontal: 'center', vertical: 'middle', wrapText: true }
    cell.border = Object.fromEntries(['top', 'bottom', 'left', 'right'].map((side) => [side, { style: 'thin', color: { argb: 'FF' + theme.border } }]))
  })
  widths.forEach((width, index) => { sheet.getColumn(index + 1).width = width })
  sheet.autoFilter = { from: { row: headerRow, column: 1 }, to: { row: Math.max(headerRow, data.rows.length + headerRow), column: headers.length } }
  sheet.pageSetup = { paperSize: 9, orientation: 'landscape', fitToPage: true, fitToWidth: 1, fitToHeight: 0, printTitlesRow: `1:${headerRow}`, printArea: `A1:${raw ? 'H' : lastExcelColumn(data)}${data.rows.length + headerRow}` }
  sheet.headerFooter.oddFooter = '&L' + data.storeName.replace(/&/g, '&&') + '&R第 &P 页 / 共 &N 页'
}

export async function exportLedgerExcel(data: LedgerExportData) {
  const { default: ExcelJS } = await import('exceljs')
  const workbook = new ExcelJS.Workbook()
  workbook.creator = 'Wallace WhoCool'
  workbook.title = data.name
  workbook.calcProperties.fullCalcOnLoad = true
  // 备注保持文本，也不会触发数量精度保护或替换该行的计算公式。
  const precise = new Set(data.rows.filter(item => item.cells.slice(0, -1)
    .some(value => typeof excelNumber(value) === 'string')).map(item => item.source.index))
  const sheet = workbook.addWorksheet('台账', { views: [{ state: 'frozen', xSplit: 1, ySplit: 3 }], properties: { tabColor: { argb: 'FF' + theme.header } } })
  const raw = workbook.addWorksheet('原始数据', { views: [{ state: 'frozen', ySplit: 1 }], properties: { tabColor: { argb: 'FF' + theme.adjustmentHeader } } })
  prepareSheet(sheet, data, false)
  prepareSheet(raw, data, true)
  const widths = ledgerWidths(data)
  for (const [index, item] of data.rows.entries()) {
    const rowNumber = index + 4, snapshot = precise.has(item.source.index), rowFormulas = formulas(rowNumber)
    const values: CellValue[] = [rowLabel(item.source), ...item.cells.map((value, position) => {
      const key = data.columns[position]![0]
      if (key === 'remark') return value
      const formula = rowFormulas[key]
      const result = excelNumber(value)
      return formula && !snapshot ? { formula, result: result ?? '' } : result
    })]
    const row = sheet.addRow(values)
    const numericLines = Math.max(1, ...item.cells.slice(0, -1).map((value, position) => Math.ceil((value?.length ?? 0) / widths[position + 1]!)))
    const remarkLines = Math.ceil(textWidth(item.cells.at(-1) ?? '') / widths.at(-1)!)
    row.height = Math.max(25, Math.ceil(textWidth(rowLabel(item.source)) / 42) * 14 + 6,
      remarkLines * 14 + 6, snapshot ? numericLines * 14 + 6 : 25)
    if (snapshot) row.getCell(1).note = '本行包含超过 Excel 15 位有效数字的值，按网页当前结果保留为只读快照。请在网页修改后重新导出。'
    for (let column = 1; column <= widths.length; column++) {
      const cell = row.getCell(column)
      const key = data.columns[column - 2]?.[0]
      const remark = key === 'remark'
      const input = editableLedgerColumns.some(editable => editable === key)
      cell.font = { name: 'Microsoft YaHei', size: 10, color: { argb: 'FF' + (!remark && snapshot && column > 1 && item.cells[column - 2]?.startsWith('-') ? theme.negative : theme.text) } }
      cell.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: 'FF' + bodyColor(index, column, false, key) } }
      cell.alignment = { vertical: 'middle', horizontal: column === 1 || remark ? 'left' : 'right', wrapText: true }
      const exactText = !remark && snapshot && column > 1 && typeof excelNumber(item.cells[column - 2] ?? null) === 'string'
      cell.numFmt = remark || exactText ? '@' : key === 'O' ? unitPriceFormat : key === 'P' ? amountFormat : 'General'
      cell.protection = { locked: !input || (snapshot && !remark) }
      cell.border = Object.fromEntries(['top', 'bottom', 'left', 'right'].map((side) => [side, { style: 'thin', color: { argb: 'FF' + theme.border } }]))
    }
    const source = raw.addRow(rawValues(item.source).map((value, position) => position < 4 ? value : excelNumber(value as Numeric)))
    source.height = Math.max(25, Math.ceil([...item.source.name].length * 2 / 38) * 14 + 6)
    for (let column = 1; column <= 8; column++) {
      const cell = source.getCell(column)
      cell.font = { name: 'Microsoft YaHei', size: 10, color: { argb: 'FF' + theme.text } }
      cell.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: 'FF' + bodyColor(index, column, true) } }
      cell.alignment = { vertical: 'middle', horizontal: column >= 5 ? 'right' : 'left', wrapText: true }
      cell.numFmt = column === 1 ? '0' : column >= 5 && typeof cell.value === 'string' ? '@' : 'General'
      cell.protection = { locked: true }
      cell.border = row.getCell(1).border
    }
  }
  if (data.rows.length) sheet.addConditionalFormatting({ ref: `H4:${String.fromCharCode(64 + data.columns.length)}${data.rows.length + 3}`, rules: [{ type: 'cellIs', operator: 'lessThan', formulae: [0], priority: 1, style: { font: { color: { argb: 'FF' + theme.negative } } } }] })
  for (const target of [sheet, raw]) await target.protect('123456', { autoFilter: true, selectLockedCells: true, selectUnlockedCells: true, spinCount: 10000 })
  sheet.getCell('A1').note = '工作表保护口令：123456。保护用于避免误改来源数据和公式，不用于数据加密。'
  const buffer = await workbook.xlsx.writeBuffer()
  download(new Blob([new Uint8Array(buffer)], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), filename(data) + '.xlsx')
}

function money(value: Numeric) {
  if (value === null) return ''
  const negative = value.startsWith('-'), [whole = '0', fraction = ''] = value.replace(/^[+-]/, '').split('.')
  const padded = fraction.padEnd(3, '0')
  const amount = BigInt(whole) * 100n + BigInt(padded.slice(0, 2)) + (Number(padded[2]) >= 5 ? 1n : 0n)
  return `${negative && amount ? '-' : ''}${amount / 100n}.${String(amount % 100n).padStart(2, '0')}`
}

// 单价可能低于一分，PDF 保留全部有效小数。金额仍显示两位。
function reportValue(column: LedgerColumn, value: Numeric): string {
  if (value === null) return ''
  if (column === 'P') return money(value)
  if (column !== 'O') return value
  const [whole, fraction = ''] = value.split('.')
  return `${whole}.${fraction.padEnd(2, '0')}`
}

export async function exportLedgerPdf(data: LedgerExportData) {
  const { default: pdfMake } = await import('pdfmake/build/pdfmake')
  const font = new URL(`${import.meta.env.BASE_URL}fonts/NotoSansCJKsc-Regular.otf`, location.origin).href
  pdfMake.addFonts({ NotoCJK: { normal: font, bold: font, italics: font, bolditalics: font } })
  const widths = (weights: number[]) => {
    const unit = (1190.55 - 48 - weights.length * 6 - 1) / weights.reduce((sum, value) => sum + value, 0)
    return weights.map((value) => value * unit)
  }
  const header = (labels: string[], raw = false): TableCell[] => labels.map((text, index) => ({ text, color: '#ffffff', fillColor: '#' + (!raw && index < labels.length - 1 && index >= ledgerColumns.findIndex(([key]) => key === 'K') + 1 ? theme.adjustmentHeader : theme.header), alignment: 'center', margin: [0, 3, 0, 3] }))
  const layout = {
    hLineWidth: () => .4, vLineWidth: () => .4,
    hLineColor: () => '#' + theme.border, vLineColor: () => '#' + theme.border,
    paddingLeft: () => 3, paddingRight: () => 3, paddingTop: () => 4, paddingBottom: () => 4,
  }
  const definition: TDocumentDefinitions = {
    info: { title: data.name, author: 'Wallace WhoCool' }, pageSize: 'A3', pageOrientation: 'landscape', pageMargins: [24, 26, 24, 30],
    defaultStyle: { font: 'NotoCJK', fontSize: 8.5, color: '#' + theme.text },
    footer: (page, count) => ({ text: `${data.storeName} · 第 ${page} / ${count} 页`, alignment: 'right', margin: [24, 8, 24, 0], fontSize: 8, color: '#75827b' }),
    content: [
      { text: data.name, fontSize: 16, margin: [0, 0, 0, 20] },
      { table: { headerRows: 1, dontBreakRows: true, widths: widths(ledgerWidths(data)),
        body: [header(ledgerHeaders(data)), ...data.rows.map((item, index): TableCell[] => [
          { text: rowLabel(item.source), fillColor: '#' + bodyColor(index, 1) },
          ...item.cells.map((value, position): TableCell => {
            const key = data.columns[position]![0], remark = key === 'remark'
            return {
              text: reportValue(key, value),
              fillColor: '#' + bodyColor(index, position + 2, false, key),
              alignment: remark ? 'left' : 'right',
              color: '#' + (!remark && value?.startsWith('-') ? theme.negative : theme.text),
            }
          }),
        ])],
      }, layout },
      { pageBreak: 'before', table: { headerRows: 1, dontBreakRows: true, widths: widths(sourceWidths),
        body: [header(sourceHeaders, true), ...data.rows.map((item, index) => rawValues(item.source).map((value, position): TableCell => ({ text: value ?? '', fillColor: '#' + bodyColor(index, position + 1, true), alignment: position >= 4 ? 'right' : 'left' })))],
      }, layout },
    ],
  }
  download(await pdfMake.createPdf(definition).getBlob(), filename(data) + '.pdf')
}
