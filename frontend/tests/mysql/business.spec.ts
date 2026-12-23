import { test, expect, type Page } from '@playwright/test'
import { accountAction } from '../e2e/helpers/account-menu'
import { calendarDay, enterCalendarDay, enterCalendarRange, openCalendar } from '../e2e/helpers/calendar-date-picker'
import { navigateFromHeader } from '../e2e/helpers/main-navigation'
import { storeMenu, storeSelector } from '../e2e/helpers/store-selection'

const button = (page: Page, name: string) => page.getByRole('button', { name, exact: true })

async function checkLayout(page: Page) {
  await expect.poll(() => page.evaluate(() =>
    document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(1)
}

// 模型密钥为空，实际提交分析并等待 SSE 返回本地统计，不能仅检查确认弹窗。
async function verifyAnalysis(page: Page, name: string) {
  const dialog = page.getByRole('dialog', { name, exact: true })
  await dialog.getByRole('button', { name: '开始分析' }).click()
  await expect(dialog).toContainText('仅展示本地统计')
  await checkLayout(page)
}

async function verifyHistory(page: Page, tab: string, name: string) {
  await page.getByRole('dialog').getByRole('button', { name: '关闭', exact: true }).click()
  await page.getByRole('tab', { name: tab, exact: true }).click()
  await button(page, '查看记录').click()
  await button(page, 'AI 分析').click()
  await verifyAnalysis(page, name)
}

test.beforeEach(async ({ page }) => {
  page.context().on('weberror', event => expect.soft(event.error()).toBeUndefined())
  page.context().on('response', response => {
    if (response.url().includes('/api/') && response.status() >= 400) {
      if (response.status() === 401 && response.url().endsWith('/auth/me')) return
      expect.soft(response.status(), new URL(response.url()).pathname).toBeLessThan(400)
    }
  })
  await page.goto('/login')
  await page.getByPlaceholder('请输入用户名').fill('admin')
  await page.getByPlaceholder('请输入密码').fill('Integration-password-42!')
  await button(page, '登录').click()
  await expect(page).toHaveURL('/')
  await expect(button(page, '账号菜单')).toBeVisible()
  await checkLayout(page)
})

test.afterEach(async ({ page }, info) => {
  await checkLayout(page)
  if (process.env.BROWSER_SCREENSHOTS && !info.title.includes('用户创建')) {
    await page.screenshot({ path: info.outputPath('view.png'), animations: 'disabled' })
  }
})

test('首页、个人资料与退出', async ({ page }) => {
  await accountAction(page, '个人主页')
  await expect(page.getByRole('form', { name: '个人资料' })).toBeVisible()
  await accountAction(page, '退出登录')
  await expect(page).toHaveURL(/\/login/)
})

test('盘点任务、在线台账保存与消息', async ({ page }) => {
  await page.clock.install()
  await page.goto('/inventory?view=fetch')
  const opened = page.context().waitForEvent('page', { timeout: 15000 })
  await button(page, '生成台账').click()
  const ledger = await opened
  await expect(ledger).toHaveURL(/\/ledgers\//)
  const input = ledger.getByRole('textbox', { name: '第1行 腿肉 进货', exact: true })
  await expect(input).toBeVisible()
  await checkLayout(ledger)
  const saved = ledger.waitForResponse(response => response.url().includes('/ledgers/') &&
    response.request().method() === 'PUT', { timeout: 10000 })
  await input.fill('7.25')
  await ledger.getByRole('textbox', { name: '第1行 腿肉 销售', exact: true }).fill('2')
  await ledger.getByRole('textbox', { name: '第1行 腿肉 现存', exact: true }).fill('14')
  await ledger.clock.fastForward(31000)
  const response = await saved
  expect(response.ok()).toBe(true)
  expect((await response.json()).version).toBeGreaterThan(0)
  await ledger.reload()
  await expect(input).toHaveValue('7.25')
  await button(ledger, 'AI 分析').click()
  await verifyAnalysis(ledger, '盘点差异分析')
  // 期初 10 + 进货 7.25 - 销售 2，应存 15.25，实际盘点 14。
  await expect(ledger.getByRole('dialog', { name: '盘点差异分析' })).toContainText('-1.25')
  await ledger.close()
  await page.getByRole('button', { name: /^系统消息/ }).click()
  await expect(page.getByRole('region', { name: '系统消息' })).toContainText('台账')
})

test('要货单查询和汇总', async ({ page }) => {
  await page.goto('/demand?view=fetch&mode=advanced')
  await page.getByRole('checkbox', { name: /选择货单/ }).first().check()
  await button(page, '汇总所选货单').click()
  await expect(page.getByRole('dialog')).toContainText('冷冻腿肉')
  await verifyHistory(page, '我的要货', '进货与价格分析')
})

test('报废单查询和汇总', async ({ page }) => {
  await page.goto('/scrap?view=fetch&mode=advanced')
  await page.getByRole('checkbox', { name: /选择报废单 BF1001/ }).check()
  await button(page, '汇总所选报废单').click()
  await expect(page.getByRole('dialog')).toContainText('腿肉')
  await verifyHistory(page, '我的报废', '报废分析')
})

test('销售与配方耗用', async ({ page }) => {
  await navigateFromHeader(page, '店铺运营', '销售')
  const picker = await openCalendar(page, '销售日期')
  const month = picker.getByRole('grid').first()
  await calendarDay(month, '01').click()
  await calendarDay(month, '02').click()
  await expect(picker).toBeHidden()
  await button(page, '获取销售').click()
  const dialog = page.getByRole('dialog', { name: '销售与原材料耗用' })
  await expect(dialog).toContainText('腿肉')
  await dialog.getByRole('tab', { name: '耗用明细' }).click()
  await expect(dialog).toContainText('香辣鸡腿堡')
  await page.reload()
  await expect(page.getByRole('button', { name: /^查看销售 / })).toBeVisible()
})

test('腌制消耗与本地 AI 分析', async ({ page }) => {
  await navigateFromHeader(page, '日常运营', '腌制')
  await enterCalendarRange(page, '销售日期', '2026-10-26', '2026-10-27')
  await button(page, '获取腌制消耗').click()
  const dialog = page.getByRole('dialog', { name: '每日腌制消耗' })
  await expect(dialog).toContainText('辣肉')
  await expect(dialog).toContainText('0.8')
  await dialog.getByRole('button', { name: 'AI 分析' }).click()
  await verifyAnalysis(page, '腌制消耗分析')
})

test('工时上传、计算、保存和回读', async ({ page }) => {
  await navigateFromHeader(page, '日常运营', '工时')
  await button(page, '开始计算').click()
  await page.getByLabel('考勤 Excel', { exact: true }).setInputFiles(process.env.BROWSER_WORKBOOK!)
  await button(page, '计算并保存工时').click()
  await expect(page).toHaveURL(/\/work-hours\/[a-f0-9-]+$/)
  await page.reload()
  await expect(page.locator('body')).toContainText('员工甲')
})

test('排班创建、添加员工和刷新', async ({ page }) => {
  await navigateFromHeader(page, '日常运营', '排班')
  await button(page, '＋ 创建第一张排班表').click()
  await page.getByLabel('排班名称', { exact: true }).fill('联调排班')
  await enterCalendarDay(page, '开始日期', '2026-11-02')
  await enterCalendarDay(page, '结束日期', '2026-11-08')
  await button(page, '创建排班').click()
  await button(page, '添加员工').click()
  await button(page, '＋ 添加员工').click()
  await page.getByLabel('员工姓名 1', { exact: true }).fill('员工甲')
  await page.getByLabel('员工工号 1', { exact: true }).fill('001')
  await page.getByLabel('员工岗位 1', { exact: true }).fill('前台')
  await button(page, '保存员工').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await page.reload()
  await expect(page.locator('body')).toContainText('员工甲')
})

test('货物资料新增物料和搜索', async ({ page }) => {
  await navigateFromHeader(page, '网站管理', '货物资料')
  await button(page, '物料').click()
  await button(page, '新增物料').click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('物料编码').fill('M-TEST')
  await dialog.getByLabel('物料名称').fill('联调物料')
  await dialog.getByRole('button', { name: '保存', exact: true }).click()
  await expect(dialog).toBeHidden()
  await page.getByLabel('搜索资料').fill('M-TEST')
  await page.getByLabel('搜索资料').press('Enter')
  await expect(page.getByRole('row').filter({ hasText: 'M-TEST' })).toContainText('联调物料')
})

test('生成经营日报并核对缺数提示', async ({ page }) => {
  await button(page, 'AI 助手').click()
  const drawer = page.getByRole('dialog', { name: 'AI 助手' })
  await drawer.getByRole('button', { name: '经营日报' }).click()
  await drawer.getByRole('button', { name: '生成或查看日报' }).click()
  await expect(drawer.getByRole('article', { name: '经营日报详情' })).toContainText('缺少当日记录')
})

test('AI 助手新增和检索门店知识', async ({ page }) => {
  await button(page, 'AI 助手').click()
  await button(page, '门店知识库').click()
  const panel = page.getByRole('region', { name: '本店知识库' })
  const action = (name: string) => panel.getByRole('button', { name, exact: true }).click()
  await action('管理文档')
  await action('新增文档')
  await panel.getByLabel('标题').fill('交班规定')
  await panel.getByLabel('出处').fill('门店培训')
  await panel.getByLabel('正文').fill('交接班需要清点库存并签字。')
  await action('保存文档')
  await expect(panel).toContainText('V1')
  await action('查找答案')
  await panel.getByLabel('问题或关键词').fill('交接班')
  await action('检索原文')
  await expect(panel).toContainText('门店培训')
})

test('AI 调用设置保存与回读', async ({ page }) => {
  // 从主导航进入管理页，避免连续硬刷新时上一个页面的任务事件流尚未被服务端回收。
  await navigateFromHeader(page, '网站管理', 'AI 调用设置')
  const limit = page.getByLabel('每人每日调用次数')
  await limit.fill('107')
  await button(page, '保存设置').click()
  await expect(page.getByText('设置已保存。')).toBeVisible()
  await page.reload()
  await expect(limit).toHaveValue('107')
})

test('角色管理创建与回读', async ({ page }) => {
  await navigateFromHeader(page, '网站管理', '角色管理')
  await button(page, '新建角色').click()
  await page.getByLabel('角色名称').fill('联调专员')
  await button(page, '保存角色').click()
  await expect(page.getByRole('table')).toContainText('联调专员')
})

test('用户创建及普通角色分配', async ({ page }) => {
  await navigateFromHeader(page, '网站管理', '用户管理')
  await button(page, '创建用户').click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('用户名', { exact: true }).fill('browser-user')
  await dialog.getByRole('combobox', { name: '初始角色' }).press('ArrowDown')
  await page.getByRole('option', { name: '普通用户', exact: true }).click()
  await button(page, '随机密码').click()
  await button(page, '确认创建').click()
  await expect(page.getByRole('dialog', { name: '用户已创建' })).toContainText('browser-user')
})

test('绑定门店、切换销售记录和刷新恢复门店', async ({ page }) => {
  await button(page, '满意堡账号').click()
  await page.locator('.table-toolbar').getByRole('button', { name: '添加账号' }).click()
  const dialog = page.getByRole('dialog', { name: '添加满意堡账号' })
  await dialog.getByLabel('满意堡账号', { exact: true }).fill('second-store')
  await dialog.getByLabel('密码', { exact: true }).fill('Test-store-password!')
  await dialog.getByRole('combobox', { name: '地区' }).fill('沧州')
  await page.getByRole('option', { name: '沧州市', exact: true }).click()
  await dialog.getByRole('button', { name: '保存账号' }).click()
  await expect(page.getByRole('row').filter({ hasText: 'second-store' })).toBeVisible()
  await page.goto('/sales')
  await storeSelector(page).click()
  await storeMenu(page).getByRole('menuitem', { name: /second-store/ }).click()
  await expect(storeSelector(page)).toHaveAttribute('title', /second-store/)
  await page.reload()
  await expect(storeSelector(page)).toHaveAttribute('title', /second-store/)
  await expect(page.getByText(/暂无销售记录/)).toBeVisible()
})
