import { addFraction, decimalFraction, divideFraction, fraction, multiplyFraction, roundQuantity, type Fraction } from './exact-quantity'

// 只解析数字和四则运算，不执行用户输入的脚本。
export function evaluateLedgerExpression(expression: string): string {
  const text = expression.replaceAll('×', '*').replaceAll('÷', '/').replaceAll('−', '-')
    .replaceAll('（', '(').replaceAll('）', ')').trim()
  if (!text) throw new Error('请输入算式')
  if (text.length > 160) throw new Error('算式过长')
  const tokens: string[] = []
  let position = 0
  while (position < text.length) {
    if (/\s/.test(text[position]!)) { position++; continue }
    const match = /^(?:\d+(?:\.\d*)?|\.\d+|[()+*/-])/.exec(text.slice(position))
    if (!match) throw new Error('仅支持数字、括号和四则运算')
    tokens.push(match[0]); position += match[0].length
    if (tokens.length > 128) throw new Error('算式过长')
  }
  let cursor = 0, depth = 0
  function primary(): Fraction {
    if (++depth > 32) throw new Error('括号或连续符号过多')
    try {
      const token = tokens[cursor++]
      if (token === '+') return primary()
      if (token === '-') { const value = primary(); return fraction(-value[0], value[1]) }
      if (token === '(') {
        const value = sum()
        if (tokens[cursor++] !== ')') throw new Error('括号不完整')
        return value
      }
      if (!token || !/^[\d.]/.test(token)) throw new Error('算式不完整')
      return decimalFraction(token)
    } finally { depth-- }
  }
  function product(): Fraction {
    let value = primary()
    while (tokens[cursor] === '*' || tokens[cursor] === '/') {
      const operator = tokens[cursor++], next = primary()
      value = operator === '*' ? multiplyFraction(value, next) : divideFraction(value, next)
    }
    return value
  }
  function sum(): Fraction {
    let value = product()
    while (tokens[cursor] === '+' || tokens[cursor] === '-') {
      const operator = tokens[cursor++], next = product()
      value = addFraction(value, operator === '+' ? next : fraction(-next[0], next[1]))
    }
    return value
  }
  const result = sum()
  if (cursor !== tokens.length) throw new Error('请检查数字之间的运算符和括号')
  return roundQuantity(result).value
}
