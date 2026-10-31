import { formatQuantity } from './inventory-calculator'

export type Fraction = readonly [bigint, bigint]
const scale = 100000000n
const maximum = 1000000000000n * scale
const abs = (value: bigint) => value < 0n ? -value : value

export function fraction(numerator: bigint, denominator = 1n): Fraction {
  if (!denominator) throw new Error('不能除以 0')
  if (numerator.toString().length > 180 || denominator.toString().length > 180) throw new Error('数值过大')
  if (denominator < 0n) { numerator = -numerator; denominator = -denominator }
  let a = abs(numerator), b = denominator
  while (b) [a, b] = [b, a % b]
  return [numerator / a, denominator / a]
}

export function decimalFraction(raw: string): Fraction {
  const value = raw.trim()
  if (value.length > 96 || !/^[+-]?(?:\d+(?:\.\d{0,32})?|\.\d{1,32})$/.test(value)) throw new Error('数量格式无效')
  const negative = value.startsWith('-')
  const [whole = '0', decimals = ''] = value.replace(/^[+-]/, '').split('.')
  const denominator = 10n ** BigInt(decimals.length)
  return fraction((negative ? -1n : 1n) * (BigInt(whole || '0') * denominator + BigInt(decimals || '0')), denominator)
}

export const addFraction = (a: Fraction, b: Fraction): Fraction => fraction(a[0] * b[1] + b[0] * a[1], a[1] * b[1])
export const multiplyFraction = (a: Fraction, b: Fraction): Fraction => fraction(a[0] * b[0], a[1] * b[1])
export const divideFraction = (a: Fraction, b: Fraction): Fraction => fraction(a[0] * b[1], a[1] * b[0])

export function roundQuantity(value: Fraction): { value: string; rounded: boolean } {
  const numerator = value[0] * scale, denominator = value[1]
  let units = numerator / denominator
  const remainder = abs(numerator % denominator)
  if (remainder * 2n >= denominator) units += numerator < 0n ? -1n : 1n
  if (abs(units) > maximum) throw new Error('数量超出台账允许范围')
  return { value: formatQuantity(units)!, rounded: remainder !== 0n }
}
