import { storeSelector, selectStore, storeMenu } from './helpers/store-selection'
import { openNavigationMenu } from './helpers/main-navigation'
import { expect, test, type Page } from '@playwright/test'
import ExcelJS from 'exceljs'
import { readFile } from 'node:fs/promises'
import { calculateInventoryRow } from '../../src/utils/inventory-calculator'
import type {
  InventoryDocument,
  InventoryLedger,
  InventoryMaterial,
} from '../../src/types/inventory'

const now = '2026-10-26T10:00:00Z'
const accounts = [11, 22].map((id, index) => ({
  id,
  username: index ? 'store-b' : 'store-a',
  provinceCode: '13',
  cityCode: '130900',
  storeName: index ? '门店B' : '门店A',
  remark: '业务账号',
  createdAt: now,
  updatedAt: now,
}))
const user = {
  id: 3,
  username: 'member@example.com',
  roles: ['USER'],
  permissions: ['ai:use', 'inventory:access', 'demand:access', 'sales:access', 'scrap:access', 'goods:price:view'],
  directPermissions: [],
  superAdmin: false,
  enabled: true,
  createdAt: now,
}
function material(account: number): InventoryMaterial {
  return {
    index: 0,
    code: 'M1',
    name: account === 11 ? '鸡肉A' : '鸡肉B',
    unit: '千克',
    factQty: account === 11 ? '100' : '200',
    theryQty: null,
    adjustedQty: null,
    accQty: null,
  }
}
function document(account: number, index: number): InventoryDocument {
  return {
    id: account * 100 + index,
    accountId: account,
    remoteId: String(900 + index),
    storeId: String(account),
    storeName: account === 11 ? '门店A' : '门店B',
    orgCode: 'ORG',
    busiDate: '2026-09-' + String(30 - index).padStart(2, '0'),
    billNo: (account === 11 ? 'A' : 'B') + '-INV' + index,
    status: '',
    hasDetails: true,
    fetchedAt: now,
    ledgers: [],
  }
}
function book(
  account: number,
  index: number,
  doc: InventoryDocument,
): InventoryLedger {
  return {
    id:
      '00000000-0000-4000-8000-' +
      String(account * 100 + index).padStart(12, '0'),
    accountId: account,
    documentId: doc.id,
    version: 0,
    name:
      (account === 11 ? 'A' : 'B') +
      '台账 ' +
      String(index + 1).padStart(2, '0'),
    inventoryDate: doc.busiDate,
    module: '盘点',
    createdAt: now,
    updatedAt: now,
    info: doc,
    period: '2026-10',
    rows: [
      {
        source: material(account),
        inputs: {},
        calculated: calculateInventoryRow(material(account), {}),
      },
    ],
  }
}
async function setup(
  page: Page,
  options: { delayFirstStore?: boolean; failFirstFetch?: boolean; failFirstDelete?: boolean; exportRows?: number; referencePrice?: string; hidePrices?: boolean; ledgerNotice?: boolean; superAdmin?: boolean } = {},
) {
  const documents = new Map(
    accounts.map((account) => [
      account.id,
      Array.from({ length: 21 }, (_, index) => document(account.id, index)),
    ]),
  )
  const books = new Map(
    accounts.map((account) => [
      account.id,
      Array.from({ length: account.id === 11 ? 12 : 1 }, (_, index) =>
        book(
          account.id,
          index,
          documents.get(account.id)![index < 2 ? 0 : index - 1]!,
        ),
      ),
    ]),
  )
  const fetches: { account: number; page: number }[] = [],
    listings: { account: number; page: number; size: number }[] = []
  const deletions: { account: number; id: string; version: number }[] = []
  let deleteFailed = false
  if (options.referencePrice) for (const values of books.values()) for (const value of values) for (const row of value.rows) row.referencePrice = options.referencePrice
  if (options.exportRows) {
    books.get(11)![0]!.rows = Array.from({ length: options.exportRows }, (_, index) => {
      const source = { ...material(11), index, code: 'M' + (index + 1), name: index === 0 ? '鸡肉A' : index === options.exportRows! - 1 ? '尾项物料中文' : '物料A' + (index + 1), factQty: index === 1 ? '0.00000001' : '100' }
      return { source, inputs: {}, calculated: calculateInventoryRow(source, {}) }
    })
  }
  let release = () => {},
    failed = false,
    serial = 50
  const gate = new Promise<void>((resolve) => {
    release = resolve
  })
  const enriched = (account: number, row: InventoryDocument) => ({
    ...row,
    ledgers: books
      .get(account)!
      .filter((item) => item.documentId === row.id)
      .map((item) => ({ id: item.id, name: item.name })),
  })
  await page.context().route(/^https?:\/\/[^/]+\/api\//, async (route) => {
    const url = new URL(route.request().url()),
      path = url.pathname.replace('/api', ''),
      method = route.request().method()
    if (path === '/auth/me') return route.fulfill({ json: {
      ...user, roles: options.superAdmin ? ['SUPER_ADMIN'] : user.roles, superAdmin: options.superAdmin ?? false,
      permissions: options.hidePrices ? user.permissions.filter(permission => permission !== 'goods:price:view') : user.permissions,
    } })
    if (path === '/auth/csrf')
      return route.fulfill({
        json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' },
      })
    if (path === '/manyibao-accounts')
      return route.fulfill({ json: { items: accounts, total: 2 } })
    const own = path.match(/^\/manyibao-accounts\/(\d+)$/)
    if (own)
      return route.fulfill({
        json: accounts.find((item) => item.id === Number(own[1])),
      })
    const target = path.match(/^\/manyibao-accounts\/(\d+)\/inventory(.*)$/)
    if (!target) return route.fulfill({ status: 404 })
    const account = Number(target[1]),
      suffix = target[2] || '',
      selectedPage = Number(url.searchParams.get('page') || '1')
    if (!documents.has(account)) return route.fulfill({ status: 404 })
    if (suffix === '/query') {
      expect(method).toBe('POST')
      expect(route.request().headers()['x-csrf-token']).toBe('csrf')
      fetches.push({ account, page: selectedPage })
      if (options.failFirstFetch && !failed) {
        failed = true
        return route.fulfill({
          status: 503,
          json: { message: '满意堡暂不可用，请稍后重试' },
        })
      }
      if (options.delayFirstStore && account === 11) await gate
      return route
        .fulfill({
          json: {
            items: documents
              .get(account)!
              .slice((selectedPage - 1) * 10, selectedPage * 10)
              .map((row) => enriched(account, row)),
            total: 21,
            page: selectedPage,
            size: 10,
          },
        })
        .catch(() => {})
    }
    if (suffix === '/ledgers') {
      const size = Number(url.searchParams.get('size') || '10')
      listings.push({ account, page: selectedPage, size })
      expect(size).toBe(10)
      return route.fulfill({
        json: {
          items: books
            .get(account)!
            .slice((selectedPage - 1) * size, selectedPage * size),
          total: books.get(account)!.length,
          page: selectedPage,
          size,
        },
      })
    }
    const saved = suffix.match(/^\/ledgers\/([^/]+)(\/name)?$/)
    if (saved) {
      const value = books.get(account)!.find((item) => item.id === saved[1])
      if (!value) return route.fulfill({ status: 404 })
      if (method === 'DELETE') {
        expect(route.request().headers()['x-csrf-token']).toBe('csrf')
        const version = Number(url.searchParams.get('version'))
        deletions.push({ account, id: value.id, version })
        if (options.failFirstDelete && !deleteFailed) {
          deleteFailed = true
          return route.fulfill({ status: 500, json: { message: '台账删除失败，请重试' } })
        }
        if (version !== value.version) return route.fulfill({ status: 409, json: { message: '台账已在其他页面更新，请刷新列表后再删除' } })
        books.get(account)!.splice(books.get(account)!.indexOf(value), 1)
        return route.fulfill({ status: 204, body: '' })
      }
      if (saved[2]) {
        expect(method).toBe('PATCH')
        expect(route.request().headers()['x-csrf-token']).toBe('csrf')
        const body = route.request().postDataJSON() as { version: number; name: string }
        if (body.version !== value.version) return route.fulfill({ status: 409, json: { message: '台账已在其他页面更新，请刷新后再重命名' } })
        value.name = body.name.trim()
        value.version++
        return route.fulfill({ json: value })
      }
      if (method === 'PUT') {
        const body = route.request().postDataJSON() as {
          version: number
          inputs: Record<string, Record<string, string>>
          remarks?: Record<string, string>
        }
        value.rows.forEach((row) => {
          row.inputs = body.inputs[row.source.index] || {}
          if (body.remarks) row.remark = body.remarks[row.source.index] ?? null
          row.calculated = calculateInventoryRow(
            row.source,
            body.inputs[row.source.index] || {},
            row.referencePrice,
          )
        })
        value.version++
      }
      return route.fulfill({ json: value })
    }
    const detail = suffix.match(/^\/(\d+)(?:\/(fetch|ledgers))?$/)
    if (detail) {
      const row = documents
        .get(account)!
        .find((item) => item.id === Number(detail[1]))
      if (!row) return route.fulfill({ status: 404 })
      if (detail[2] === 'ledgers') {
        const value = book(account, ++serial, row)
        if (options.referencePrice) value.rows.forEach(item => { item.referencePrice = options.referencePrice })
        books.get(account)!.unshift(value)
        return route.fulfill({
          status: 201, json: value,
          headers: options.ledgerNotice ? { 'X-Background-Task': value.id } : undefined,
        })
      }
      return route.fulfill({ json: { info: row, rows: [material(account)] } })
    }
    return route.fulfill({ status: 404 })
  })
  return { fetches, listings, books, documents, deletions, release: () => release() }
}

test('台账删除支持取消和确认，并更新关联台账数量', async ({ page }) => {
  const fixture = await setup(page)
  await page.goto('/inventory')
  const remove = page.getByRole('button', { name: '删除台账 A台账 01', exact: true })
  await remove.click()
  const confirmation = page.getByRole('dialog', { name: '删除台账', exact: true })
  await expect(confirmation).toContainText('A台账 01')
  await expect(confirmation).toContainText('删除后无法恢复')
  await confirmation.getByRole('button', { name: '取消', exact: true }).click()
  expect(fixture.deletions).toHaveLength(0)
  await expect(remove).toBeEnabled()
  await remove.click()
  await confirmation.getByRole('button', { name: '删除', exact: true }).click()
  const table = page.getByRole('table', { name: '我的台账列表' })
  await expect(table.getByText('A台账 01', { exact: true })).toHaveCount(0)
  await expect(table.getByText('A台账 11', { exact: true })).toBeVisible()
  expect(fixture.deletions).toHaveLength(1)
  expect(fixture.books.get(11)).toHaveLength(11)
  await page.getByRole('tab', { name: '盘点', exact: true }).click()
  const first = page.getByRole('table', { name: '盘点列表' }).getByRole('row').nth(1)
  await expect(first.getByRole('button', { name: '查看 1 份关联台账名称' })).toBeVisible()
})

test('删除末页最后一条自动回到上一页，删除最后一份台账显示空列表', async ({ page }) => {
  const fixture = await setup(page)
  await page.goto('/inventory')
  await page.getByRole('button', { name: '下一页', exact: true }).click()
  for (const name of ['A台账 11', 'A台账 12']) {
    await page.getByRole('button', { name: '删除台账 ' + name, exact: true }).click()
    await page.getByRole('dialog', { name: '删除台账', exact: true }).getByRole('button', { name: '删除', exact: true }).click()
    await expect(page.getByRole('button', { name: '删除台账 ' + name, exact: true })).toHaveCount(0)
  }
  await expect(page.getByRole('table', { name: '我的台账列表' }).getByText('A台账 01', { exact: true })).toBeVisible()
  expect(fixture.listings.at(-1)?.page).toBe(1)
  await selectStore(page, '22')
  await page.getByRole('button', { name: '删除台账 B台账 01', exact: true }).click()
  await page.getByRole('dialog', { name: '删除台账', exact: true }).getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByText('这个门店还没有台账', { exact: true })).toBeVisible()
  expect(fixture.books.get(11)).toHaveLength(10)
  expect(fixture.books.get(22)).toHaveLength(0)
})

test('删除失败和版本冲突保留台账，刷新版本后可重新确认删除', async ({ page }) => {
  const fixture = await setup(page, { failFirstDelete: true })
  await page.goto('/inventory')
  const remove = page.getByRole('button', { name: '删除台账 A台账 01', exact: true })
  const confirm = async () => {
    await remove.click()
    await page.getByRole('dialog', { name: '删除台账', exact: true }).getByRole('button', { name: '删除', exact: true }).click()
  }
  await confirm()
  await expect(page.getByText('台账删除失败，请重试', { exact: true })).toBeVisible()
  await expect(remove).toBeEnabled()
  fixture.books.get(11)![0]!.version++
  await confirm()
  await expect(page.getByText('台账已在其他页面更新，请刷新列表后再删除', { exact: true })).toBeVisible()
  await expect(remove).toBeEnabled()
  await confirm()
  await expect(remove).toHaveCount(0)
  expect(fixture.deletions.map(item => item.version)).toEqual([0, 0, 1])
})

test('删除台账通知其他标签页更新关联数量，不额外请求满意堡', async ({ page }) => {
  const fixture = await setup(page)
  await page.goto('/inventory')
  const other = await page.context().newPage()
  try {
    await other.goto('/inventory?accountId=11&view=fetch')
    const first = other.getByRole('table', { name: '盘点列表' }).getByRole('row').nth(1)
    await expect(first.getByRole('button', { name: '查看 2 份关联台账名称' })).toBeVisible()
    await page.getByRole('button', { name: '删除台账 A台账 01', exact: true }).click()
    await page.getByRole('dialog', { name: '删除台账', exact: true }).getByRole('button', { name: '删除', exact: true }).click()
    await expect(first.getByRole('button', { name: '查看 1 份关联台账名称' })).toBeVisible()
    expect(fixture.fetches).toHaveLength(1)
  } finally { await other.close() }
})

test('台账缺价自动使用物料参考价，保存不固定默认价，手填价优先', async ({ page }) => {
  await page.clock.install()
  const state = await setup(page, { referencePrice: '2.5' })
  const value = state.books.get(11)![0]!
  await page.goto(`/inventory/accounts/11/ledgers/${value.id}`)
  const advanced = page.getByRole('button', { name: /^(展开|收起)高级列$/ })
  await advanced.click()
  const price = page.getByRole('textbox', { name: '第1行 鸡肉A 单价', exact: true })
  await expect(price).toHaveValue('2.5')
  for (const [label, number] of [['进货', '0'], ['销售', '0'], ['现存', '90']])
    await page.getByRole('textbox', { name: '第1行 鸡肉A ' + label, exact: true }).fill(number!)
  await expect(page.locator('[data-result="0-P"]')).toHaveText('-25')
  await page.clock.fastForward(30_000)
  await expect.poll(() => value.rows[0]!.inputs.G).toBe('90')
  expect(value.rows[0]!.inputs.O).toBeUndefined()
  value.rows[0]!.referencePrice = '3'
  await page.reload()
  await advanced.click()
  await expect(price).toHaveValue('3')
  await expect(page.locator('[data-result="0-P"]')).toHaveText('-30')
  await price.fill('4')
  await expect(page.locator('[data-result="0-P"]')).toHaveText('-40')
  await page.clock.fastForward(30_000)
  await expect.poll(() => value.rows[0]!.inputs.O).toBe('4')
  value.rows[0]!.referencePrice = '5'
  await page.reload()
  await advanced.click()
  await expect(price).toHaveValue('4')
  await expect(page.locator('[data-result="0-P"]')).toHaveText('-40')
})

test('无查看单价权限时，盘点仍可保存数量并导出无价格的台账', async ({ page }) => {
  await page.clock.install()
  const state = await setup(page, { referencePrice: '2.5', hidePrices: true })
  const value = state.books.get(11)![0]!
  const row = value.rows[0]!
  row.inputs.O = '4'
  await page.goto(`/inventory/accounts/11/ledgers/${value.id}`)
  const stock = page.getByRole('textbox', { name: '第1行 鸡肉A 现存', exact: true })
  await expect(stock).toBeVisible()
  await page.getByRole('button', { name: '展开高级列', exact: true }).click()
  await expect(page.getByRole('columnheader', { name: '绝对调整', exact: true })).toBeVisible()
  await expect(page.getByRole('columnheader', { name: /单价|金额/ })).toHaveCount(0)
  await expect(page.getByRole('textbox', { name: /单价/ })).toHaveCount(0)
  await stock.fill('90')
  await page.clock.fastForward(30_000)
  await expect.poll(() => row.inputs).toMatchObject({ G: '90', O: '4' })
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: '保存为文件' }).click()
  await page.getByText('Excel（.xlsx）', { exact: true }).click()
  const workbook = new ExcelJS.Workbook()
  await workbook.xlsx.readFile((await (await downloaded).path())!)
  const sheet = workbook.worksheets[0]!
  expect(sheet.columnCount).toBe(16)
  expect(sheet.getCell('P3').value).toBe('备注')
  expect(sheet.getCell('G4').value).toBe(90)
  expect(sheet.getCell('O3').value).toBe('调整后差异')
})

test('导出台账使用自动参考单价及相同金额计算', async ({ page }) => {
  const state = await setup(page, { referencePrice: '0.000125' })
  await page.goto(`/inventory/accounts/11/ledgers/${state.books.get(11)![0]!.id}`)
  for (const [label, number] of [['进货', '0'], ['销售', '0'], ['现存', '90']])
    await page.getByRole('textbox', { name: '第1行 鸡肉A ' + label, exact: true }).fill(number!)
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: '保存为文件' }).click()
  await page.getByText('Excel（.xlsx）', { exact: true }).click()
  const path = await (await downloaded).path()
  const workbook = new ExcelJS.Workbook()
  await workbook.xlsx.readFile(path!)
  const sheet = workbook.worksheets[0]!
  expect(sheet.getCell('P4').value).toBe(0.000125)
  expect(sheet.getCell('P4').numFmt).toBe('0.00######;[Red]-0.00######;0.00')
  expect(sheet.getCell('Q4').result).toBe(-0.00125)
})

test('默认我的台账显示四列、每页10条，并使用所选门店的全部台账', async ({
  page,
}) => {
  const fixture = await setup(page)
  await page.goto('/inventory')
  await expect(
    page.getByRole('tab', { name: '我的台账', exact: true }),
  ).toHaveAttribute('aria-selected', 'true')
  const table = page.getByRole('table', { name: '我的台账列表' })
  await expect(table.getByRole('row')).toHaveCount(11)
  await expect(table.getByRole('columnheader')).toHaveText([
    '台账名称',
    '盘点日期',
    '更新日期',
    '功能',
  ])
  await expect(page.locator('.inventory-page-heading')).toHaveCount(0)
  await expect(page.locator('#my-ledgers-panel .table-toolbar')).not.toContainText('每页')
  await expect(table.locator('.el-tag')).toHaveCount(0)
  expect(await table.locator('thead th').evaluateAll(elements => elements.map(element => getComputedStyle(element).textAlign))).toEqual(['left','center','center','right'])
  expect(await table.locator('tbody tr').first().locator('td').evaluateAll(elements => elements.map(element => getComputedStyle(element).textAlign))).toEqual(['left','center','center','right'])
  const navigation=page.getByRole('navigation',{name:'主导航'})
  const storeOperations = await openNavigationMenu(page, '店铺运营')
  await expect(storeOperations.getByRole('menuitem')).toHaveText(['盘点', '要货', '销售', '报废'])
  await expect(storeOperations.getByRole('menuitem', { name: '盘点', exact: true })).toHaveAttribute('aria-current', 'page')
  await navigation.getByRole('button', { name: '店铺运营', exact: true }).click()
  await page.screenshot({path:'../tmp/inventory-ledger-alignment.png',fullPage:true})
  await expect(table.getByText('A台账 01', { exact: true })).toBeVisible()
  await expect(table.getByRole('row').nth(1)).toContainText('2026-09-30')
  await expect(
    table.getByRole('link', { name: '打开台账', exact: true }),
  ).toHaveCount(10)
  expect(fixture.fetches).toHaveLength(0)
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(table.getByRole('row')).toHaveCount(3)
  await expect(table.getByText('A台账 12', { exact: true })).toBeVisible()
  expect(fixture.listings.at(-1)).toEqual({ account: 11, page: 2, size: 10 })
  await selectStore(page, '22')
  await expect(table.getByText('B台账 01', { exact: true })).toBeVisible()
  await expect(table.getByText('A台账 12', { exact: true })).toHaveCount(0)
  expect(fixture.listings.at(-1)).toEqual({ account: 22, page: 1, size: 10 })
})

test('盘点账号弹窗编辑保留当前台账页并在删除当前账号后切换门店', async ({page}) => {
  const fixture=await setup(page)
  let managed=accounts.map(account=>({...account}))
  await page.route(/\/api\/manyibao-accounts(?:\/\d+)?(?:\?.*)?$/,async route=>{
    const method=route.request().method(),id=Number(new URL(route.request().url()).pathname.split('/').at(-1))
    if(method==='GET') return route.fulfill({json:{items:managed,total:managed.length}})
    if(method==='PUT') {const {remark}=route.request().postDataJSON();managed=managed.map(account=>account.id===id?{...account,remark}:account);return route.fulfill({status:204,body:''})}
    if(method==='DELETE') {managed=managed.filter(account=>account.id!==id);return route.fulfill({status:204,body:''})}
    return route.fallback()
  })
  await page.goto('/inventory')
  const table=page.getByRole('table',{name:'我的台账列表'})
  await expect(table.getByText('A台账 01',{exact:true})).toBeVisible()
  await page.getByRole('button',{name:'下一页',exact:true}).click()
  await expect(table.getByText('A台账 12',{exact:true})).toBeVisible()
  const listingCount=fixture.listings.length
  await selectStore(page, 'manage')
  const manager=page.getByRole('dialog',{name:'管理满意堡账号',exact:true})
  await manager.getByRole('row').filter({hasText:'store-a'}).getByRole('button',{name:'编辑',exact:true}).click()
  const editor=page.getByRole('dialog',{name:'编辑满意堡账号',exact:true})
  await editor.getByLabel('备注',{exact:true}).fill('盘点更新备注')
  await editor.getByRole('button',{name:'保存账号',exact:true}).click()
  await expect(manager.getByRole('cell',{name:'盘点更新备注',exact:true})).toBeVisible()
  await manager.locator('.el-dialog__headerbtn').click()
  await expect(manager).toBeHidden()
  await expect(table.getByText('A台账 12',{exact:true})).toBeVisible()
  expect(fixture.listings.length).toBe(listingCount)
  await expect(page).toHaveURL(/\/inventory\?/)
  await selectStore(page, 'manage')
  await manager.getByRole('row').filter({hasText:'store-a'}).getByRole('button',{name:'删除',exact:true}).click()
  await page.getByRole('button',{name:'确认删除',exact:true}).click()
  await expect(storeSelector(page)).toHaveAttribute('data-store-id', '22')
  await expect(table.getByText('B台账 01',{exact:true})).toBeVisible()
  await expect(table.getByText('A台账 12',{exact:true})).toHaveCount(0)
})

test('去掉账号搜索后，下拉框仍包含超过一页的所有门店', async ({ page }) => {
  await setup(page)
  const all = [...accounts, ...Array.from({ length: 20 }, (_, index) => ({
    ...accounts[0]!, id: 100 + index, username: 'extra-' + index, storeName: '额外门店' + index,
  }))]
  await page.context().route(/\/api\/manyibao-accounts\?/, (route) => {
    const current = Number(new URL(route.request().url()).searchParams.get('page'))
    return route.fulfill({ json: { items: all.slice((current - 1) * 20, current * 20), total: all.length } })
  })
  await page.goto('/inventory')
  await storeSelector(page).click()
  await expect(storeMenu(page).getByRole('menuitem')).toHaveCount(23)
  await expect(storeMenu(page).getByRole('menuitem', { name: '额外门店19 · extra-19', exact: true })).toBeAttached()
})

test('盘点进入即实时查询，每页10条，悬停数量显示本单关联台账名称', async ({
  page,
}, testInfo) => {
  const fixture = await setup(page)
  await page.goto('/inventory')
  await page.getByRole('tab', { name: '盘点', exact: true }).click()
  const table = page.getByRole('table', { name: '盘点列表' })
  await expect(table.getByRole('row')).toHaveCount(11)
  await expect(table.getByRole('columnheader')).toHaveText([
    '盘点日期',
    '我的台账',
    '操作',
  ])
  await expect(page.getByRole('heading', { name: '盘点', exact: true })).toBeVisible()
  await expect(page.locator('#fetch-inventory-panel .table-toolbar')).not.toContainText('每页')
  await expect(table.getByRole('button', { name: '查看明细', exact: true })).toHaveCount(0)
  await expect(table.getByRole('button', { name: '生成台账', exact: true })).toHaveCount(10)
  const alignedRows = await table.getByRole('row').evaluateAll(rows =>
    rows.map(row => Array.from(row.children, cell => getComputedStyle(cell).textAlign)),
  )
  for (const row of alignedRows) expect(row).toEqual(['center', 'center', 'right'])
  expect(fixture.fetches).toEqual([{ account: 11, page: 1 }])
  const first = table.getByRole('row').nth(1)
  await expect(
    first.getByRole('button', { name: '查看 2 份关联台账名称' }),
  ).toHaveText('2')
  await first.getByRole('button', { name: '查看 2 份关联台账名称' }).hover()
  const tooltip = page.getByRole('tooltip')
  await expect(tooltip.getByText('A台账 01', { exact: true })).toBeVisible()
  await expect(tooltip.getByText('A台账 02', { exact: true })).toBeVisible()
  await expect(tooltip.getByText('B台账 01', { exact: true })).toHaveCount(0)
  const links = tooltip.getByRole('link')
  await expect(links).toHaveCount(2)
  await expect(links.nth(0)).toHaveAttribute('href', '/inventory/accounts/11/ledgers/00000000-0000-4000-8000-000000001100')
  await expect(links.nth(1)).toHaveAttribute('href', '/inventory/accounts/11/ledgers/00000000-0000-4000-8000-000000001101')
  await expect(links.nth(1)).toHaveAttribute('target', '_blank')
  await expect(links.nth(1).locator('svg')).toBeVisible()
  await links.nth(1).hover()
  await page.screenshot({ path: testInfo.outputPath('linked-ledgers-tooltip.png'), fullPage: true })
  const popupEvent = page.waitForEvent('popup')
  await links.nth(1).click()
  const popup = await popupEvent
  await expect(popup).toHaveURL(/\/inventory\/accounts\/11\/ledgers\/00000000-0000-4000-8000-000000001101$/)
  await expect(popup.getByRole('heading', { name: /^A台账 02/ })).toBeVisible()
  await expect(popup.getByRole('table', { name: '盘点台账', exact: true })).toBeVisible()
  await popup.close()
  await page.getByRole('heading', { name: '盘点', exact: true }).hover()
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(table.getByRole('row').nth(1)).toContainText('2026-09-20')
  expect(fixture.fetches.at(-1)).toEqual({ account: 11, page: 2 })
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(table.getByRole('row')).toHaveCount(2)
  expect(fixture.fetches.at(-1)).toEqual({ account: 11, page: 3 })
})

test('在盘点页切换门店会立即请求新门店第一页', async ({ page }) => {
  const fixture = await setup(page)
  await page.goto('/inventory?view=fetch')
  await expect(
    page.getByRole('table', { name: '盘点列表' }).getByRole('row'),
  ).toHaveCount(11)
  await page.getByRole('button', { name: '下一页' }).click()
  await expect.poll(() => fixture.fetches.at(-1)?.page).toBe(2)
  await selectStore(page, '22')
  await expect
    .poll(() => fixture.fetches.at(-1))
    .toEqual({ account: 22, page: 1 })
  await expect(
    page.getByRole('tab', { name: '盘点', exact: true }),
  ).toHaveAttribute('aria-selected', 'true')
  await expect(
    page
      .getByRole('table', { name: '盘点列表' })
      .getByRole('row')
      .nth(1)
      .getByRole('button', { name: '查看 1 份关联台账名称' }),
  ).toBeVisible()
})

test('迟到的旧门店响应不会改变新门店页面', async ({ page }) => {
  const fixture = await setup(page, { delayFirstStore: true })
  await page.goto('/inventory?view=fetch')
  await expect(page.getByRole('status')).toContainText('正在实时获取')
  await selectStore(page, '22')
  const table = page.getByRole('table', { name: '盘点列表' })
  await expect(table.getByRole('row')).toHaveCount(11)
  fixture.release()
  await expect(storeSelector(page)).toHaveAttribute('data-store-id',
    '22',
  )
  await table
    .getByRole('row')
    .nth(1)
    .getByRole('button', { name: '查看 1 份关联台账名称' })
    .hover()
  await expect(
    page.getByRole('tooltip').getByText('B台账 01', { exact: true }),
  ).toBeVisible()
  await expect(page.getByRole('tooltip').getByRole('link', { name: 'B台账 01', exact: true })).toHaveAttribute('href', '/inventory/accounts/22/ledgers/00000000-0000-4000-8000-000000002200')
  await expect(
    page.getByRole('tooltip').getByText('A台账 01', { exact: true }),
  ).toHaveCount(0)
})

test('实时获取失败显示重试，并保留当前门店选择', async ({ page }) => {
  const fixture = await setup(page, { failFirstFetch: true })
  await page.goto('/inventory?view=fetch')
  await expect(
    page.getByText('满意堡暂不可用，请稍后重试', { exact: true }),
  ).toBeVisible()
  await expect(storeSelector(page)).toHaveAttribute('data-store-id',
    '11',
  )
  await page.getByRole('button', { name: '重新获取', exact: true }).click()
  await expect(
    page.getByRole('table', { name: '盘点列表' }).getByRole('row'),
  ).toHaveCount(11)
  expect(fixture.fetches).toHaveLength(2)
})

test('打开台账使用独立新标签，原页面保留，计算保存和刷新恢复可用', async ({ page }) => {
  await page.clock.install()
  const { books } = await setup(page)
  await page.goto('/inventory')
  const popupPromise = page.waitForEvent('popup')
  await page
    .getByRole('table', { name: '我的台账列表' })
    .getByRole('row')
    .nth(1)
    .getByRole('link', { name: '打开台账', exact: true })
    .click()
  const dialog = await popupPromise
  await expect(dialog).toHaveURL(/\/inventory\/accounts\/11\/ledgers\/[a-f0-9-]{36}$/)
  await expect(page).toHaveURL(/\/inventory\?/)
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(dialog.getByRole('table', { name: '盘点台账' })).toBeVisible()
  await dialog.getByRole('button', { name: '展开高级列', exact: true }).click()
  for (const [label, value] of [
    ['进货', '10'],
    ['销售', '20'],
    ['现存', '100'],
    ['报废', '5'],
    ['绝对调整', '0'],
    ['相对调整', '-1'],
    ['单价', '2.25'],
  ])
    await dialog
      .getByRole('textbox', { name: '第1行 鸡肉A ' + label, exact: true })
      .fill(value!)
  await expect(dialog.locator('[data-result="0-P"]')).toHaveText('-193.5')
  await dialog.clock.fastForward(30_000)
  await expect.poll(() => books.get(11)?.find(book => dialog.url().endsWith(book.id))?.rows[0]?.inputs.C).toBe('10')
  await dialog.reload()
  await expect(dialog.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })).toHaveValue('10')
  await dialog.close()
})

test('列表行内重命名支持取消与保存，名称会持久化并更新关联提示', async ({ page }, testInfo) => {
  await setup(page)
  await page.goto('/inventory')
  await expect(page.getByRole('search')).toHaveCount(0)
  await expect(page.getByRole('button', { name: /刷新台账|刷新盘点|查找|更多门店/ })).toHaveCount(0)
  await storeSelector(page).click()
  await expect(storeMenu(page).getByRole('menuitem', { name: '管理门店', exact: true })).toBeVisible()
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: '重命名台账 A台账 01', exact: true }).click()
  const rename = page.getByRole('group', { name: '台账名称编辑', exact: true })
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(rename.getByRole('textbox', { name: '台账名称', exact: true })).toBeFocused()
  await rename.getByRole('textbox', { name: '台账名称', exact: true }).fill('不保存这个名称')
  await rename.getByRole('button', { name: '取消重命名' }).click()
  await expect(rename).toHaveCount(0)
  await expect(page.getByRole('table').getByText('A台账 01', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '重命名台账 A台账 01', exact: true }).click()
  await expect(rename.getByRole('textbox', { name: '台账名称', exact: true })).toHaveValue('A台账 01')
  await rename.getByRole('textbox', { name: '台账名称', exact: true }).fill('   ')
  await rename.getByRole('button', { name: '保存名称' }).click()
  await expect(rename.getByRole('alert')).toContainText('请输入')
  await rename.getByRole('textbox', { name: '台账名称', exact: true }).fill('  十月门店台账  ')
  await page.screenshot({ path: testInfo.outputPath('inline-rename-desktop.png'), fullPage: true })
  await rename.getByRole('button', { name: '保存名称' }).click()
  await expect(rename).not.toBeVisible()
  await expect(page.getByRole('table').getByText('十月门店台账', { exact: true })).toBeVisible()
  await page.reload()
  await expect(page.getByRole('table').getByText('十月门店台账', { exact: true })).toBeVisible()
  await page.getByRole('tab', { name: '盘点', exact: true }).click()
  await page.getByRole('button', { name: '查看 2 份关联台账名称' }).hover()
  await expect(page.getByRole('tooltip').getByText('十月门店台账', { exact: true })).toBeVisible()
})

test('编辑页重命名保留未保存的单元格，并同步原标签页的列表名称', async ({ page }, testInfo) => {
  await page.clock.install()
  const { books } = await setup(page)
  await page.goto('/inventory')
  const popupPromise = page.waitForEvent('popup')
  await page.getByRole('link', { name: '打开台账', exact: true }).first().click()
  const popup = await popupPromise
  const cell = popup.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })
  await cell.fill('12.5')
  await popup.getByRole('button', { name: '重命名台账 A台账 01', exact: true }).click()
  const rename = popup.getByRole('group', { name: '台账名称编辑', exact: true })
  await rename.getByRole('textbox', { name: '台账名称', exact: true }).fill('取消的编辑')
  await rename.getByRole('textbox', { name: '台账名称', exact: true }).press('Escape')
  await expect(rename).toHaveCount(0)
  await popup.getByRole('button', { name: '重命名台账 A台账 01', exact: true }).click()
  await rename.getByRole('textbox', { name: '台账名称', exact: true }).fill('编辑中的台账')
  await rename.getByRole('textbox', { name: '台账名称', exact: true }).press('Enter')
  await expect(rename).not.toBeVisible()
  await expect(cell).toHaveValue('12.5')
  await expect(popup).toHaveTitle('编辑中的台账 · 盘点台账')
  await expect(page.getByRole('table').getByText('编辑中的台账', { exact: true })).toBeVisible()
  await popup.clock.fastForward(30_000)
  await expect.poll(() => books.get(11)?.find(book => popup.url().endsWith(book.id))?.rows[0]?.inputs.C).toBe('12.5')
  await popup.reload()
  await expect(cell).toHaveValue('12.5')
  await expect(popup.getByRole('heading', { name: /^编辑中的台账/ })).toBeVisible()
  await popup.screenshot({ path: testInfo.outputPath('ledger-page-desktop.png'), fullPage: true })
  await popup.setViewportSize({ width: 390, height: 844 })
  await popup.getByRole('button', { name: '重命名台账 编辑中的台账', exact: true }).click()
  await expect(popup.getByRole('button', { name: '取消重命名' })).toBeVisible()
  await expect(popup.getByRole('button', { name: '保存名称' })).toBeVisible()
  await expect.poll(() => popup.evaluate(() => window.document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await popup.screenshot({ path: testInfo.outputPath('ledger-page-mobile.png'), fullPage: true })
  await popup.getByRole('button', { name: '取消重命名' }).click()
  await popup.close()
})

for (const width of [1099, 360]) {
  test(`盘点在 ${width}px 视口生成并打开独立台账，原列表同步更新`, async ({ page }) => {
    await page.setViewportSize({ width, height: 901 })
    const { books, documents } = await setup(page)
    const initialCount = books.get(11)!.length
    const document = documents.get(11)![0]!
    document.hasDetails = false
    let releaseDetail = () => {}
    const detailGate = new Promise<void>(resolve => { releaseDetail = resolve })
    await page.route('**/inventory/' + document.id + '/fetch', async route => {
      await detailGate
      await route.fallback()
    })
    let releaseCreation = () => {}
    const creationGate = new Promise<void>(resolve => { releaseCreation = resolve })
    await page.route(`**/api/manyibao-accounts/11/inventory/${document.id}/ledgers**`, async route => {
      await creationGate
      await route.fallback()
    })
    await page.goto('/inventory?view=fetch')
    const row = page
      .getByRole('table', { name: '盘点列表' })
      .getByRole('row')
      .nth(1)
    const fetched = page.waitForResponse(response => response.url().endsWith(`/inventory/${document.id}/fetch`)
      && response.request().method() === 'POST')
    const creating = page.waitForRequest(request => new URL(request.url()).pathname.endsWith(`/inventory/${document.id}/ledgers`)
      && request.method() === 'POST')
    const opened = page.waitForEvent('popup')
    const generate = row.getByRole('button', { name: '生成台账', exact: true })
    await generate.click()
    try {
      await expect(generate).toHaveAttribute('aria-busy', 'true')
      await expect(generate.locator('.is-loading')).toBeVisible()
      expect(page.context().pages()).toEqual([page])
      releaseDetail()
      expect((await fetched).ok()).toBe(true)
      await creating
      await expect(generate).toHaveAttribute('aria-busy', 'true')
      expect(page.context().pages()).toEqual([page])
      expect(books.get(11)).toHaveLength(initialCount)
    } finally {
      releaseDetail()
      releaseCreation()
    }
    const ledger = await opened
    await ledger.setViewportSize({ width, height: 901 })
    await expect(ledger).toHaveURL(/\/inventory\/accounts\/11\/ledgers\/[a-f0-9-]{36}$/)
    const workbook = width <= 760 ? ledger.getByRole('region', { name: '盘点台账物料' })
      : ledger.getByRole('table', { name: '盘点台账' })
    await expect(workbook).toBeVisible()
    await expect(page).toHaveURL(/view=fetch/)
    await expect(page.getByRole('dialog', { name: '盘点操作', exact: true })).toHaveCount(0)
    await ledger.reload()
    await expect(workbook).toBeVisible()
    expect(books.get(11)).toHaveLength(initialCount + 1)
    await ledger.close()
    await expect(
      row.getByRole('button', { name: '查看 3 份关联台账名称' }),
    ).toHaveText('3')
    await page.getByRole('tab', { name: '我的台账', exact: true }).click()
    await expect(
      page
        .getByRole('table', { name: '我的台账列表' })
        .getByText('A台账 52', { exact: true }),
    ).toBeVisible()
  })

}

for (const width of [1099, 360]) {
  test(`缓存明细生成的台账在 ${width}px 视口自动已读并显示门店名称`, async ({ page }) => {
    await page.setViewportSize({ width, height: 901 })
    const { books } = await setup(page, { ledgerNotice: true })
    const count = books.get(11)!.length
    let read = false
    await page.context().route('**/api/background-tasks', route => {
      const ledger = books.get(11)!.length > count ? books.get(11)![0] : undefined
      return route.fulfill({ json: ledger ? [{
        id: ledger.id, accountId: 11, kind: 'INVENTORY_LEDGER', status: 'SUCCEEDED',
        createdAt: ledger.createdAt, finishedAt: ledger.createdAt, unread: !read, error: null,
        ledgerId: ledger.id, ledgerName: ledger.name, storeName: '门店A',
      }] : [] })
    })
    await page.context().route('**/api/background-tasks/*/read', route => {
      expect(route.request().url()).toContain(books.get(11)![0]!.id)
      read = true
      return route.fulfill({ status: 204 })
    })
    let releaseLedger = () => {}
    const ledgerGate = new Promise<void>(resolve => { releaseLedger = resolve })
    await page.context().route('**/api/manyibao-accounts/11/inventory/ledgers/*', async route => {
      await ledgerGate
      await route.fallback()
    })
    await page.goto('/inventory?accountId=11&view=fetch')
    const opened = page.waitForEvent('popup')
    await page.getByRole('button', { name: '生成台账', exact: true }).first().click()
    const ledgerTab = await opened
    const ledger = books.get(11)![0]!
    await ledgerTab.setViewportSize({ width, height: 901 })
    try {
      await expect(ledgerTab).toHaveURL(url =>
        url.pathname.endsWith('/ledgers/' + ledger.id) && url.searchParams.get('notice') === ledger.id)
      await expect(page.getByRole('button', { name: '系统消息，1 条未读' })).toBeVisible()
      expect(read).toBe(false)
    } finally {
      releaseLedger()
    }
    await expect.poll(() => read).toBe(true)
    // 原页面无需重开铃铛就会收到另一个标签页的已读确认。
    const bell = page.getByRole('button', { name: '系统消息', exact: true })
    await expect(bell).toBeVisible()
    await ledgerTab.getByRole('button', { name: '系统消息', exact: true }).click()
    const ledgerMessages = ledgerTab.getByRole('region', { name: '系统消息' })
    await expect(ledgerMessages.getByText('门店A', { exact: true })).toBeVisible()
    await ledgerTab.close()
    await bell.click()
    const messages = page.getByRole('region', { name: '系统消息' })
    await expect(messages.getByText(ledger.name, { exact: true })).toBeVisible()
    await messages.getByRole('button', { name: '打开台账' }).click()
    await expect(page).toHaveURL(url => url.pathname.endsWith('/ledgers/' + ledger.id))
    expect(books.get(11)).toHaveLength(count + 1)
  })
}

for (const width of [1099, 360]) {
  test(`盘点明细提醒在 ${width}px 视口直达另一门店的旧盘点单`, async ({ page }) => {
    await page.setViewportSize({ width, height: 901 })
    const { books, documents, fetches } = await setup(page)
    const document = documents.get(22)![15]!
    const taskId = '306a9a86-ae60-47d2-88e3-dbdea3a7989d'
    const createdAt = '2026-10-25T04:00:00Z'
    let reads = 0
    let linked: InventoryLedger | undefined
    await page.route(`**/api/manyibao-accounts/22/inventory/${document.id}/ledgers?*`, async route => {
      expect(new URL(route.request().url()).searchParams.get('taskId')).toBe(taskId)
      linked = book(22, 2900, document)
      linked.name = '门店22 2026-09 盘点台账 · b9a1efe3'
      books.get(22)!.unshift(linked)
      return route.fulfill({ status: 201, json: linked })
    })
    await page.route('**/api/background-tasks', route => route.fulfill({ json: [{
      id: taskId, kind: 'INVENTORY_DETAIL', accountId: 22, documentId: document.id,
      ledgerId: linked?.id, ledgerName: linked?.name,
      status: 'SUCCEEDED', createdAt, finishedAt: createdAt, unread: reads === 0, error: null,
    }] }))
    await page.route(`**/api/background-tasks/${taskId}/read`, route => {
      reads++
      return route.fulfill({ status: 204 })
    })
    if (width === 360) await page.addInitScript(() => { window.open = () => null })
    await page.goto('/inventory?accountId=11')
    await page.getByRole('button', { name: /系统消息/ }).click()
    await page.getByRole('region', { name: '系统消息' }).getByRole('button', { name: '查看结果' }).click()
    await expect(page).toHaveURL(url => url.pathname === `/inventory/accounts/22/documents/${document.id}`)
    await expect(page.getByRole('heading', { name: '盘点明细' })).toBeVisible()
    await expect(page.getByRole('link', { name: '返回盘点列表' })).toHaveCount(0)
    await expect(page.getByText(document.billNo, { exact: false })).toHaveCount(0)
    await expect(page.getByRole('button', { name: '生成台账', exact: true })).toBeEnabled()
    await expect(page.getByRole('table', { name: '盘点原始数据', exact: true })).toHaveCount(0)
    await expect(page.getByRole('dialog', { name: '获取盘点明细', exact: true })).toHaveCount(0)
    await expect.poll(() => reads).toBe(1)
    expect(fetches).toEqual([])
    expect(await page.evaluate(() => window.document.documentElement.scrollWidth)).toBeLessThanOrEqual(width)

    const count = books.get(22)!.length
    const opened = width === 360 ? Promise.resolve(page) : page.waitForEvent('popup')
    await page.getByRole('button', { name: '生成台账', exact: true }).click()
    const ledger = await opened
    await expect(ledger).toHaveURL(/\/inventory\/accounts\/22\/ledgers\//)
    expect(books.get(22)).toHaveLength(count + 1)
    if (ledger === page) {
      await expect(page.getByRole('region', { name: '盘点台账物料' })).toBeVisible()
      expect(page.context().pages()).toEqual([page])
      await page.goBack()
    } else {
      await ledger.close()
    }
    await page.goBack()
    await expect(page).toHaveURL('/inventory?accountId=11&view=ledgers')
    await page.getByRole('button', { name: /系统消息/ }).click()
    const messages = page.getByRole('region', { name: '系统消息' })
    await expect(messages.getByText(linked!.name, { exact: true })).toBeVisible()
    await messages.getByRole('button', { name: '打开台账' }).click()
    await expect(page).toHaveURL(url => url.pathname === `/inventory/accounts/22/ledgers/${linked!.id}`)
    await expect(page.getByRole('button', { name: '生成台账', exact: true })).toHaveCount(0)
    expect(books.get(22)).toHaveLength(count + 1)
  })
}

test('两个子页的桌面与手机布局均可正常展示', async ({ page }, testInfo) => {
  await setup(page)
  await page.goto('/inventory')
  await expect(page.getByRole('table', { name: '我的台账列表' })).toBeVisible()
  const storeBox = await storeSelector(page).boundingBox()
  const avatarBox = await page.locator('.account-avatar').boundingBox()
  expect(avatarBox!.x).toBeGreaterThan(storeBox!.x + storeBox!.width)
  expect(Math.abs(avatarBox!.y - storeBox!.y)).toBeLessThan(3)
  await page.screenshot({
    path: testInfo.outputPath('my-ledgers-desktop.png'),
    fullPage: true,
  })
  await page.getByRole('tab', { name: '盘点', exact: true }).click()
  await expect(page.getByRole('table', { name: '盘点列表' })).toBeVisible()
  await page.screenshot({
    path: testInfo.outputPath('fetch-inventory-desktop.png'),
    fullPage: true,
  })
  await page.setViewportSize({ width: 390, height: 844 })
  await expect
    .poll(() =>
      page.evaluate(
        () => window.document.documentElement.scrollWidth <= innerWidth,
      ),
    )
    .toBe(true)
  const documents = page.getByRole('table', { name: '盘点列表' })
  expect(await documents.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await page.screenshot({
    path: testInfo.outputPath('fetch-inventory-mobile.png'),
    fullPage: true,
  })
  await page.getByRole('tab', { name: '我的台账', exact: true }).click()
  await expect(page.getByRole('table', { name: '我的台账列表' })).toBeVisible()
  await expect
    .poll(() =>
      page.evaluate(
        () => window.document.documentElement.scrollWidth <= innerWidth,
      ),
    )
    .toBe(true)
  const ledgers = page.getByRole('table', { name: '我的台账列表' })
  expect(await ledgers.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await page.screenshot({
    path: testInfo.outputPath('my-ledgers-mobile.png'),
    fullPage: true,
  })
  await selectStore(page, 'manage')
  await expect(page.getByRole('dialog', { name: '管理满意堡账号', exact: true })).toBeVisible()
  await expect(page).toHaveURL(/\/inventory/)
})

const ledgerPage = '/inventory/accounts/11/ledgers/00000000-0000-4000-8000-000000001100'

for (const width of [1280, 360]) {
  test(`盘点原始数据在 ${width}px 视口由调试开关控制`, async ({ page }) => {
    await setup(page, { superAdmin: true })
    await page.setViewportSize({ width, height: 900 })
    const rawToggle = page.getByRole('button', { name: '盘点原始数据', exact: true })
    const rawTable = page.getByRole('table', { name: '盘点原始数据', exact: true })
    await page.goto(ledgerPage)
    await expect(page.getByRole('heading', { name: /A台账 01/ })).toBeVisible()
    await expect(rawToggle).toHaveCount(0)

    await page.goto('/')
    await page.getByRole('switch', { name: '显示调试信息' }).click()
    await page.goto(ledgerPage)
    await rawToggle.click()
    await expect(rawTable).toContainText('鸡肉A')
    await expect(rawTable).toContainText('100')
    expect(await page.evaluate(() => window.document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
    await page.getByRole('textbox', { name: '搜索物料' }).fill('不存在')
    await expect(page.getByText('没有匹配的物料', { exact: true })).toBeVisible()
    await page.getByRole('textbox', { name: '搜索物料' }).clear()
    await page.getByRole('button', { name: '返回网页台账', exact: true }).click()
    await expect(rawTable).toHaveCount(0)

    await page.goto('/inventory/accounts/11/documents/1100')
    await expect(rawTable).toContainText('鸡肉A')
  })
}

test('物料备注始终在最后，限制 200 字符，可撤销、自动保存和清空', async ({ page }) => {
  await page.clock.install()
  const { books } = await setup(page, { exportRows: 2 })
  const book = books.get(11)![0]!
  await page.goto(ledgerPage)
  const headers = page.getByRole('table', { name: '盘点台账' }).getByRole('columnheader')
  const first = page.getByRole('textbox', { name: '第1行 鸡肉A 备注', exact: true })
  const second = page.getByRole('textbox', { name: '第2行 尾项物料中文 备注', exact: true })
  await expect(headers.last()).toHaveText('备注')
  await page.getByRole('button', { name: '展开高级列' }).click()
  await expect(headers.last()).toHaveText('备注')
  const text = '待复核 ' + '😀'.repeat(196)
  const overflow = page.getByText('备注最多填写 200 字符', { exact: true })
  await first.fill(text)
  await expect(overflow).toHaveCount(0)
  await first.fill(text + '超限')
  await expect(overflow).toBeVisible()
  await expect(first).toHaveValue(text)
  await page.clock.fastForward(2500)
  await expect(overflow).toHaveCount(0)
  await first.dispatchEvent('keydown', { key: 'Enter', isComposing: true })
  await expect(first).toBeFocused()
  await first.press('Control+z')
  await expect(first).toHaveValue('')
  await first.press('Control+y')
  await expect(first).toHaveValue(text)
  await second.fill('第二行备注')
  await page.clock.fastForward(30_000)
  await expect.poll(() => book.rows.map(row => row.remark)).toEqual([text, '第二行备注'])
  await page.reload()
  await expect(first).toHaveValue(text)
  await expect(second).toHaveValue('第二行备注')
  await first.clear()
  await page.clock.fastForward(30_000)
  await expect.poll(() => book.rows.map(row => row.remark)).toEqual([null, '第二行备注'])
})

test('盘点自动保存，撤销和重做使用快捷键，新编辑清除重做记录', async ({ page }) => {
  await page.clock.install()
  const { books } = await setup(page)
  const book = books.get(11)![0]!
  await page.goto(ledgerPage)
  const input = page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })
  await expect(page.getByRole('button', { name: /^(撤销|重做)$/ })).toHaveCount(0)
  await input.fill('8')
  await input.fill('9')
  await input.press('Control+z')
  await expect(input).toHaveValue('8')
  await expect(page.getByRole('button', { name: '保存台账', exact: true })).toHaveCount(0)
  expect(book.version).toBe(0)
  await page.clock.fastForward(30_000)
  await expect.poll(() => book.rows[0]!.inputs.C).toBe('8')
  await input.press('Control+z')
  await expect(input).toHaveValue('')
  expect(book.version).toBe(1)
  await page.clock.fastForward(30_000)
  await expect.poll(() => book.version).toBe(2)
  expect(book.rows[0]!.inputs.C).toBeUndefined()
  await page.clock.fastForward(30_000)
  expect(book.version).toBe(2)
  await input.press('Control+y')
  await expect(input).toHaveValue('8')
  await input.press('Control+Shift+z')
  await expect(input).toHaveValue('9')
  await input.press('Control+y')
  await expect(input).toHaveValue('9')
  await page.clock.fastForward(30_000)
  await expect.poll(() => book.rows[0]!.inputs.C).toBe('9')
  await input.press('Control+z')
  const sales = page.getByRole('textbox', { name: '第1行 鸡肉A 销售', exact: true })
  await input.evaluate(element => {
    const clipboardData = new DataTransfer()
    clipboardData.setData('text/plain', '3\t4')
    element.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData }))
  })
  await expect(input).toHaveValue('3')
  await expect(sales).toHaveValue('4')
  await input.press('Control+y')
  await expect(input).toHaveValue('3')
  await input.press('Control+z')
  await expect(input).toHaveValue('8')
  await expect(sales).toHaveValue('')
  await input.press('Control+y')
  await expect(input).toHaveValue('3')
  await expect(sales).toHaveValue('4')
})

test('盘点关闭页面时尝试补传，失败后恢复草稿并保护服务器更新', async ({ page }) => {
  await page.clock.install()
  const { books } = await setup(page)
  const book = books.get(11)![0]!
  let attempts = 0
  await page.route('**/api/manyibao-accounts/11/inventory/ledgers/*', route => {
    if (route.request().method() !== 'PUT') return route.fallback()
    attempts++
    expect(route.request().headers()['x-csrf-token']).toBe('csrf')
    return route.abort()
  })
  await page.goto(ledgerPage)
  const input = page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })
  const token = page.waitForResponse('**/api/auth/csrf')
  await input.fill('8')
  await token
  await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pagehide')))
  await expect.poll(() => attempts).toBe(1)
  await expect(page.getByRole('alert').filter({ hasText: '操作未完成' })).toBeVisible()
  await page.reload()
  await expect(input).toHaveValue('8')
  book.rows[0]!.inputs.C = '10'
  book.version++
  await page.reload()
  await expect(input).toHaveValue('8')
  await expect(page.getByRole('alert').filter({ hasText: '服务器上的记录已更新' })).toBeVisible()
  const previous = attempts
  await page.clock.fastForward(30_000)
  expect(attempts).toBe(previous)
  await page.getByRole('button', { name: '使用服务器版本', exact: true }).click()
  await page.getByRole('button', { name: '放弃草稿', exact: true }).click()
  await expect(input).toHaveValue('10')
})

test('独立台账离开前提交修改，返回首页后保留工作区门店', async ({ page }) => {
  await setup(page)
  const stores = storeSelector(page)
  await page.goto('/inventory?accountId=22')
  await expect(stores).toHaveAttribute('data-store-id', '22')
  await page.goto(ledgerPage)
  await expect(stores).toHaveCount(0)
  const input = page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })
  await input.fill('8')
  const homeLink = page.getByRole('link', { name: '首页', exact: true })
  await homeLink.click()
  await expect(page).toHaveURL('/')
  await expect(stores).toHaveAttribute('data-store-id', '22')
  await page.goto(ledgerPage)
  await expect(input).toHaveValue('8')
})

async function fillExportInputs(page: Page) {
  await page.getByRole('button', { name: '展开高级列', exact: true }).click()
  for (const [label, value] of [['进货', '10'], ['销售', '20'], ['现存', '100'], ['调入', '2'], ['调出', '1'], ['报废', '5'], ['绝对调整', '0'], ['相对调整', '-1'], ['单价', '2.25']])
    await page.getByRole('textbox', { name: '第1行 鸡肉A ' + label, exact: true }).fill(value!)
}

test('保存为 Excel 导出全部当前填写和计算结果，保留精度及原始数据', async ({ page }, testInfo) => {
  test.setTimeout(90000)
  await setup(page, { exportRows: 215 })
  await page.goto(ledgerPage)
  await fillExportInputs(page)
  await page.getByRole('textbox', { name: '第1行 鸡肉A 备注', exact: true }).fill('=1+2 中文备注')
  await page.getByRole('textbox', { name: '第2行 物料A2 进货', exact: true }).fill('999999999999.12345678')
  await page.getByRole('textbox', { name: '搜索物料' }).fill('鸡肉A')
  await expect(page.getByRole('button', { name: /重新获取明细|生成新台账/ })).toHaveCount(0)
  await page.getByRole('button', { name: '保存为文件', exact: true }).click()
  const downloadEvent = page.waitForEvent('download')
  await page.getByRole('menuitem', { name: 'Excel（.xlsx）', exact: true }).click()
  const download = await downloadEvent
  expect(download.suggestedFilename()).toBe('A台账 01.xlsx')
  const path = testInfo.outputPath('ledger-export.xlsx')
  await download.saveAs(path)
  const workbook = new ExcelJS.Workbook()
  await workbook.xlsx.readFile(path)
  expect(workbook.worksheets.map((sheet) => sheet.name)).toEqual(['台账', '原始数据'])
  const sheet = workbook.worksheets[0]!, raw = workbook.worksheets[1]!
  expect(sheet.rowCount).toBe(218)
  expect(raw.rowCount).toBe(216)
  expect(sheet.getCell('A1').text).toBe('A台账 01')
  expect(sheet.getRow(2).cellCount).toBe(0)
  expect(sheet.getRow(2).height).toBe(20)
  expect(sheet.getRow(3).values).toEqual([undefined, '名称', '昨存', '进货', '共计', '销售', '应存', '现存', '调入', '调出', '报废', '差异', '绝对调整', '相对调整', '调整后现存', '调整后差异', '单价', '金额', '备注'])
  expect(sheet.getCell('R4').value).toBe('=1+2 中文备注')
  expect(raw.getRow(1).values).toEqual([undefined, '序号', '物料编码', '名称', '单位', '实盘数量', '理论数量', '调整后数量', '账面数量'])
  expect(sheet.getCell('C4').value).toBe(10)
  expect(sheet.getCell('L4').value).toBe(0)
  expect(sheet.getCell('H4').value).toBe(2)
  expect(sheet.getCell('I4').value).toBe(1)
  expect(sheet.getCell('Q4').result).toBe(-195.75)
  for (const column of ['D', 'F', 'K', 'N', 'O', 'Q']) expect(sheet.getCell(column + '4').formula).toBeTruthy()
  expect(sheet.getCell('F4').formula).toContain('D4-E4+SUM(H4)-SUM(I4)')
  expect(sheet.getCell('K4').formula).toContain('G4-F4+SUM(J4)')
  expect(sheet.getCell('O4').formula).toContain('ROUND(N4-F4+SUM(J4),8)')
  expect(sheet.getCell('K4').result).toBe(14)
  expect(sheet.getCell('N4').result).toBe(-1)
  expect(sheet.getCell('O4').result).toBe(-87)
  expect(sheet.getCell('Q4').formula).toContain('O4*P4')
  expect(sheet.getCell('D6').result).toBe(100)
  expect(sheet.getCell('F6').text).toBe('')
  expect(sheet.getCell('C5').value).toBe('999999999999.12345678')
  expect(sheet.getCell('C5').numFmt).toBe('@')
  expect(sheet.getCell('E5').value).toBeNull()
  expect(sheet.getCell('B5').value).toBe(0.00000001)
  expect(sheet.getCell('A5').note).toContain('只读快照')
  expect(sheet.getCell('C4').protection.locked).toBe(false)
  expect(sheet.getCell('H4').protection.locked).toBe(false)
  expect(sheet.getCell('I4').protection.locked).toBe(false)
  expect(sheet.getCell('D4').protection?.locked ?? true).toBe(true)
  expect(sheet.getCell('C5').protection?.locked ?? true).toBe(true)
  expect(sheet.getCell('A218').text).toBe('215-尾项物料中文（千克）')
  expect(raw.getCell('C216').text).toBe('尾项物料中文')
  expect(raw.getCell('A216').value).toBe(215)
  expect(raw.getCell('B2').text).toBe('M1')
  expect((sheet.getCell('A3').fill as ExcelJS.FillPattern).fgColor?.argb).toBe('FF24374C')
  expect((sheet.getCell('L3').fill as ExcelJS.FillPattern).fgColor?.argb).toBe('FF63477E')
  expect((sheet.getCell('C4').fill as ExcelJS.FillPattern).fgColor?.argb).toBe('FFFFF6DC')
  expect((sheet.getCell('C5').fill as ExcelJS.FillPattern).fgColor?.argb).toBe('FFFFE6AC')
  expect((sheet.getCell('N4').fill as ExcelJS.FillPattern).fgColor?.argb).toBe('FFF1EBF8')
  expect(sheet.getColumn('A').width).toBe(42)
  expect(sheet.getColumn('L').width).toBe(16)
  expect(sheet.views[0]).toMatchObject({ xSplit: 1, ySplit: 3 })
  expect(sheet.getCell('Q4').numFmt).toBe('0.00;[Red]-0.00;0.00')
  expect(sheet.getCell('N4').numFmt ?? 'General').toBe('General')
  expect(raw.views[0]).toMatchObject({ySplit:1})
  expect(sheet.autoFilter).toBe('A3:R218')
  expect(raw.autoFilter).toBe('A1:H216')
  expect(sheet.pageSetup.printTitlesRow).toBe('1:3')
  expect(raw.pageSetup.printTitlesRow).toBe('1:1')
  expect(sheet.pageSetup.printArea).toBe('A1:R218')
  expect(raw.pageSetup.printArea).toBe('A1:H216')
  expect(sheet.getCell('D218').formula).toContain('B218')
  await expect(page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })).toHaveValue('10')
})

test('保存为 PDF 下载含中文和全部物料的多页文件，搜索不会漏行', async ({ page }, testInfo) => {
  test.setTimeout(90000)
  await setup(page, { exportRows: 215 })
  await page.goto(ledgerPage)
  await fillExportInputs(page)
  await page.getByRole('textbox', { name: '第1行 鸡肉A 备注', exact: true }).fill('中文备注：待复核')
  await page.getByRole('textbox', { name: '搜索物料' }).fill('鸡肉A')
  await page.getByRole('button', { name: '保存为文件', exact: true }).click()
  const downloadEvent = page.waitForEvent('download')
  await page.getByRole('menuitem', { name: 'PDF（.pdf）', exact: true }).click()
  const download = await downloadEvent
  expect(download.suggestedFilename()).toBe('A台账 01.pdf')
  const path = testInfo.outputPath('ledger-export.pdf')
  await download.saveAs(path)
  const contents = await readFile(path)
  expect(contents.subarray(0, 5).toString()).toBe('%PDF-')
  expect(contents.length).toBeGreaterThan(10000)
  await expect(page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })).toHaveValue('10')
})

test('独立台账铺满页面，工具栏与表格对齐，桌面宽屏拉伸且表格内部滚动', async ({ page }, testInfo) => {
  // 同一台账连续检查六种桌面视口并截图，单项布局断言仍使用默认等待时限。
  test.setTimeout(60_000)
  await setup(page, { exportRows: 24 })
  await page.goto(ledgerPage)
  await expect(page.getByRole('navigation', { name: '主导航' })).toHaveCount(0)
  await expect(page.locator('.header-account')).toBeVisible()
  await expect(page.getByRole('button', { name: '账号菜单' })).toBeVisible()
  await expect(page.locator('.inventory-ledger-heading')).toHaveCount(0)
  await expect(page.locator('.inventory-workbook > p.description, .inventory-workbook > p.muted')).toHaveCount(0)
  await expect(page.locator('.inventory-workbook .section-toolbar > div:first-child > p')).toHaveCount(0)
  await expect(page.getByRole('link', { name: '返回我的台账' })).toHaveCount(0)
  await expect(page.getByRole('textbox', { name: '搜索物料' })).toBeVisible()
  await expect(page.getByRole('button', { name: /^(网页台账|盘点原始数据)$/ })).toHaveCount(0)
  await page.setViewportSize({ width: 1227, height: 900 })
  const workbook = (await page.locator('.inventory-workbook').boundingBox())!
  const header = (await page.locator('.app-header').boundingBox())!
  expect(workbook.y - header.y - header.height).toBe(24)
  const grid = page.getByRole('table', { name: '盘点台账', exact: true })
  const advanced = page.getByRole('button', { name: /^(展开|收起)高级列$/ })
  await expect(advanced).toHaveAttribute('aria-expanded', 'false')
  await expect(advanced).toHaveText('展开高级列')
  await expect(grid.getByRole('columnheader')).toHaveCount(12)
  await expect.poll(() => page.locator('.inventory-grid-scroll').evaluate(element =>
    element.scrollWidth <= element.clientWidth + 1)).toBe(true)
  await advanced.click()
  await expect(advanced).toHaveAttribute('aria-expanded', 'true')
  await expect(advanced).toHaveText('收起高级列')
  await expect(grid.getByRole('columnheader')).toHaveCount(18)
  const cell = page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })
  await cell.fill('99999.99')
  const cellWidths: Record<number, number> = {}
  for (const width of [2560, 1920, 1440, 1280, 1230, 1024]) {
    await page.setViewportSize({ width, height: 900 })
    await expect.poll(
      () => page.evaluate(() => window.document.documentElement.scrollWidth),
      { message: `${width}px 视口下页面应无横向溢出` },
    ).toBeLessThanOrEqual(width)
    const wrapper = page.locator('.inventory-grid-scroll')
    await expect.poll(
      () => wrapper.evaluate((element) => element.scrollWidth > element.clientWidth + 1),
      { message: `${width}px 视口下台账表格应按可用宽度决定是否内部滚动` },
    ).toBe(width < 1624)
    const card = (await page.locator('.inventory-workbook').boundingBox())!
    const viewport = await page.evaluate(() => window.document.documentElement.clientWidth)
    const gutter = 24
    expect(card.x).toBeCloseTo(gutter, 0)
    expect(card.width).toBeCloseTo(viewport - gutter * 2, 0)
    const measurements = await wrapper.evaluate((element) => ({ width: element.getBoundingClientRect().width, available: element.parentElement!.clientWidth - parseFloat(getComputedStyle(element.parentElement!).paddingLeft) - parseFloat(getComputedStyle(element.parentElement!).paddingRight) }))
    expect(measurements.width / measurements.available).toBeCloseTo(1, 2)
    const searchBox = (await page.locator('.inventory-search .el-input').boundingBox())!
    const advancedBox = (await advanced.boundingBox())!
    expect(searchBox.x).toBeCloseTo((await wrapper.boundingBox())!.x, 0)
    expect(advancedBox.x).toBeGreaterThan(searchBox.x + searchBox.width)
    expect(advancedBox.y + advancedBox.height / 2).toBeCloseTo(searchBox.y + searchBox.height / 2, 0)
    const actualWidth = (await cell.boundingBox())!.width
    cellWidths[width] = actualWidth
    expect(actualWidth).toBeGreaterThanOrEqual(68)
    expect(await cell.evaluate((element) => element.scrollWidth <= element.clientWidth + 1)).toBe(true)
    const sizes = await page.locator('.inventory-input-cell').evaluateAll((elements) => elements.map((element) => {
      const input = element.querySelector('input')!, outer = element.getBoundingClientRect(), inner = input.getBoundingClientRect()
      return { heightGap: outer.height - inner.height, widthGap: outer.width - inner.width, background: getComputedStyle(element).backgroundColor }
    }))
    for (const size of sizes) {
      expect(size.heightGap).toBeLessThanOrEqual(1)
      expect(size.widthGap).toBeLessThanOrEqual(1)
      expect(size.background).toBe('rgb(255, 248, 217)')
    }
    const table = page.getByRole('table', { name: '盘点台账', exact: true })
    expect(await table.getByRole('columnheader').count()).toBe(18)
    await expect(table.locator('thead small')).toHaveCount(0)
    const styles = await table.locator('tbody th').first().evaluate((element) => ({
      align: getComputedStyle(element).textAlign,
      name: parseFloat(getComputedStyle(element.querySelector('.inventory-material-name')!).fontSize),
      detail: parseFloat(getComputedStyle(element.querySelector('small')!).fontSize),
    }))
    expect(styles.align).toBe('left')
    await expect(table.getByRole('columnheader').first()).toHaveCSS('text-align', 'left')
    await expect(table.getByRole('columnheader', { name: '进货', exact: true })).toHaveCSS('text-align', 'right')
    await expect(cell).toHaveCSS('text-align', 'right')
    expect(styles.name).toBeGreaterThan(styles.detail)
    if ([2560, 1230].includes(width)) await page.screenshot({ path: testInfo.outputPath(`ledger-fit-${width}.png`), fullPage: true })
  }
  expect(cellWidths[2560]!).toBeGreaterThan(cellWidths[1920]!)
  expect(cellWidths[1920]!).toBeGreaterThan(cellWidths[1280]!)
  expect(cellWidths[1024]!).toBeCloseTo(cellWidths[1280]!, 0)
  await expect(page.getByRole('table', { name: '盘点原始数据', exact: true })).toHaveCount(0)
})

test('手机按物料显示可编辑台账卡片，切换桌面保留编辑', async ({ page }, testInfo) => {
  await page.setViewportSize({ width: 320, height: 800 })
  await setup(page, { exportRows: 4 })
  await page.goto(ledgerPage)
  const cards = page.getByRole('region', { name: '盘点台账物料' })
  await expect(cards.getByRole('article')).toHaveCount(4)
  const workbook = (await page.locator('.inventory-workbook').boundingBox())!
  const header = (await page.locator('.app-header').boundingBox())!
  expect(workbook.y - header.y - header.height).toBe(20)
  await expect(page.getByRole('table', { name: '盘点台账', exact: true })).toHaveCount(0)
  const first = cards.getByRole('article').first()
  await expect(first.getByRole('heading')).toHaveText('鸡肉A')
  await expect(first.getByText('M1 · 千克')).toBeVisible()
  await expect(first.locator('dt')).toHaveCount(11)
  await expect(first.locator('dt').last()).toHaveText('备注')
  const advanced = page.getByRole('button', { name: /^(展开|收起)高级列$/ })
  await advanced.click()
  await expect(first.locator('dt')).toHaveCount(17)
  await expect(first.getByText('调整后现存', { exact: true })).toBeVisible()
  await advanced.click()
  await expect(first.locator('dt')).toHaveCount(11)
  const remark = page.getByRole('textbox', { name: '第1行 鸡肉A 备注', exact: true })
  await remark.fill('字'.repeat(201))
  const overflow = page.getByText('备注最多填写 200 字符', { exact: true })
  await expect(overflow).toBeVisible()
  await remark.fill('手机端待复核')
  await expect(overflow).toHaveCount(0)
  const purchase = page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })
  await purchase.fill('12.5')
  await expect(first.locator('[data-result="0-D"]')).toHaveText('112.5')
  const actionBounds = await page.locator('.inventory-actions').getByRole('button').evaluateAll((buttons) =>
    buttons.map((button) => ({ top: button.getBoundingClientRect().top, height: button.getBoundingClientRect().height })))
  expect(actionBounds).toHaveLength(3)
  expect(new Set(actionBounds.map(button => button.top)).size).toBe(1)
  for (const bounds of actionBounds) expect(bounds.height).toBeGreaterThanOrEqual(44)
  expect((await advanced.boundingBox())!.height).toBeGreaterThanOrEqual(44)
  for (const width of [320, 390]) {
    await page.setViewportSize({ width, height: 844 })
    expect(await page.evaluate(() => window.document.documentElement.scrollWidth)).toBe(width)
    await expect(purchase).toHaveValue('12.5')
    await expect(remark).toHaveValue('手机端待复核')
    await first.screenshot({ path: testInfo.outputPath(`ledger-card-${width}.png`) })
  }
  const search = page.getByRole('textbox', { name: '搜索物料' })
  await search.fill('鸡肉A')
  await expect(cards.getByRole('article')).toHaveCount(1)
  await expect(page.getByRole('region', { name: '盘点原始数据物料' })).toHaveCount(0)
  await expect(page.getByRole('table', { name: '盘点原始数据', exact: true })).toHaveCount(0)
  await expect(purchase).toHaveValue('12.5')
  await page.setViewportSize({ width: 1280, height: 900 })
  await expect(page.getByRole('table', { name: '盘点台账', exact: true })).toBeVisible()
  await expect(cards).toHaveCount(0)
  await expect(purchase).toHaveValue('12.5')
  await expect(remark).toHaveValue('手机端待复核')
  await purchase.press('Control+z')
  await expect(purchase).toHaveValue('')
  await purchase.press('Control+y')
  await expect(purchase).toHaveValue('12.5')
})

test('无效单元格阻止导出并保留输入，修正后可以继续编辑', async ({ page }) => {
  await setup(page)
  await page.goto(ledgerPage)
  const cell = page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })
  await cell.fill('不是数字')
  await page.getByRole('button', { name: '保存为文件', exact: true }).click()
  await page.getByRole('menuitem', { name: 'Excel（.xlsx）', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('无效数字')
  await expect(cell).toHaveValue('不是数字')
  await expect(cell).toHaveAttribute('aria-invalid', 'true')
  await cell.fill('0')
  await expect(cell).toHaveAttribute('aria-invalid', 'false')
})

for (const width of [1280, 320]) {
  test(`盘点撤销 AI 权限后关闭弹窗且仍可编辑（${width}）`, async ({ page }) => {
    await page.setViewportSize({ width, height: 820 })
    const state = await setup(page)
    const ledger = state.books.get(11)![0]!
    await page.goto(`/inventory/accounts/11/ledgers/${ledger.id}`)
    const trigger = page.getByRole('button', { name: 'AI 分析' })
    await trigger.click()
    const dialog = page.getByRole('dialog', { name: '盘点差异分析' })
    await page.route('**/api/auth/me', route => route.fulfill({ json: { ...user, permissions: ['inventory:access'] } }))
    await page.route('**/analysis/stream?version=0', route => route.fulfill({ status: 403, json: { code: 'FORBIDDEN' } }))
    await dialog.getByRole('button', { name: '开始分析' }).click()
    await expect(trigger).toHaveCount(0)
    await expect(dialog).toBeHidden()
    await expect(page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true })).toBeEditable()
    expect(await page.evaluate(() => window.document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  })

  test(`盘点分片显示并停止生成（${width}）`, async ({ page }) => {
    await page.setViewportSize({ width, height: 820 })
    const state = await setup(page)
    const ledger = state.books.get(11)![0]!
    let cancels = 0
    await page.route('**/ai/inventory/conversations/session/streams/request/cancel', route => {
      expect(route.request().headers()['x-csrf-token']).toBeTruthy()
      expect(route.request().method()).toBe('POST')
      cancels++
      return route.fulfill({ status: 204 })
    })
    await page.addInitScript(() => {
      const original = window.fetch
      window.fetch = async (input, init) => {
        const request = new Request(input, init)
        if (!request.url.includes('/analysis/stream')) return original(input, init)
        const start = { conversationId: 'session', requestId: 'request',
          facts: { period: '2026-10', metrics: [], details: ['本地差异'] } }
        const bytes = new TextEncoder().encode(`event: start\r\ndata: ${JSON.stringify(start)}\r\n\r\n:ping\n\n` +
          'event:delta\ndata:{"text":"首段"}\n\nevent:delta\ndata:{"text":"解读"}\n\n')
        const stream = new ReadableStream({
          start(controller) {
            for (const byte of bytes) controller.enqueue(Uint8Array.of(byte))
            request.signal.addEventListener('abort', () => controller.error(new DOMException('取消', 'AbortError')))
          },
        })
        return new Response(stream, { headers: { 'Content-Type': 'text/event-stream' } })
      }
    })
    await page.goto(`/inventory/accounts/11/ledgers/${ledger.id}`)
    await page.getByRole('button', { name: 'AI 分析' }).click()
    const dialog = page.getByRole('dialog', { name: '盘点差异分析' })
    await dialog.getByRole('button', { name: '开始分析' }).click()
    await expect(dialog).toContainText('首段解读')
    await dialog.getByRole('button', { name: '停止生成' }).click()
    await expect(dialog).toContainText('已停止生成')
    await expect(dialog).toContainText('本地差异')
    await expect(dialog).not.toContainText('首段解读')
    await expect.poll(() => cancels).toBe(1)
    await expect(dialog.getByRole('button', { name: '重试' })).toBeEnabled()
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth && el.getBoundingClientRect().right <= innerWidth)).toBe(true)
  })

  test(`盘点 AI 分析只提交已保存版本并可重试（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 820 })
    const state = await setup(page)
    const ledger = state.books.get(11)![0]!
    let calls = 0
    const conversationId = '3a435a46-7cf6-4752-b62c-9bebb709c2ff'
    await page.route(`**/api/manyibao-accounts/11/inventory/ledgers/${ledger.id}/analysis/stream?version=0*`, route => {
      expect(new URL(route.request().url()).searchParams.get('conversationId')).toBe(calls === 2 ? conversationId : null)
      expect(route.request().method()).toBe('POST')
      expect(route.request().postData()).toBeFalsy()
      expect(route.request().headers()['x-csrf-token']).toBeTruthy()
      if (++calls === 1) return route.fulfill({ status: 503, json: { message: '分析服务繁忙' } })
      const result = {
        facts: { period: ledger.inventoryDate, metrics: ['物料行数', '负差异', '正差异', '无法计算']
          .map((label, i) => ({ label, value: [12, 2, 1, 0][i] })),
        review: { basis: '盘点日 2026-07-31 → 2026-08-31 → 2026-09-30。与上期可比 10 行，其中 1 行需复核。', signals: ['鸡肉A（千克）· 连续 3 期负差异，突变（幅度至少翻倍），调整后差异 -1 → -2 → -5'],
          checks: ['按报废单核对报废数量，调整后差异已加回报废，不再扣减。'] },
        details: ['鸡肉A · 应存 90千克，调整后现存 83千克，报废 2千克，调整后差异 -5千克'] },
        conversationId,
        amountReview: ['鸡肉A · -5千克 × 2.25 元/千克（手填价）= -11.25 元'],
        analysis: calls === 3 ? '追问结果，先核对调拨单。' : '主要发现\n鸡肉A 存在负差异。\n建议核对\n请复核调拨记录和实际盘点数。', notice: '', retryable: false,
      }
      return route.fulfill({ contentType: 'text/event-stream', body:
        `event:start\ndata:${JSON.stringify({ ...result, requestId: 'request' })}\n\n` +
        `event:done\ndata:${JSON.stringify(result)}\n\n` })
    })
    await page.goto(`/inventory/accounts/11/ledgers/${ledger.id}`)
    const trigger = page.getByRole('button', { name: 'AI 分析' })
    await trigger.click()
    const dialog = page.getByRole('dialog', { name: '盘点差异分析' })
    await expect(dialog).toContainText('不会发送账号')
    await expect(dialog.getByText(/最多扣 2 次额度/)).toBeVisible()
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('inventory-quota.png'), animations: 'disabled' })
    await expect(dialog).toContainText('保留 30 天')
    expect(calls).toBe(0)
    await dialog.getByRole('button', { name: '开始分析' }).click()
    await expect(dialog.getByRole('alert')).toContainText('分析服务繁忙')
    await dialog.getByRole('button', { name: '重试' }).click()
    await expect(dialog).toContainText('请复核调拨记录')
    await expect(dialog).toContainText('连续 3 期负差异')
    await expect(dialog).toContainText('-11.25 元')
    await expect(dialog).toContainText('不再扣减')
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth && el.getBoundingClientRect().right <= innerWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('inventory-ai.png'), animations: 'disabled' })
    await dialog.getByText(/-11.25 元/).scrollIntoViewIfNeeded()
    await expect(dialog.getByText(/-11.25 元/)).toBeInViewport()
    await page.screenshot({ path: info.outputPath('inventory-amount.png'), animations: 'disabled' })
    await dialog.getByRole('button', { name: '追问核对步骤' }).click()
    await expect(dialog).toContainText('先核对调拨单')
    await dialog.getByRole('button', { name: '关闭', exact: true }).last().click()
    await expect(dialog).toBeHidden()
    await page.getByRole('textbox', { name: '第1行 鸡肉A 进货', exact: true }).fill('invalid')
    await expect(trigger).toBeDisabled()
    expect(calls).toBe(3)
  })
}
