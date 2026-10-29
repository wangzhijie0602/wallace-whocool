/** 按十进制字符串四舍五入，不经过浮点数。 */
function roundDecimal(value: string, places: number): string {
  const negative = value.startsWith('-')
  const [whole = '0', fraction = ''] = value.replace(/^[+-]/, '').split('.')
  const digits = fraction.padEnd(places + 1, '0'), scale = 10n ** BigInt(places)
  const rounded = BigInt(whole) * scale + BigInt(digits.slice(0, places)) + (digits[places]! >= '5' ? 1n : 0n)
  return `${negative && rounded !== 0n ? '-' : ''}${rounded / scale}.${String(rounded % scale).padStart(places, '0')}`
}

export const formatAmount = (value: string) => roundDecimal(value, 2)

/** 大于等于1元保留两位；不足1元保留四位有效数字，最多八位小数。 */
export function formatUnitPrice(value: string): string {
  const [whole = '0', fraction = ''] = value.replace(/^[+-]/, '').split('.')
  const first = fraction.search(/[1-9]/)
  if (BigInt(whole) !== 0n || first < 0) return formatAmount(value)
  const places = Math.min(8, first + 4)
  const rounded = roundDecimal(value, places)
  // 舍入后达到1元时使用两位小数，避免显示1.0000。
  if (BigInt(rounded.replace(/^-/, '').split('.')[0]!) !== 0n) return formatAmount(value)
  const roundedFirst = rounded.split('.')[1]!.search(/[1-9]/)
  const finalPlaces = Math.min(8, roundedFirst + 4)
  return roundedFirst >= 0 && finalPlaces !== places ? roundDecimal(value, finalPlaces) : rounded
}
