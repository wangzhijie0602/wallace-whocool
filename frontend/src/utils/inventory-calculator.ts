import type { InventoryMaterial, Numeric } from '../types/inventory'

export const inputColumns = ['C', 'E', 'G', 'transferIn', 'transferOut', 'I', 'K', 'L', 'O'] as const
export const editableLedgerColumns = [...inputColumns, 'remark'] as const
export const MAX_LEDGER_REMARK_LENGTH = 200
export const ledgerColumns = [
  ['B', '昨存'],
  ['C', '进货'],
  ['D', '共计'],
  ['E', '销售'],
  ['F', '应存'],
  ['G', '现存'],
  ['transferIn', '调入'],
  ['transferOut', '调出'],
  ['I', '报废'],
  ['J', '差异'],
  ['K', '绝对调整'],
  ['L', '相对调整'],
  ['M', '调整后现存'],
  ['N', '调整后差异'],
  ['O', '单价'],
  ['P', '金额'],
  ['remark', '备注'],
] as const
export const isLedgerMoneyColumn = (column: string) => column === 'O' || column === 'P'
export const visibleLedgerColumns = (showPrices: boolean) =>
  showPrices ? ledgerColumns : ledgerColumns.filter(([column]) => !isLedgerMoneyColumn(column))
const scale = 100000000n
const maximum = 1000000000000n * scale

// 固定小数使用 BigInt 运算，避免浏览器二进制浮点造成数量和金额误差。
export function parseQuantity(raw: string): bigint | null {
  const value = raw.trim()
  if (!value) return null
  if (
    !/^[+-]?(?:\d+(?:\.\d{0,8})?|\.\d{1,8})$/.test(value) ||
    value.length > 32
  )
    throw new Error('请输入有效数字，最多 8 位小数')
  const sign = value.startsWith('-') ? -1n : 1n
  const [whole = '', fraction = ''] = value.replace(/^[+-]/, '').split('.')
  const amount =
    sign * (BigInt(whole || '0') * scale + BigInt(fraction.padEnd(8, '0')))
  if (amount > maximum || amount < -maximum) throw new Error('数量超出允许范围')
  return amount
}

export function invalidQuantity(value: string): boolean {
  try {
    parseQuantity(value)
    return false
  } catch {
    return true
  }
}

export function formatQuantity(value: bigint | null, digits = 8): Numeric {
  if (value === null) return null
  const sign = value < 0n ? '-' : ''
  const absolute = value < 0n ? -value : value
  const divisor = 10n ** BigInt(digits)
  const fraction = (absolute % divisor)
    .toString()
    .padStart(digits, '0')
    .replace(/0+$/, '')
  return `${sign}${absolute / divisor}${fraction ? '.' + fraction : ''}`
}

/** 计算台账行。调拨调整账面应存，现存保留为实际盘点数。 */
export function calculateInventoryRow(
  source: InventoryMaterial,
  inputs: Record<string, string>,
  referencePrice?: Numeric,
) {
  const number = (column: string) => {
    try {
      return parseQuantity(inputs[column] || '')
    } catch {
      return null
    }
  }
  const b = source.factQty === null ? null : parseQuantity(source.factQty)
  const c = number('C'),
    e = number('E'),
    g = number('G'),
    i = number('I') ?? 0n
  const k = number('K'),
    l = number('L') ?? 0n,
    price = inputs.O?.trim() ? number('O') : referencePrice == null ? null : parseQuantity(referencePrice)
  const d = b === null ? null : b + (c ?? 0n)
  const f = d === null || c === null || e === null ? null
    : d - e + (number('transferIn') ?? 0n) - (number('transferOut') ?? 0n)
  const h = g === null || f === null ? null : g - f
  const j = h === null ? null : h + i
  const adjustmentBase = k ?? g
  const m = adjustmentBase === null ? null : adjustmentBase + l
  const n = m === null || f === null ? null : m - f + i
  const p = n === null ? null : n >= 0n ? 0n : price === null ? null : n * price
  return {
    B: formatQuantity(b),
    D: formatQuantity(d),
    F: formatQuantity(f),
    H: formatQuantity(h),
    J: formatQuantity(j),
    M: formatQuantity(m),
    N: formatQuantity(n),
    P: formatQuantity(p, 16),
  } as Record<string, Numeric>
}
