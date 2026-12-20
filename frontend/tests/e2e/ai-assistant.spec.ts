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
  test(`业务操作预览与确认（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 800 })
    await setup(page, ['ai:use', 'sales:access', 'inventory:access', 'scrap:access', 'demand:access', 'marinade:access'])
    const path = root + '/11/ai/actions'
    const action = { id, accountId: 11, username: 'east', module: 'sales', operation: 'RENAME', targetId: ledger,
      targetVersion: 2, period, beforeValue: '早班', afterValue: '午市复核', createdAt: time, expiresAt: time, state: 'PENDING' }
    const choices: string[] = []
    await page.route('**' + path + '**', route => {
      const req = route.request()
      if (req.method() === 'GET') return route.fulfill({ json: [action] })
      expect(req.headers()['x-csrf-token']).toBe('csrf')
      if (req.url().endsWith('/preview')) {
        expect(req.postDataJSON()).toEqual({ command: '把最新销售记录改名为“午市复核”', useAi: false })
        action.state = 'PENDING'
      } else {
        const choice = req.url().split('/').pop()!
        expect(req.url()).toContain(id + '/')
        expect(req.postData()).toBeFalsy()
        choices.push(choice)
        action.state = choice === 'confirm' ? 'EXECUTED' : 'CANCELLED'
      }
      return route.fulfill({ json: action })
    })
    await page.getByRole('button', { name: 'AI 助手' }).click()
    await page.getByRole('button', { name: '业务操作' }).click()
    const panel = page.getByRole('region', { name: '本店业务操作' })
    const button = (name: string) => panel.getByRole('button', { name, exact: true })
    await button('销售记录').click()
    await button('生成预览').click()
    await expect(panel).toContainText('午市复核')
    await expect(panel).toContainText('账号 #11')
    expect(choices).toEqual([])
    expect(await panel.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('action.png'), animations: 'disabled' })
    await button('取消操作').click()
    await expect(panel).toContainText('已取消')
    await button('新操作').click()
    await button('销售记录').click()
    await button('生成预览').click()
    await button('操作记录').click()
    await panel.getByRole('button', { name: /销售记录改名/ }).click()
    await button('确认执行').click()
    await expect(panel).toContainText('已执行')
    expect(choices).toEqual(['cancel', 'confirm'])
    await page.getByLabel('助手当前门店').selectOption('22')
    await expect(panel.getByLabel('操作指令')).toHaveValue('')
    await expect(panel).not.toContainText('早班')
  })

  test(`知识库文档与原文引用（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 800 })
    await setup(page, ['ai:use', 'sales:access', 'inventory:access', 'scrap:access', 'demand:access', 'marinade:access'])
    const path = root + '/11/ai/knowledge'
    let version = 0
    const calls: string[] = []
    const doc = { id, title: '交接班流程', source: '值班手册第 3 页', content: '交接班时双方签字。', expiresOn: null }
    await page.route('**' + path + '**', route => {
      const req = route.request()
      if (req.method() === 'GET') return route.fulfill({ json: version ? [{ ...doc, version }] : [] })
      expect(req.headers()['x-csrf-token']).toBe('csrf')
      if (req.url().endsWith('/query')) {
        const body = req.postDataJSON()
        expect(body.question).toBe('如何交接班')
        if (calls.length) expect(body.fingerprint).toBe('reviewed')
        calls.push(body.question)
        return route.fulfill({ json: { fingerprint: 'reviewed', citations: [
          { ...doc, version, excerpt: '交接班表在前台。', line: 2 }, { ...doc, version, excerpt: doc.content, line: 1 },
        ], answer: body.fingerprint ? 2 : null, notice: '' } })
      }
      if (req.method() === 'DELETE') {
        expect(req.url()).toContain(id + '?version=2')
        version = 0
      } else {
        const body = req.postDataJSON()
        expect(body.content).toBe(doc.content)
        if (version) expect(body.version).toBe(version)
        version++
      }
      return route.fulfill({ status: 204 })
    })
    await page.getByRole('button', { name: 'AI 助手' }).click()
    await page.getByRole('button', { name: '门店知识库' }).click()
    const panel = page.getByRole('region', { name: '本店知识库' })
    const button = (name: string) => panel.getByRole('button', { name, exact: true })
    await button('管理文档').click()
    await button('新增文档').click()
    await panel.getByLabel('标题').fill(doc.title)
    await panel.getByLabel('出处').fill(doc.source)
    await panel.getByLabel('正文').fill(doc.content)
    await button('保存文档').click()
    await expect(panel).toContainText('V1')
    await button('编辑').click()
    await button('保存文档').click()
    await expect(panel).toContainText('V2')
    await button('查找答案').click()
    await panel.getByLabel('问题或关键词').fill('如何交接班')
    await button('检索原文').click()
    await expect(panel).toContainText('候选原文 1')
    expect(calls).toHaveLength(1)
    await button('AI 选取答案').click()
    await expect(panel.locator('article').first()).toContainText('AI 选中的原文答案')
    await expect(panel.locator('article').first()).toContainText(doc.content)
    await expect(panel).toContainText('V2 · 第 1 行')
    await expect(panel).toContainText(doc.source)
    expect(await panel.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('knowledge.png'), animations: 'disabled' })
    await panel.getByLabel('问题或关键词').fill('新问题')
    await expect(panel).not.toContainText(doc.content)
    await button('管理文档').click()
    await button('删除').click()
    await button('确认删除').click()
    await expect(panel).toContainText('本店暂无文档')
    expect(version).toBe(0)
  })

  test(`切店清空知识库问题与候选（${width}）`, async ({ page }) => {
    await page.setViewportSize({ width, height: 760 })
    await setup(page)
    await page.route('**/ai/knowledge/query', route => route.fulfill({ json: route.request().url().includes('/11/')
      ? { citations: [{ id, title: '东店制度', version: 1, source: '东店资料', line: 2, excerpt: '东店交班表' }], fingerprint: 'east' }
      : { citations: [], notice: '没有找到有效依据' } }))
    await page.getByRole('button', { name: 'AI 助手' }).click()
    await page.getByRole('button', { name: '门店知识库' }).click()
    const panel = page.getByRole('region', { name: '本店知识库' })
    const input = panel.getByLabel('问题或关键词')
    await input.fill('交班表')
    await panel.getByText('检索原文').click()
    await expect(panel).toContainText('东店资料')
    await page.getByLabel('助手当前门店').selectOption('22')
    await expect(input).toHaveValue('')
    await expect(panel).not.toContainText('东店资料')
    await input.fill('交班表')
    await panel.getByText('检索原文').click()
    await expect(panel).toContainText('没有找到有效依据')
    await expect(panel.getByText('AI 选取答案')).toHaveCount(0)
  })

  test(`门店对比覆盖与权限变化（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 800 })
    await setup(page, ['inventory:access', 'sales:access', 'marinade:access', 'scrap:access', 'demand:access', 'goods:price:view', 'ai:use'])
    const calls: string[] = []
    await page.route('**/api/ai/store-comparison', route => {
      const req = route.request()
      const body = req.postDataJSON()
      expect(req.headers()['x-csrf-token']).toBe('csrf')
      expect(body.accounts).toEqual([11, 22])
      expect(body.start).toBe(body.end)
      expect(body.conversationId).toBeUndefined()
      calls.push(body.module)
      if (calls.length === 4) return route.fulfill({ status: 403, json: { message: '没有该指标的对比权限' } })
      const price = body.module === 'demand'
      return route.fulfill({ json: { summary: {
        title: price ? '标准进价' : '净销量', excluded: 1,
        sources: [{ id: ledger, items: 1 }, { id, items: 2 }],
        rows: [{ name: price ? '鸡肉' : '全店净销量', code: '', unit: price ? '元/千克' : '份', median: '100', coverage: 2,
          points: [{ value: '110', delta: '10' }, { value: '90', delta: '-10' }] }],
      }, analysis: body.explain ? '门店 1 高于中位数。' : '' } })
    })
    await page.getByRole('button', { name: 'AI 助手' }).click()
    await page.getByRole('button', { name: '门店对比' }).click()
    const panel = page.getByRole('region', { name: '多门店经营对比' })
    const compare = panel.getByRole('button', { name: '核对数据' })
    await expect(compare).toBeDisabled()
    await panel.getByRole('checkbox', { name: /城西店/ }).check()
    await compare.click()
    await expect(panel).toContainText('覆盖 2/2 店')
    await expect(panel).toContainText('+10份')
    await panel.getByRole('button', { name: /AI 解读/ }).click()
    await expect(panel).toContainText('门店 1 高于中位数')
    await panel.evaluate(el => { el.scrollTop = el.scrollHeight })
    await page.screenshot({ path: info.outputPath('comparison.png'), animations: 'disabled' })
    expect(await panel.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await panel.getByText('调整条件').click()
    await panel.getByLabel('对比指标').selectOption('demand')
    await expect(panel).not.toContainText('门店 1 高于中位数')
    await compare.click()
    await expect(panel).toContainText('110元/千克')
    await expect(panel.getByRole('button', { name: /AI 解读/ })).toHaveCount(0)
    await compare.click()
    await expect(panel.getByRole('alert')).toBeVisible()
    await expect(panel).not.toContainText('110元/千克')
    expect(calls).toEqual(['sales', 'sales', 'demand', 'demand'])
  })

  test(`异常预警来源与误报反馈（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    await setup(page, ['inventory:access', 'sales:access', 'marinade:access', 'scrap:access', 'demand:access', 'ai:use'])
    let state = 'ACTIVE'
    let version = 0
    await page.route(`**${root}/11/ai/alerts/**`, route => {
      const request = route.request()
      const url = new URL(request.url())
      expect(request.method()).toBe('POST')
      expect(request.headers()['x-csrf-token']).toBe('csrf')
      if (url.pathname.endsWith('/scan')) {
        const recovered = state === 'RECOVERED'
        return route.fulfill({ json: [{
          module: 'sales', title: '净销量', rule: '偏离中位数至少 30% 且相差至少 10，零基线仅看绝对差',
          latest: period, samples: 3, comparable: 1, currentItems: 1,
          alerts: [{ id, state, version, direction: recovered ? 'NORMAL' : 'HIGH', fresh: true,
            firstDay: period, check: '核对营业天数、退货、促销和销售原件是否完整。',
            evidence: { name: '全店净销量', code: '', unit: '份', baseline: '100',
              current: { start: period, end: period, id: ledger, value: recovered ? '105' : '168' },
              history: [11, 12, 13].map(day => ({ start: '2026-12-' + day, end: '2026-12-' + day, id: String(day), value: '100' })) } }],
        }] })
      }
      expect(url.searchParams.get('version')).toBe(String(version))
      if (url.pathname.endsWith('/explain')) return route.fulfill({ json: { analysis: '先检查促销记录。' } })
      state = url.searchParams.get('dismiss') === 'true' ? 'DISMISSED' : 'ACTIVE'
      version++
      return route.fulfill({ status: 204 })
    })
    await page.getByRole('button', { name: 'AI 助手' }).click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    const button = (name: string) => drawer.getByRole('button', { name })
    await button('异常预警').click()
    await expect(drawer).toContainText('168份 · 中位数 100份')
    await page.screenshot({ path: info.outputPath('alerts.png'), animations: 'disabled' })
    await drawer.getByText('核查来源', { exact: false }).click()
    await expect(drawer.getByText('记录 ' + ledger)).toBeVisible()
    expect(await drawer.locator('.alerts .scroll').evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await button('AI 解读').click()
    await expect(drawer).toContainText('先检查促销记录')
    await button('标记误报').click()
    await expect(drawer).toContainText('已标误报')
    await button('撤销误报').click()
    await expect(button('标记误报')).toBeVisible()
    state = 'RECOVERED'
    await button('重新扫描').click()
    await expect(drawer).toContainText('已恢复')
    await expect(button('标记误报')).toHaveCount(0)
  })

  test(`次日腌制预测、回测与库存扣减（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    await setup(page, ['inventory:access', 'sales:access', 'marinade:access', 'scrap:access', 'demand:access', 'ai:use'])
    const path = `${root}/11/sales/marinade`
    const calls: boolean[] = []
    await page.route(`**${path}?*`, route => route.fulfill({ json: { page: 1, total: 1, size: 10, items: [
      { id: ledger, name: '近八周记录', startDate: '2026-10-21', endDate: '2026-12-15', version: 1 },
    ] } }))
    await page.route(`**${path}/${ledger}/forecast`, route => {
      const { version, fingerprint, inputs, explain } = route.request().postDataJSON()
      expect(version).toBe(1)
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      if (calls.length) {
        expect(fingerprint).toBe('unchanged')
        expect(inputs['辣肉']).toEqual({ demand: null, stock: '1.25' })
        expect(inputs['鸡腿']).toEqual({ demand: '3', stock: null })
      }
      calls.push(explain)
      const empty = { count: 0, average: null, error: null }
      return route.fulfill({ json: { target: '2026-12-16', fingerprint: 'unchanged', incompleteDays: 0, issueDays: 0,
        lines: [
          { name: '辣肉', unit: '包', recent: { count: 7, average: '2', error: '1.2' },
            weekday: { count: 4, average: '4', error: '0.5' }, tests: 28, method: '同星期误差较小',
            prediction: '4', demand: '4', stock: inputs['辣肉']?.stock ?? null, suggestion: inputs['辣肉'] ? '2.8' : null },
          { name: '鸡腿', unit: '个', recent: empty, weekday: empty, tests: 0, method: '样本不足，请补录需求',
            prediction: null, demand: inputs['鸡腿']?.demand ?? null, stock: null, suggestion: null },
        ], analysis: explain ? '请确认鸡腿库存' : '', notice: '' } })
    })
    await page.getByRole('button', { name: 'AI 助手' }).click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    const button = (name: string) => drawer.getByRole('button', { name })
    await button('腌制消耗').click()
    await button('近八周记录').click()
    await button('次日预测').click()
    await expect(drawer).toContainText('2026-12-16 · 星期三')
    await expect(drawer).toContainText('1.2 / 0.5')
    await expect(drawer).toContainText('样本不足')
    await drawer.getByLabel('可用库存', { exact: true }).first().fill('1.25')
    await expect(button('扣减库存并试算')).toBeInViewport()
    await page.screenshot({ path: info.outputPath('forecast.png'), animations: 'disabled' })
    await drawer.getByLabel('手填需求').last().fill('3')
    await button('扣减库存并试算').click()
    await expect(drawer).toContainText('建议新增 2.8 包')
    await expect(drawer).toContainText('请补充库存后再试算')
    await expect(drawer.getByRole('article', { name: '鸡腿' })).toContainText('采用手填需求 3')
    await expect(drawer.getByRole('article', { name: '鸡腿' })).not.toContainText('请补录需求')
    expect(calls).toEqual([false, false])
    expect(await drawer.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('review.png'), animations: 'disabled' })
    await button('AI 解读预测').click()
    await expect(drawer).toContainText('请确认鸡腿库存')
    expect(calls).toEqual([false, false, true])
    await button('修改数量').click()
    await expect(drawer.getByLabel('手填需求').last()).toHaveValue('3')
    await button('返回腌制分析').click()
    await expect(button('开始分析')).toBeVisible()
  })

  test(`智能要货按销售试算、人工复核与自选解读（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    await setup(page, ['inventory:access', 'sales:access', 'marinade:access', 'scrap:access', 'demand:access', 'ai:use'])
    const path = `${root}/11/sales`
    const calls: boolean[] = []
    await page.route(`**${path}?*`, route => route.fulfill({ json: { page: 1, total: 1, size: 10, items: [
      { id, name: '城东三日销售', startDate: '2026-12-01', endDate: '2026-12-03', version: 0 },
    ] } }))
    await page.route(`**${path}/${id}/replenishment`, route => {
      if (route.request().method() === 'GET') return route.fulfill({ json: {
        fingerprint: 'saved', period: '2026-12-01 至 2026-12-03', days: 3, issues: 0, categories: 0,
        items: [{ code: '01', name: '鸡肉', unit: '千克', daily: '3.33333333',
          packs: [{ code: 'D1', size: '2', unit: '箱' }, { code: 'D2', size: '1', unit: '袋' }] }],
      } })
      const { explain, fingerprint, cycle, rows } = route.request().postDataJSON()
      expect(fingerprint).toBe('saved')
      expect(cycle).toBe(3)
      expect(rows[0]).toMatchObject({ code: '01', daily: null, safety: '1', transit: '1', pack: 'D1', life: 2 })
      calls.push(explain)
      const missing = rows[0].stock === null
      return route.fulfill({ json: { lines: [missing
        ? { code: '01', packs: null, expected: null, gap: null, quantity: null, warnings: ['缺少现存'] }
        : { code: '01', packs: '4', expected: '10', gap: '7', quantity: '8', warnings: ['剩余保质期短于配送周期'] }],
        analysis: explain ? '请先核实到货时间' : '', notice: '' } })
    })
    await page.getByRole('button', { name: 'AI 助手' }).click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    const button = (name: string) => drawer.getByRole('button', { name })
    await button('智能要货').click()
    await button('城东三日销售').click()
    await drawer.getByLabel('配送规格').selectOption('D1')
    await drawer.getByLabel('安全库存').fill('1')
    await drawer.getByLabel('周期内在途').fill('1')
    await drawer.getByLabel('到货剩余保质期').fill('2')
    await expect(button('生成复核清单')).toBeInViewport()
    await page.screenshot({ path: info.outputPath('plan-input.png'), animations: 'disabled' })
    await button('生成复核清单').click()
    await expect(drawer).toContainText('缺少现存')
    await button('修改数量').click()
    await drawer.getByLabel('可用现存').fill('3')
    await button('生成复核清单').click()
    await expect(drawer).toContainText('建议 4 箱（8 千克）')
    await expect(drawer).toContainText('剩余保质期短于配送周期')
    await drawer.getByLabel('已人工复核').check()
    await expect(drawer).toContainText('已核 1 项')
    expect(calls).toEqual([false, false])
    expect(await drawer.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('plan-review.png'), animations: 'disabled' })
    await button('AI 解读清单').click()
    await expect(drawer).toContainText('请先核实到货时间')
    expect(calls).toEqual([false, false, true])
    await button('修改数量').click()
    await expect(drawer.getByLabel('可用现存')).toHaveValue('3')
    await drawer.getByLabel('助手当前门店').selectOption('22')
    await expect(drawer.getByLabel('可用现存')).toHaveCount(0)
  })

  test(`跨模块关联按台账次月分析和追问（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    await setup(page, ['inventory:access', 'sales:access', 'marinade:access', 'scrap:access', 'demand:access', 'ai:use'])
    const calls: string[] = []
    await page.route(`**${root}/11/inventory/ledgers/${ledger}/correlation/analysis/stream?*`, route => {
      const params = new URL(route.request().url()).searchParams
      expect(params.get('version')).toBe('2')
      calls.push(params.get('conversationId') ?? 'new')
      const result = {
        facts: { period: '2027-01-01 至 2027-01-31', topic: '跨模块关联', metrics: [{ label: '可比行', value: 1 }],
          details: ['鸡肉（千克） · 推算 35，理论 30，差额 5', '待核实：调拨是否完整入账。'] },
        conversationId: id, notice: '', analysis: '请核对调拨数量', retryable: false,
      }
      return route.fulfill({ contentType: 'text/event-stream', body: `event:done\ndata:${JSON.stringify(result)}\n\n` })
    })
    await page.getByRole('button', { name: 'AI 助手' }).click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    const button = (name: string) => drawer.getByRole('button', { name, exact: true })
    await button('跨模块关联').click()
    await expect(drawer).toContainText('对照 2027-01')
    await drawer.getByText('城东盘点单').click()
    await expect(button('开始分析')).toBeInViewport()
    await button('开始分析').click()
    await expect(drawer).toContainText('请核对调拨数量')
    await drawer.getByText(/推算 35/).scrollIntoViewIfNeeded()
    await expect(drawer.getByText(/推算 35/)).toBeInViewport()
    expect(await drawer.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('correlation.png'), animations: 'disabled' })
    await button('追问核对步骤').click()
    await expect.poll(() => calls).toEqual(['new', id])
  })

  test(`助手新分析、历史分页、追问、删除与门店隔离（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    const calls = await setup(page)
    const trigger = page.getByRole('button', { name: 'AI 助手' })
    await trigger.click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    const button = (name: string) => drawer.getByRole('button', { name, exact: true })
    await expect(drawer.getByRole('button', { name: '跨模块关联' })).toHaveCount(0)
    await expect(drawer.getByRole('button', { name: '智能要货' })).toHaveCount(0)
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

for (const width of [1280, 320]) {
  test(`经营日报按营业日生成、更新并从消息回看（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 820 })
    await setup(page, ['inventory:access', 'demand:access', 'sales:access', 'ai:use'])
    const requests: string[] = []
    const day = '2025-01-02'
    const report = { day, generatedAt: time, analysis: '核对进货记录是否齐全。', notice: '', sections: [
      { module: 'sales', status: 'READY', title: '销售', dataTime: time, lines: ['正向 0，退货 0，净销量 0'] },
      { module: 'demand', status: 'MISSING', title: '进货', dataTime: null, lines: [] },
      { module: 'scrap', status: 'DENIED', title: '报废', dataTime: null, lines: [] },
      { module: 'inventory', status: 'READY', title: '盘点', dataTime: time, lines: ['负差异 3 行'] },
    ] }
    await page.route('**/api/manyibao-accounts/11/ai/daily?*', route => {
      const request = route.request()
      expect(request.headers()['x-csrf-token']).toBe('csrf')
      expect(request.method()).toBe('POST')
      const params = new URL(request.url()).searchParams
      expect(params.get('day')).toBe(day)
      requests.push(params.get('refresh')!)
      return route.fulfill({ status: 202, json: { taskId: id } })
    })
    await page.route('**/api/background-tasks', route => route.fulfill({ json: requests.length ? [
      { id, accountId: 11, kind: 'AI_DAILY', businessDay: day, status: 'SUCCEEDED', unread: false, createdAt: time, finishedAt: time },
    ] : [] }))
    await page.route('**/api/background-tasks/' + id + '/result', route => route.fulfill({ json: report }))
    await page.route('**/api/background-tasks/' + id + '/read', route => route.fulfill({ status: 204 }))
    await page.getByRole('button', { name: 'AI 助手' }).click()
    const drawer = page.getByRole('dialog', { name: 'AI 助手' })
    await drawer.getByRole('button', { name: '经营日报' }).click()
    await drawer.getByLabel('营业日', { exact: true }).fill(day)
    await drawer.getByRole('button', { name: '生成或查看日报' }).click()
    await expect(drawer).toContainText('后台正在生成')
    await expect(drawer).toContainText('净销量 0')
    await expect(drawer).toContainText('缺少当日记录')
    await expect(drawer).toContainText('无此模块权限')
    await drawer.getByText('净销量', { exact: false }).scrollIntoViewIfNeeded()
    await page.screenshot({ path: info.outputPath('daily-panel.png'), animations: 'disabled' })
    expect(await drawer.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await drawer.getByRole('button', { name: '更新日报' }).click()
    await expect(drawer).toContainText('负差异 3 行')
    expect(requests).toEqual(['false', 'true'])
    await page.keyboard.press('Escape')
    await expect(drawer).toBeHidden()
    await page.getByRole('button', { name: '系统消息' }).click()
    await expect(page.getByText('经营日报 · ' + day)).toHaveCount(1)
    await page.getByRole('button', { name: '查看结果' }).click()
    const dialog = page.getByRole('dialog', { name: '经营日报' })
    await expect(dialog).toContainText('净销量 0')
    await expect(dialog).toContainText('获取于')
    await page.screenshot({ path: info.outputPath('daily-bell.png'), animations: 'disabled' })
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  })
}

test('日报轮询断网后重试找回原任务，不主动重新计费', async ({ page }) => {
  await setup(page, ['inventory:access', 'ai:use'])
  const requests: string[] = []
  let count = 0
  await page.route('**/api/manyibao-accounts/11/ai/daily?*', route => {
    requests.push(new URL(route.request().url()).searchParams.get('refresh')!)
    return route.fulfill({ status: 202, json: { taskId: id } })
  })
  await page.route('**/api/background-tasks/' + id + '/result', route => {
    if (++count === 1) return route.abort()
    return route.fulfill({ json: { day: period, generatedAt: time, sections: [], analysis: '', notice: '没有可用的单日记录' } })
  })
  await page.getByRole('button', { name: 'AI 助手' }).click()
  const drawer = page.getByRole('dialog', { name: 'AI 助手' })
  await drawer.getByRole('button', { name: '经营日报' }).click()
  await drawer.getByRole('button', { name: '生成或查看日报' }).click()
  await drawer.getByRole('button', { name: '重试生成' }).click()
  await expect(drawer).toContainText('没有可用的单日记录')
  expect(requests).toEqual(['false', 'false'])
})
