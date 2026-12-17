import { expect, test, type Page } from '@playwright/test'

const root = '/api/manyibao-accounts'
const ledger = '7b1c2ce1-a5c1-43f2-a635-a53cdd66ddb7'
const id = '8320458e-a24e-461a-af02-339db94ecaca'
const period = '2026-12-14'
const time = '2026-12-14T08:30:00+08:00'
const facts = { period, topic: '盘点台账',
  review: { basis: '上期可比 1 行', signals: ['鸡腿 · 连续 2 期负差异'], checks: ['核对调拨单'] }, metrics: [{ label: '负差异', value: 2 }], details: ['鸡腿 · 调整后差异 -3 个'] }
const session = { id, period, topic: '盘点台账', recordId: ledger, version: 2, status: 'SUCCEEDED', updatedAt: time }
const history = `${root}/11/ai/inventory/conversations`
const stream = `${root}/11/inventory/ledgers/${ledger}/analysis/stream`

async function setup(page: Page, permissions = ['inventory:access', 'marinade:access', 'ai:use']) {
  const calls: string[] = []
  let deleted = false
  await page.route(/^https?:\/\/[^/]+\/api\//, route => {
    const req = route.request()
    const url = new URL(req.url())
    const path = url.pathname
    const number = Number(url.searchParams.get('page') || 1)
    if (path === '/api/auth/me') return route.fulfill({ json: { id: 9, username: '测试用户', roles: [], permissions, enabled: true } })
    if (path === '/api/auth/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === root) return route.fulfill({ json: { total: 2, items: [
      { id: 11, username: 'east', storeName: '城东店' }, { id: 22, username: 'west', storeName: '城西店' },
    ] } })
    if (path.startsWith('/api/background-tasks')) return route.fulfill(path.endsWith('/events') ? { status: 204 } : { json: [] })
    if (path.endsWith('/inventory/ledgers')) return route.fulfill({ json: { items: [
      { id: ledger, version: 2, inventoryDate: period, name: path.startsWith(root + '/11/') ? '城东盘点单' : '城西盘点单' },
    ], page: 1, size: 10, total: 1 } })
    if (path.endsWith('/sales/marinade')) return route.fulfill({ json: { items: [
      { id: ledger, startDate: period, endDate: '2026-12-15', name: '两日腌制记录', version: 1 },
    ], size: 10, total: 1 } })
    if (path === history) return route.fulfill({ json: { items: deleted ? [] : [session], total: deleted ? 0 : 1, page: 1, size: 10 } })
    if (path === history + '/' + id) {
      if (req.method() === 'DELETE') {
        expect(req.headers()['x-csrf-token']).toBe('csrf')
        deleted = true
        return route.fulfill({ status: 204 })
      }
      return route.fulfill({ json: { facts, messages: { total: 6, page: number, size: 5, items: [{
        status: 'SUCCEEDED', question: '哪些物料值得优先复核？', answer: number === 1 ? '城东店历史回答' : '更早的回答', createdAt: time,
      }] } } })
    }
    if (path === stream) {
      expect(req.headers()['x-csrf-token']).toBe('csrf')
      expect(url.searchParams.get('version')).toBe('2')
      calls.push(url.searchParams.get('conversationId') ?? 'new')
      const result = { facts, amountReview: ['仅有权限时展示的金额'], conversationId: id, notice: '', analysis: '请复核城东店调拨数量', retryable: false }
      return route.fulfill({ contentType: 'text/event-stream', body: `event:done\ndata:${JSON.stringify(result)}\n\n` })
    }
    return route.fulfill({ status: 404 })
  })
  await page.goto('/')
  return calls
}

for (const width of [1280, 320]) {
  test(`助手新分析、历史分页、追问、删除与门店隔离（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    const calls = await setup(page)
    const trigger = page.getByRole('button', { name: 'AI 助手' })
    await trigger.click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    const button = (name: string) => drawer.getByRole('button', { name, exact: true })
    await expect(drawer).toContainText('哪些物料值得优先复核')
    await expect(drawer).toContainText('城东盘点单')
    await expect(drawer.getByRole('combobox')).toHaveValue('11')
    await expect.poll(() => drawer.evaluate(el => Math.round(el.getBoundingClientRect().width))).toBe(width === 320 ? 320 : 480)
    await page.screenshot({ path: info.outputPath('assistant.png'), animations: 'disabled' })
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    await drawer.getByText('城东盘点单').click()
    expect(calls).toEqual([])
    await expect(drawer.getByText(/最多扣 2 次额度/)).toBeVisible()
    await expect(button('开始分析')).toBeInViewport()
    expect(await drawer.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('assistant-quota.png'), animations: 'disabled' })
    await button('开始分析').click()
    await expect(drawer).toContainText('请复核城东店调拨数量')
    await expect(drawer).toContainText('连续 2 期负差异')
    await expect(drawer).not.toContainText('仅有权限时展示的金额')
    await expect(drawer).not.toContainText('负差异金额复核')
    await button('历史会话').click()
    await drawer.getByText(period, { exact: true }).click()
    await expect(drawer).toContainText('城东店历史回答')
    await button('下一页').click()
    await expect(drawer).toContainText('更早的回答')
    await button('上一页').click()
    await button('追问核对步骤').click()
    await expect(drawer).toContainText('请复核城东店调拨数量')
    expect(calls).toEqual(['new', id])
    await page.screenshot({ path: info.outputPath('history.png'), animations: 'disabled' })
    await drawer.getByRole('combobox').selectOption('22')
    await expect(drawer).toContainText('城西盘点单')
    await expect(drawer).not.toContainText('城东店历史回答')
    await expect(drawer).not.toContainText('请复核城东店调拨数量')
    await button('腌制消耗').click()
    await expect(drawer).toContainText('两日腌制记录')
    await expect(drawer).toContainText('哪些品类的消耗波动')
    await drawer.getByRole('combobox').selectOption('11')
    await button('盘点差异').click()
    await drawer.getByText('历史会话 ›').click()
    await drawer.getByText(period, { exact: true }).click()
    await button('删除会话').click()
    await button('取消').click()
    await expect(drawer).toContainText('城东店历史回答')
    await button('删除会话').click()
    await button('确认删除').click()
    await expect(drawer).toContainText('暂无会话')
    await page.keyboard.press('Escape')
    await expect(drawer).toBeHidden()
  })
}

test('没有 AI 权限时不显示助手', async ({ page }) => {
  await setup(page, ['inventory:access'])
  await expect(page.getByRole('heading', { name: '门店工作台' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'AI 助手' })).toHaveCount(0)
})

for (const width of [1280, 320]) {
  test(`停止、手动重试和生成中切店不会保留上一门店回答（${width}）`, async ({ page }) => {
    await page.setViewportSize({ width, height: 700 })
    await page.addInitScript(() => {
      const original = window.fetch
      let count = 0
      window.fetch = async (input, init) => {
        const request = new Request(input, init)
        if (!request.url.includes('/analysis/stream')) return original(input, init)
        const url = new URL(request.url)
        const requestId = 'round-' + ++count
        const first = { requestId, conversationId: 'east-only', facts: { period: '2026-12-14', metrics: [], details: ['原店统计'] } }
        const text = count === 1 ? '首次生成' : url.searchParams.get('conversationId') === 'east-only' ? '原会话重试' : '会话错误'
        return new Response(new ReadableStream({
          start(controller) {
            const payload = `event:start\ndata:${JSON.stringify(first)}\n\nevent:delta\ndata:${JSON.stringify({ text })}\n\n`
            controller.enqueue(new TextEncoder().encode(payload))
            request.signal.addEventListener('abort', () => controller.error(new DOMException('取消', 'AbortError')))
          },
        }), { headers: { 'Content-Type': 'text/event-stream' } })
      }
    })
    await setup(page, ['ai:use', 'inventory:access'])
    const stopped: string[] = []
    await page.route('**/streams/*/cancel', route => {
      stopped.push(new URL(route.request().url()).pathname)
      return route.fulfill({ status: 204 })
    })
    await page.getByRole('button', { name: 'AI 助手' }).click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    await expect(drawer.getByRole('button', { name: '腌制消耗' })).toHaveCount(0)
    await drawer.getByText('城东盘点单').click()
    await drawer.getByRole('button', { name: '开始分析' }).click()
    await expect(drawer).toContainText('首次生成')
    await drawer.getByRole('button', { name: '停止生成' }).click()
    await expect(drawer).not.toContainText('首次生成')
    await expect(drawer).toContainText('原店统计')
    await expect.poll(() => stopped.length).toBe(1)
    await drawer.getByRole('button', { name: '重试' }).click()
    await expect(drawer).toContainText('原会话重试')
    await drawer.getByRole('combobox').selectOption('22')
    await expect(drawer).toContainText('城西盘点单')
    await expect.poll(() => stopped).toEqual([1, 2].map(i => `${history}/east-only/streams/round-${i}/cancel`))
    await expect(drawer).not.toContainText('原会话重试')
    await expect(drawer).not.toContainText('原店统计')
  })
}

test('切换门店后忽略迟到的历史详情', async ({ page }) => {
  await setup(page)
  let release!: () => void
  const waiting = new Promise<void>(resolve => { release = resolve })
  await page.route('**/conversations/' + id + '?*', async route => {
    await waiting
    await route.fulfill({ json: { facts, messages: { items: [{ question: '旧店问题', answer: '迟到的结果', createdAt: time }],
      page: 1, size: 5, total: 1 } } }).catch(() => undefined)
  })
  await page.getByRole('button', { name: 'AI 助手' }).click()
  const drawer = page.getByRole('dialog', { name: 'AI 助手' })
  await drawer.getByText('历史会话 ›').click()
  const pending = page.waitForRequest('**/conversations/' + id + '?*')
  await drawer.getByText(period, { exact: true }).click()
  await pending
  await drawer.getByRole('combobox').selectOption('22')
  release()
  await expect(drawer).toContainText('城西盘点单')
  await expect(drawer).not.toContainText('迟到的结果')
})
