import { formatQuantity } from './inventory-calculator'

/** 约分后的分数，分母始终为正。请使用 fraction 或 decimalFraction 构造。 */
export type Fraction = readonly [numerator: bigint, denominator: bigint]
const scale = 100000000n
const maximum = 1000000000000n * scale
const maxIntegerTextLength = 180
const maxDecimalTextLength = 96
const decimalPattern = /^[+-]?(?:\d+(?:\.\d{0,32})?|\.\d{1,32})$/
const abs = (value: bigint) => value < 0n ? -value : value

/** 约分并统一符号。分母为零或中间整数超出长度上限时抛出错误。 */
export function fraction(numerator: bigint, denominator = 1n): Fraction {
  if (!denominator) throw new Error('不能除以 0')
  if (numerator.toString().length > maxIntegerTextLength || denominator.toString().length > maxIntegerTextLength) {
    throw new Error('数值过大')
  }
  const normalizedNumerator = denominator < 0n ? -numerator : numerator
  const normalizedDenominator = abs(denominator)
  let divisor = abs(normalizedNumerator)
  let remainder = normalizedDenominator
  while (remainder) [divisor, remainder] = [remainder, divisor % remainder]
  return [normalizedNumerator / divisor, normalizedDenominator / divisor]
}

/** 将普通十进制输入转换为精确分数，最多接受 32 位小数。 */
export function decimalFraction(raw: string): Fraction {
  const value = raw.trim()
  if (value.length > maxDecimalTextLength || !decimalPattern.test(value)) {
    throw new Error('数量格式无效')
  }
  const negative = value.startsWith('-')
  const [whole = '0', decimals = ''] = value.replace(/^[+-]/, '').split('.')
  const denominator = 10n ** BigInt(decimals.length)
  return fraction((negative ? -1n : 1n) * (BigInt(whole || '0') * denominator + BigInt(decimals || '0')), denominator)
}

export const addFraction = (a: Fraction, b: Fraction): Fraction => fraction(a[0] * b[1] + b[0] * a[1], a[1] * b[1])
export const multiplyFraction = (a: Fraction, b: Fraction): Fraction => fraction(a[0] * b[0], a[1] * b[1])
export const divideFraction = (a: Fraction, b: Fraction): Fraction => fraction(a[0] * b[1], a[1] * b[0])

/** 转为台账的 8 位小数，恰好一半时向远离 0 的方向舍入。 */
export function roundQuantity(value: Fraction): { value: string; rounded: boolean } {
  const [unscaledNumerator, denominator] = value
  const numerator = unscaledNumerator * scale
  let units = numerator / denominator
  const remainder = abs(numerator % denominator)
  if (remainder * 2n >= denominator) units += numerator < 0n ? -1n : 1n
  if (abs(units) > maximum) throw new Error('数量超出台账允许范围')
  return { value: formatQuantity(units)!, rounded: remainder !== 0n }
}
