import { addFraction, decimalFraction, fraction, multiplyFraction, roundQuantity } from './exact-quantity'

export function normalizeHourlyRate(value: string): string | null {
  const raw = value.trim()
  if (!/^(?:\d{1,7}(?:\.\d{0,2})?|\.\d{1,2})$/.test(raw)) return null
  const result = decimalFraction(raw)
  if (result[0] < 0n || result[0] > 1000000n * result[1]) return null
  return roundQuantity(result).value
}
export function workHoursWage(hours: number, rate: string): string | null {
  const normalized = normalizeHourlyRate(rate)
  if (normalized === null) return null
  const [numerator, denominator] = multiplyFraction(decimalFraction(String(hours)), decimalFraction(normalized))
  const cents = (numerator * 100n * 2n + denominator) / (denominator * 2n)
  return `${cents / 100n}.${String(cents % 100n).padStart(2, '0')}`
}
export function sumWorkHours(values: number[]): string {
  return roundQuantity(values.reduce((total, value) => addFraction(total, decimalFraction(String(value))), fraction(0n))).value
}

export function managerWorkHoursPay(dailyRawHours: number[]): { days: number; hours: number } {
  const halfDays = dailyRawHours.reduce((count, hours) => count + (hours >= 8 ? 2 : hours >= 4 ? 1 : 0), 0)
  return { days: halfDays / 2, hours: halfDays * 4 }
}
export function sumWorkHoursWages(values: (string | null)[]): string {
  const cents = values.reduce((total, value) => {
    if (value === null) return total
    const [whole, decimals] = value.split('.')
    return total + BigInt(whole!) * 100n + BigInt(decimals!.padEnd(2, '0'))
  }, 0n)
  return `${cents / 100n}.${String(cents % 100n).padStart(2, '0')}`
}
