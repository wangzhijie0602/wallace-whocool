import type { ScrapLine } from '../types/scrap'

/** 将原生报废状态转换为列表和明细共用的显示文本。 */
export function scrapStatus(value: string) {
  switch (value) {
    case 'approved': return '督导审批通过'
    case 'reviewing': return '督导审批中'
    case 'approving': return '审核中'
    default: return value || '未标注'
  }
}
export const scrapQuantity = (value: string) => value.replace(/(\.\d*?[1-9])0+$|\.0+$/, '$1')
export const scrapAwaitingAmounts = (status: string) => ['approving', '审核中'].includes(status.trim().toLocaleLowerCase())

/** 精确累加有单价的明细；原始金额优先，缺少金额时按数量和单价补算。 */
export function scrapPricedTotal(lines: ScrapLine[]): string | null {
  const decimal = (value: string) => {
    const [whole, fraction = ''] = value.split('.')
    return { digits: BigInt(whole + fraction), scale: fraction.length }
  }
  const multiply = (price: string, quantity: string) => {
    const left = decimal(price), right = decimal(quantity)
    return { digits: left.digits * right.digits, scale: left.scale + right.scale }
  }
  let total = 0n, scale = 0, hasPrice = false
  for (const line of lines) {
    if (line.price === null) continue
    hasPrice = true
    const amount = line.amount !== null ? decimal(line.amount) : multiply(line.price, line.quantity)
    const nextScale = Math.max(scale, amount.scale)
    total = total * 10n ** BigInt(nextScale - scale) + amount.digits * 10n ** BigInt(nextScale - amount.scale)
    scale = nextScale
  }
  if (!hasPrice) return null
  const digits = (total < 0n ? -total : total).toString().padStart(scale + 1, '0')
  return (total < 0n ? '-' : '') + (scale ? `${digits.slice(0, -scale)}.${digits.slice(-scale)}` : digits)
}
