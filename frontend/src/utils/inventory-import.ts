import type { InventoryLedger } from '../types/inventory'
import { parseQuantity } from './inventory-calculator'
import { addFraction, decimalFraction, fraction, multiplyFraction, roundQuantity, type Fraction } from './exact-quantity'

export type InventoryImportKind = 'purchase' | 'sales' | 'scrap'
export type ImportColumn = 'C' | 'E' | 'I'
export interface ImportSource {
  code: string
  name: string
  unit: string
  quantity: string | null
  issueLines?: number
}
export interface ImportChange { index: number; before: string; value: string }
export interface InventoryImportPayload {
  accountId: number
  ledgerId: string
  column: ImportColumn
  changes: ImportChange[]
}
export interface ImportEntry {
  code: string
  name: string
  unit: string
  previous: string
  value: string | null
  status: 'ready' | 'unchanged' | 'unmatched' | 'blocked'
  reason: string
  converted: boolean
  rounded: boolean
}
export interface ImportPlan { entries: ImportEntry[]; changes: ImportChange[]; matchedCount: number }

const conversionUnits = new Map<string, readonly [string, bigint]>([
  ['g', ['mass', 1n]], ['克', ['mass', 1n]], ['kg', ['mass', 1000n]], ['千克', ['mass', 1000n]],
  ['ml', ['volume', 1n]], ['毫升', ['volume', 1n]], ['l', ['volume', 1000n]], ['升', ['volume', 1000n]],
])

function unitFactor(from: string, to: string): Fraction | null {
  const a = from.trim(), b = to.trim()
  if (!a || !b) return null
  if (a === b) return fraction(1n)
  const source = conversionUnits.get(a.toLowerCase())
  const target = conversionUnits.get(b.toLowerCase())
  return source && target && source[0] === target[0] ? fraction(source[1], target[1]) : null
}

/** 按完整编码匹配台账。任一来源不完整时跳过同编码的整项导入。 */
export function prepareInventoryImport(
  ledger: Pick<InventoryLedger, 'rows'>,
  inputs: Record<string, Record<string, string>>,
  column: ImportColumn,
  sources: ImportSource[],
): ImportPlan {
  const targets = new Map<string, InventoryLedger['rows']>()
  for (const row of ledger.rows) {
    const code = row.source.code.trim(), rows = targets.get(code) || []
    rows.push(row); targets.set(code, rows)
  }
  const grouped = new Map<string, ImportSource[]>()
  for (const source of sources) {
    const code = source.code.trim(), rows = grouped.get(code) || []
    rows.push(source); grouped.set(code, rows)
  }
  const entries: ImportEntry[] = [], changes: ImportChange[] = []
  let matchedCount = 0
  for (const [code, rows] of grouped) {
    const matches = targets.get(code) || []
    const target = matches.length === 1 ? matches[0] : undefined
    const entry: ImportEntry = {
      code, name: target?.source.name || rows[0]!.name, unit: target?.source.unit || rows[0]!.unit,
      previous: target ? inputs[target.source.index]?.[column] || '' : '', value: null,
      status: matches.length ? 'blocked' : 'unmatched', reason: '', converted: false, rounded: false,
    }
    entries.push(entry)
    if (!code) { entry.reason = '缺少盘点编码'; continue }
    if (!matches.length) { entry.reason = '台账中没有此盘点编码'; continue }
    if (!target) { entry.reason = '台账中此编码有重复行，无法唯一匹配'; continue }
    try {
      let total = fraction(0n)
      for (const source of rows) {
        if (source.quantity === null || (source.issueLines ?? 0) > 0) throw new Error('汇总数量不完整，请先完善原始数据')
        const factor = unitFactor(source.unit, target.source.unit)
        if (!factor) throw new Error('单位无法换算：' + (source.unit || '未提供') + ' / ' + (target.source.unit || '未提供'))
        entry.converted ||= source.unit.trim() !== target.source.unit.trim()
        total = addFraction(total, multiplyFraction(decimalFraction(source.quantity), factor))
      }
      const result = roundQuantity(total)
      entry.value = result.value; entry.rounded = result.rounded
      let same = false
      try { same = parseQuantity(entry.previous) === parseQuantity(result.value) } catch { /* 有效导入可替换无效手填值。 */ }
      entry.status = same ? 'unchanged' : 'ready'
      entry.reason = same ? '数量已一致' : entry.converted ? '可导入，已换算单位' : '可导入'
      if (result.rounded) entry.reason += '，已保留8位小数'
      matchedCount++
      if (!same) changes.push({ index: target.source.index, before: entry.previous, value: result.value })
    } catch (cause) { entry.reason = cause instanceof Error ? cause.message : '数量无法导入' }
  }
  return { entries, changes, matchedCount }
}
