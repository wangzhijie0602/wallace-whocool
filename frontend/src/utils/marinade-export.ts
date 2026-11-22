import type { Row, Worksheet } from 'exceljs'
import type { MarinadeReport } from '../api/marinade'
import { download } from './demand-export'
import { excelQuantity } from './sales-export'
import { marinadeWeeks, weekdayLabel } from './marinade-weeks'

const dateFormat = 'yyyy-mm-dd'
const chartSourceName = '图表数据'
const chartRows = 18
const headerFill = 'FF24374C'
const bodyFills = [
  ['FFEAF0F7', 'FFFFF6DC', 'FFFFFFFF'],
  ['FFD4E1F0', 'FFFFE6AC', 'FFE4EDF7'],
]

function styleRow(row: Row, columns: number, stripe: number, wrap = false) {
  const header = stripe < 0
  const edge = { style: 'thin' as const, color: { argb: header ? 'FFFFFFFF' : 'FFAEBED0' } }
  row.height = wrap ? 32 : 22
  for (let column = 1; column <= columns; column++) {
    const cell = row.getCell(column)
    cell.font = { name: 'Microsoft YaHei', size: wrap ? 10 : 9, bold: header, color: { argb: header ? 'FFFFFFFF' : 'FF20283E' } }
    cell.alignment = { horizontal: 'center', vertical: 'middle', wrapText: wrap }
    cell.fill = { type: 'pattern', pattern: 'solid',
      fgColor: { argb: header ? headerFill : bodyFills[stripe % 2]![column === 1 ? 0 : 1 + (column - 2) % 2]! } }
    cell.border = { top: edge, right: edge, bottom: edge, left: edge }
  }
}

function weeklySheet(sheet: Worksheet, report: MarinadeReport) {
  sheet.columns = [24, ...Array<number>(7).fill(13)].map(width => ({ width }))
  for (const week of marinadeWeeks(report.days)) {
    const top = sheet.rowCount + 1
    const columns = week.columns.length + 1
    sheet.mergeCells(top, 1, top, columns)
    const title = sheet.getCell(top, 1)
    title.value = `${week.start} 至 ${week.end}`
    title.font = { name: 'Microsoft YaHei', size: 11, bold: true, color: { argb: 'FF20283E' } }
    title.alignment = { vertical: 'middle' }
    sheet.getRow(top).height = 25
    styleRow(sheet.addRow(['星期', ...week.columns.map(column => weekdayLabel(column.date))]), columns, -1)
    const dates = sheet.addRow(['半成品 / 单位', ...week.columns.map(column => new Date(column.date))])
    styleRow(dates, columns, -1)
    for (let column = 2; column <= columns; column++) dates.getCell(column).numFmt = dateFormat
    report.items.forEach((item, index) => {
      const row = sheet.addRow([`${item.name}（${item.unit}）`, ...week.columns.map(column => {
        const quantity = column.sales?.quantities?.[index]
        return quantity == null ? null : excelQuantity(quantity)
      })])
      styleRow(row, columns, index)
      for (let column = 2; column <= columns; column++) {
        const cell = row.getCell(column)
        cell.numFmt = typeof cell.value === 'string' ? '@' : '0.0'
      }
    })
    if (top > 1) sheet.getRow(top - 1).addPageBreak()
    sheet.addRow([]).height = 12
  }
}

function detailSheet(sheet: Worksheet, headers: string[], widths: number[],
    values: (Date | number | string)[][]) {
  sheet.columns = widths.map(width => ({ width }))
  styleRow(sheet.addRow(headers), headers.length, -1, true)
  values.forEach((cells, index) => {
    const row = sheet.addRow(cells)
    styleRow(row, headers.length, index, true)
    row.eachCell((cell) => {
      cell.numFmt = cell.value instanceof Date ? dateFormat
        : typeof cell.value === 'number' ? '0.##############################' : '@'
    })
  })
  sheet.autoFilter = { from: { row: 1, column: 1 }, to: { row: sheet.rowCount, column: headers.length } }
}

const chartNamespace = 'http://schemas.openxmlformats.org/drawingml/2006/chart'
const drawingNamespace = 'http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing'
const mainDrawingNamespace = 'http://schemas.openxmlformats.org/drawingml/2006/main'
const relationNamespace = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
const packageRelations = 'http://schemas.openxmlformats.org/package/2006/relationships'
const xml = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'

function escapeXml(text: string) {
  return text.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
}

function chartTitle(text: string) {
  return `<c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:r><a:t>${escapeXml(text)}</a:t></a:r></a:p></c:rich></c:tx><c:overlay val="0"/></c:title>`
}

function chartReference(column: string, values: (number | null)[], format: string) {
  const points = values.map((value, index) => value == null ? '' : `<c:pt idx="${index}"><c:v>${value}</c:v></c:pt>`).join('')
  return `<c:numRef><c:f>'${chartSourceName}'!$${column}$2:$${column}$${values.length + 1}</c:f>
    <c:numCache><c:formatCode>${format}</c:formatCode><c:ptCount val="${values.length}"/>${points}</c:numCache></c:numRef>`
}

function lineChart(item: MarinadeReport['items'][number], column: string, dates: number[], values: (number | null)[]) {
  const lineColor = '<a:solidFill><a:srgbClr val="4472C4"/></a:solidFill>'
  const dateBounds = dates.length > 1 ? `<c:max val="${dates.at(-1)}"/><c:min val="${dates[0]}"/>` : ''
  const step = Math.max(1, Math.ceil((dates.length - 1) / 6))
  return `${xml}<c:chartSpace xmlns:c="${chartNamespace}" xmlns:a="${mainDrawingNamespace}">
    <c:date1904 val="0"/><c:lang val="zh-CN"/><c:chart>
    ${chartTitle(`${item.name}（${item.unit}）`)}
    <c:plotArea><c:layout/><c:lineChart><c:grouping val="standard"/><c:ser>
      <c:idx val="0"/><c:order val="0"/><c:tx><c:v>${escapeXml(item.name)}</c:v></c:tx>
      <c:spPr><a:ln w="25400">${lineColor}</a:ln></c:spPr>
      <c:marker><c:symbol val="circle"/><c:size val="5"/><c:spPr>${lineColor}<a:ln>${lineColor}</a:ln></c:spPr></c:marker>
      <c:cat>${chartReference('A', dates, dateFormat)}</c:cat><c:val>${chartReference(column, values, '0.0')}</c:val>
      <c:smooth val="0"/></c:ser><c:axId val="10"/><c:axId val="100"/></c:lineChart>
    <c:dateAx><c:axId val="10"/><c:scaling><c:orientation val="minMax"/>${dateBounds}</c:scaling>
      <c:delete val="0"/><c:axPos val="b"/><c:numFmt formatCode="${dateFormat}" sourceLinked="0"/>
      <c:majorTickMark val="out"/><c:tickLblPos val="low"/><c:crossAx val="100"/><c:crosses val="min"/>
      <c:baseTimeUnit val="days"/><c:majorUnit val="${step}"/><c:majorTimeUnit val="days"/></c:dateAx>
    <c:valAx><c:axId val="100"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:delete val="0"/>
      <c:axPos val="l"/><c:majorGridlines/>${chartTitle(`消耗量（${item.unit}）`)}
      <c:numFmt formatCode="0.0" sourceLinked="0"/><c:tickLblPos val="nextTo"/>
      <c:crossAx val="10"/><c:crosses val="min"/><c:crossBetween val="midCat"/></c:valAx>
    </c:plotArea><c:plotVisOnly val="0"/><c:dispBlanksAs val="gap"/></c:chart></c:chartSpace>`
}

function chartAnchor(index: number) {
  const id = index + 1
  return `<xdr:oneCellAnchor><xdr:from><xdr:col>${index % 2 * 9}</xdr:col><xdr:colOff>0</xdr:colOff>
    <xdr:row>${4 + Math.floor(index / 2) * chartRows}</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>
    <xdr:ext cx="6120000" cy="3960000"/><xdr:graphicFrame macro=""><xdr:nvGraphicFramePr>
    <xdr:cNvPr id="${id}" name="Chart ${id}"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr>
    <xdr:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/></xdr:xfrm>
    <a:graphic><a:graphicData uri="${chartNamespace}"><c:chart r:id="rId${id}"/></a:graphicData></a:graphic>
    </xdr:graphicFrame><xdr:clientData/></xdr:oneCellAnchor>`
}

// ExcelJS 写入单元格和样式，图表作为标准 OOXML 部件追加，仍可在 Excel 中编辑。
async function addNativeCharts(buffer: ArrayBuffer, sheetId: number, report: MarinadeReport, values: (number | null)[][]) {
  const { default: JSZip } = await import('jszip')
  const zip = await JSZip.loadAsync(buffer)
  const sheetPath = `xl/worksheets/sheet${sheetId}.xml`
  const sheet = await zip.file(sheetPath)?.async('string')
  const contentTypes = await zip.file('[Content_Types].xml')?.async('string')
  if (!sheet?.includes('</worksheet>') || !contentTypes?.includes('</Types>')) throw new Error('Missing Excel worksheet')

  const dates = report.days.map(day => Date.parse(day.date) / 86400000 + 25569)
  const relationships: string[] = []
  const overrides = ['<Override PartName="/xl/drawings/drawing1.xml" ContentType="application/vnd.openxmlformats-officedocument.drawing+xml"/>']
  report.items.forEach((item, index) => {
    const id = index + 1
    zip.file(`xl/charts/chart${id}.xml`, lineChart(item, String.fromCharCode(66 + index), dates, values.map(day => day[index] ?? null)))
    relationships.push(`<Relationship Id="rId${id}" Type="${relationNamespace}/chart" Target="../charts/chart${id}.xml"/>`)
    overrides.push(`<Override PartName="/xl/charts/chart${id}.xml" ContentType="application/vnd.openxmlformats-officedocument.drawingml.chart+xml"/>`)
  })
  zip.file(sheetPath, sheet.replace('</worksheet>', `<drawing xmlns:r="${relationNamespace}" r:id="rId1"/></worksheet>`))
  zip.file(`xl/worksheets/_rels/sheet${sheetId}.xml.rels`, `${xml}<Relationships xmlns="${packageRelations}">
    <Relationship Id="rId1" Type="${relationNamespace}/drawing" Target="../drawings/drawing1.xml"/></Relationships>`)
  zip.file('xl/drawings/drawing1.xml', `${xml}<xdr:wsDr xmlns:xdr="${drawingNamespace}" xmlns:a="${mainDrawingNamespace}" xmlns:c="${chartNamespace}" xmlns:r="${relationNamespace}">
    ${report.items.map((_, index) => chartAnchor(index)).join('')}</xdr:wsDr>`)
  zip.file('xl/drawings/_rels/drawing1.xml.rels', `${xml}<Relationships xmlns="${packageRelations}">${relationships.join('')}</Relationships>`)
  zip.file('[Content_Types].xml', contentTypes.replace('</Types>', overrides.join('') + '</Types>'))
  return zip.generateAsync({ type: 'arraybuffer', compression: 'DEFLATE' })
}

/** 周表和明细保留准确数量，内嵌趋势图使用供绘图的数值。 */
export async function buildMarinadeWorkbook(report: MarinadeReport) {
  const { default: ExcelJS } = await import('exceljs')
  const workbook = new ExcelJS.Workbook()
  workbook.creator = 'Wallace WhoCool'
  workbook.title = '每日腌制消耗'
  const weekly = workbook.addWorksheet('每日腌制消耗', {
    views: [{ state: 'frozen', xSplit: 1, ySplit: 3, showGridLines: false }],
    pageSetup: { paperSize: 9, orientation: 'landscape', fitToPage: true, fitToWidth: 1, fitToHeight: 0 },
  })
  weeklySheet(weekly, report)

  const trends = workbook.addWorksheet('消耗趋势图', {
    views: [{ state: 'frozen', ySplit: 4, showGridLines: false }],
    properties: { defaultRowHeight: 20 },
  })
  trends.columns = Array.from({ length: 18 }, () => ({ width: 11 }))
  trends.mergeCells('A1:R2')
  trends.getCell('A1').value = '半成品每日消耗趋势'
  trends.getCell('A1').font = { name: 'Microsoft YaHei', size: 18, bold: true, color: { argb: 'FF243A58' } }
  trends.getCell('A1').alignment = { vertical: 'middle' }
  trends.getCell('A1').fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: 'FFBDD7EE' } }
  trends.mergeCells('A3:R3')
  trends.getCell('A3').value = '每项半成品单独显示，按实际选择的日期绘图，无销量日留空。'
  const tabular = (name: string) => workbook.addWorksheet(name, { views: [{ state: 'frozen', ySplit: 1, showGridLines: false }] })
  detailSheet(tabular('耗用明细'), [
    '日期', '商品编码', '商品名称', '销量', '物料编码', '物料名称', '单份用量', '配方单位', '原始耗用', '半成品', '换算消耗', '统计单位',
  ], [14, 20, 35, 16, 20, 25, 16, 12, 16, 23, 16, 12],
  report.details.map(({ date, ingredient, preparation, quantity, unit }) => [
    new Date(date), ingredient.productCode, ingredient.productName, excelQuantity(ingredient.salesQuantity),
    ingredient.materialCode, ingredient.materialName, excelQuantity(ingredient.recipeQuantity), ingredient.unit,
    excelQuantity(ingredient.quantity), preparation, excelQuantity(quantity), unit,
  ]))
  detailSheet(tabular('待核对'), ['日期', '商品编码', '商品名称', '销量', '原因'], [14, 23, 38, 17, 68],
    report.issues.map(({ date, sale }) => [new Date(date), sale.code, sale.name, excelQuantity(sale.quantity), sale.reason]))
  detailSheet(tabular('换算说明'), ['半成品', '统计单位', '每包数量 / 计数规则'], [24, 16, 85], [
    ...report.items.map(({ name, unit, rule }) => [name, unit, rule]),
    ['腿肉分类', '', '销售商品名称含“辣”计入辣肉，其余计入香肉。仅拆分配方中的腿肉。'],
    ['计算口径', '', '销量 × 单份配方用量，逐日汇总后换算，四舍五入保留一位小数。保留退货负数。'],
    ['数据核对', '', '特殊分类沿用销售统计规则。缺配方或单位无法换算的记录详见待核对。'],
    ['空报表', '', '接口返回空数据时，当日全部消耗留空，折线图显示断点。'],
    ['周表', '', '横向日期、纵向半成品。跨周时每周按周一至周日显示，范围外留空。同周只显示所选日期。'],
  ])

  const source = workbook.addWorksheet(chartSourceName, { state: 'hidden' })
  source.addRow(['日期', ...report.items.map(item => `${item.name}（${item.unit}）`)])
  const values = report.days.map(day => report.items.map((_, index) => {
    const quantity = day.quantities?.[index]
    return quantity == null ? null : Number(quantity)
  }))
  report.days.forEach((day, index) => source.addRow([new Date(day.date), ...values[index]!]))
  source.getColumn(1).numFmt = dateFormat
  for (let column = 2; column <= source.columnCount; column++) source.getColumn(column).numFmt = '0.0'

  return addNativeCharts(await workbook.xlsx.writeBuffer(), trends.id, report, values)
}

export function downloadMarinadeWorkbook(workbook: ArrayBuffer, report: MarinadeReport) {
  const name = `腌制消耗_${report.days[0]!.date}_${report.days.at(-1)!.date}.xlsx`
  download(new Blob([workbook], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), name)
}
