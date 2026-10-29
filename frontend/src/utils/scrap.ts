import type { ScrapLine } from '../types/scrap'

export const scrapStatus = (value: string) => ({ approved: '督导审批通过', reviewing: '督导审批中', approving: '审核中' })[value] || value || '未标注'
export const scrapQuantity = (value: string) => value.replace(/(\.\d*?[1-9])0+$|\.0+$/, '$1')
export const scrapAwaitingAmounts = (status: string) => ['approving', '审核中'].includes(status.trim().toLocaleLowerCase())

/** 精确累加有单价的明细；原始金额优先，缺少金额时按数量和单价补算。 */
export function scrapPricedTotal(lines: ScrapLine[]): string | null {
  const decimal = (value: string) => {
    const [whole, fraction = ''] = value.split('.')
    return { digits: BigInt(whole + fraction), scale: fraction.length }
  }
  let total = 0n, scale = 0, hasPrice = false
  for (const line of lines) {
    if (line.price === null) continue
    hasPrice = true
    const price = decimal(line.price), quantity = decimal(line.quantity)
    const amount = line.amount === null
      ? { digits: price.digits * quantity.digits, scale: price.scale + quantity.scale }
      : decimal(line.amount)
    const nextScale = Math.max(scale, amount.scale)
    total = total * 10n ** BigInt(nextScale - scale) + amount.digits * 10n ** BigInt(nextScale - amount.scale)
    scale = nextScale
  }
  if (!hasPrice) return null
  const digits = (total < 0n ? -total : total).toString().padStart(scale + 1, '0')
  return (total < 0n ? '-' : '') + (scale ? `${digits.slice(0, -scale)}.${digits.slice(-scale)}` : digits)
}
