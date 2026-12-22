import { expect, test, type Page } from '@playwright/test'
import { openNavigationMenu } from './helpers/main-navigation'
import path from 'node:path'

const owner = { id: 1, username: 'renamed-owner', enabled: true, superAdmin: true, createdAt: '2026-10-27T00:00:00Z', roles: ['SUPER_ADMIN'], permissions: ['users:manage','roles:read','roles:write','catalog:manage'], directPermissions: [] }
const field = (name: string, label: string, required = false, editable = true, type = 'text') => ({ name, label, required, editable, type })
const tables = [
  { name:'catalog_pending_items',label:'待完善',description:'待补齐资料',editable:false,keys:['id'],generatedKey:true,fields:[field('target_label','资料类型',false,false),field('record_code','编码',false,false),field('record_name','名称',false,false),field('missing_labels','待补内容',false,false),field('created_at','上报时间',false,false)] },
  { name: 'catalog_products', label: '商品', description: '记录状态由配方自动计算。', editable: true, keys: ['code'], generatedKey: false, fields: [field('code','商品编码',true),field('name','商品名称',true),field('status','状态',false,true,'status')] },
  { name: 'catalog_materials', label: '物料', description: '标准单位用于配方用量与配送换算。', editable: true, keys: ['code'], generatedKey: false, fields: [field('code','物料编码',true),field('name','物料名称',true),field('standard_unit','标准单位'),field('unit_price','单价',false,false,'decimal')] },
  ...[['catalog_recipe_lines','配方明细']].map(([name,label]) => ({ name,label,description:'维护要货基础资料',editable:true,keys:['id'],generatedKey:true,fields:[field('id','记录编号',false,false)] })),
  { name:'catalog_delivery_suppliers',label:'配送供应商',description:'按配送编码维护供应商',editable:true,keys:['delivery_code'],generatedKey:false,fields:[field('delivery_code','配送编码',true),field('material_name','配送名称',true),field('supplier_name','供应商'),field('contact_phone','联系电话'),field('storage_condition','保存条件')] },
  { name:'catalog_supplier_materials',label:'供应商台账',description:'维护供应商',editable:true,keys:['manyibao_material_id'],generatedKey:false,fields:[field('manyibao_material_id','物料ID',true),field('material_name','物料名称',true),field('supplier_name','供应商'),field('contact_phone','联系电话'),field('storage_condition','保存条件',true)] },
  { name:'catalog_delivery_options',label:'配送规格',description:'维护配送规格及换算关系',editable:true,keys:['delivery_code','delivery_unit'],generatedKey:false,fields:[field('delivery_code','配送编码',true),field('material_code','物料编码',true),field('delivery_name','配送名称',true),field('specification','规格'),field('delivery_unit','配送单位',true),field('conversion_factor','换算系数',true,true,'decimal'),field('conversion_unit','换算单位')] },
]

async function setup(page: Page, user: typeof owner | null = owner) {
  let products = Array.from({ length: 21 }, (_, i) => ({ code: `010100${String(i + 1).padStart(3,'0')}`, name: i ? `测试商品 ${i + 1}` : '香辣鸡腿堡', status: i ? '未记录' : '已记录', status_override:'',recipe_line_count:i ? '0' : '2',recipe_summary:i ? '' : '腿肉 × 1 片；沙拉酱 × 16.5 克',version:'100' }))
  const materialChoices=[{code:'11003',name:'腿肉',unit:'片'},{code:'21004',name:'沙拉酱',unit:'克'}]
  let recipeLines=[{id:'1',materialCode:'11003',materialName:'腿肉',quantity:'1',unit:'片'},{id:'2',materialCode:'21004',materialName:'沙拉酱',quantity:'16.5',unit:'克'}]
  let recipeVersion='r1'
  let deliveryRows=[{delivery_code:'113001',material_code:'11003',delivery_name:'腿肉',specification:'150片/箱',delivery_unit:'箱',conversion_factor:'150',conversion_unit:'片',version:'100'}]
  let supplierRows=[{manyibao_material_id:'100',material_name:'豆浆粉',supplier_name:'测试供应商',contact_phone:'010-12345678',storage_condition:'冷冻',version:'100'}]
  let materialRows=[{code:'11003',name:'腿肉',standard_unit:'片',unit_price:'0.01376083',version:'100'}]
  let conflict = false
  let catalogCalls = 0
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const url = new URL(route.request().url())
    const method = route.request().method()
    const endpoint = url.pathname.replace('/api','')
    if (endpoint === '/auth/me') { await route.fulfill(user ? { json:user } : { status:401,json:{message:'请先登录'} }); return }
    if (endpoint === '/manyibao-accounts') return route.fulfill({ json: { items: [], total: 0 } })
    if (endpoint === '/auth/csrf') { await route.fulfill({json:{headerName:'X-CSRF-TOKEN',token:'test-token'}}); return }
    if (endpoint.startsWith('/admin/catalog')) {
      catalogCalls++
      if (endpoint.endsWith('/tables')) { await route.fulfill({json:tables}); return }
      if (endpoint.endsWith('/statuses')) {await route.fulfill({json:['_已下架','_料包','_无需记录','_包材','_礼品']});return}
      if(endpoint.includes('/choices/')) {
        const query=url.searchParams.get('query') || ''
        const choices=endpoint.endsWith('/products') ? products.filter(p=>p.name.includes(query)||p.code.includes(query)).map(p=>({code:p.code,name:p.name,unit:null})) : query ? [...materialChoices,{code:'M999',name:'后续物料',unit:'包'}].filter(item=>item.name.includes(query)||item.code.includes(query)) : materialChoices
        await route.fulfill({json:choices});return
      }
      if(endpoint.includes('/recipes/')) {
        const code=decodeURIComponent(endpoint.split('/').at(-1) || '')
        const product=products.find(p=>p.code===code)!
        if(method==='GET') {await route.fulfill({json:{productCode:code,productName:product.name,version:recipeVersion,lines:recipeLines}});return}
        const body=route.request().postDataJSON()
        if(conflict || body.version!==recipeVersion) {await route.fulfill({status:409,json:{message:'配方已被修改，请重新打开后编辑'}});return}
        recipeLines=body.lines.map((line:{id:string|null;materialCode:string;quantity:string},index:number)=>{const m=[...materialChoices,{code:'M999',name:'后续物料',unit:'包'}].find(m=>m.code===line.materialCode)!;return {...line,id:line.id||String(index+10),materialName:m.name,unit:m.unit}})
        recipeVersion+='x'
        product.recipe_line_count=String(recipeLines.length)
        product.recipe_summary=recipeLines.map(line=>`${line.materialName} × ${line.quantity} ${line.unit}`).join('；')
        product.status=product.status_override || (recipeLines.length ? '已记录' : '未记录')
        await route.fulfill({status:204,body:''});return
      }
      if (method === 'GET') {
        let data: Record<string,string>[] = endpoint.endsWith('/catalog_products') ? products : endpoint.endsWith('/catalog_supplier_materials') ? supplierRows : endpoint.endsWith('/catalog_delivery_options') ? deliveryRows : endpoint.endsWith('/catalog_recipe_lines') ? products.filter(p=>Number(p.recipe_line_count)>0).map(p=>({product_code:p.code,product_name:p.name,recipe_summary:p.recipe_summary,recipe_line_count:p.recipe_line_count,recipe_version:recipeVersion})) : endpoint.endsWith('/catalog_materials') ? materialRows : [{ id:'1',values_json:'["010100001","香辣鸡腿堡"]',version:'100' }]
        const query = url.searchParams.get('query') || ''
        data = data.filter(row => Object.values(row).some(value => String(value ?? '').includes(query)))
        const status = url.searchParams.get('status') || ''
        if (status) data = data.filter(row => row.status === status)
        const current = Number(url.searchParams.get('page') || 1)
        await route.fulfill({json:{items:data.slice((current-1)*20,current*20),total:data.length,page:current,size:20}}); return
      }
      const body = route.request().postDataJSON()
      if(endpoint.endsWith('/catalog_materials')) {
        if(method==='POST') materialRows.push({...body.values,version:'101'})
        if(method==='PUT') materialRows=materialRows.map(row=>row.code===body.keys.code ? {...row,...body.values,version:'102'}:row)
        if(method==='DELETE') materialRows=materialRows.filter(row=>row.code!==body.keys.code)
        await route.fulfill({status:method==='POST'?201:204,body:''});return
      }
      if(endpoint.endsWith('/catalog_supplier_materials')) {
        if(method==='POST') supplierRows.push({...body.values,version:'101'})
        if(method==='PUT') supplierRows=supplierRows.map(row=>row.manyibao_material_id===body.keys.manyibao_material_id ? {...row,...body.values,version:'102'}:row)
        if(method==='DELETE') supplierRows=supplierRows.filter(row=>row.manyibao_material_id!==body.keys.manyibao_material_id)
        await route.fulfill({status:method==='POST'?201:204,body:''});return
      }
      if(endpoint.endsWith('/catalog_delivery_options')) {
        if(method==='POST') deliveryRows.push({...body.values,version:'101'})
        else if(!body.keys?.delivery_code || !body.keys?.delivery_unit || body.keys.id) {await route.fulfill({status:400,json:{message:'必须使用配送编码'}});return}
        else if(method==='PUT') deliveryRows=deliveryRows.map(row=>row.delivery_code===body.keys.delivery_code && row.delivery_unit===body.keys.delivery_unit ? {...row,...body.values,version:'102'}:row)
        else if(method==='DELETE') deliveryRows=deliveryRows.filter(row=>row.delivery_code!==body.keys.delivery_code || row.delivery_unit!==body.keys.delivery_unit)
        await route.fulfill({status:method==='POST'?201:204,body:''});return
      }
      if (method === 'POST') products.unshift({...body.values,status:body.values.status||'未记录',status_override:body.values.status||'',recipe_line_count:'0',recipe_summary:'',version:'101'})
      if (method === 'PUT') {
        if (conflict) { await route.fulfill({status:409,json:{message:'该记录已被修改或删除，请刷新后重新编辑'}}); return }
        products = products.map(row => row.code === body.keys.code ? {...row,...body.values,status_override:body.values.status||'',status:body.values.status || (Number(row.recipe_line_count)>0?'已记录':'未记录'),version:'102'} : row)
      }
      if (method === 'DELETE') products = products.filter(row => row.code !== body.keys.code)
      await route.fulfill({status: method === 'POST' ? 201 : 204,body:''}); return
    }
    await route.fulfill({status:404,json:{message:'不存在'}})
  })
  return { calls: () => catalogCalls, conflict: () => {conflict=true}, setDeliveryMaterial: (code:string) => {deliveryRows[0]!.material_code=code} }
}

for (const width of [1280, 320]) {
  test(`配送物料匹配需要手选、确认后查看记录（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    await setup(page, { ...owner, permissions: [...owner.permissions, 'ai:use'] })
    let saved = false
    const root = '**/api/admin/catalog/material-matches'
    const draft = { name: '原味果粉', code: 'D1', specification: '10袋/箱', unit: '箱', conversionUnit: '克' }
    await page.route('**/api/admin/catalog/pending?*', route => route.fulfill({ json: {
      items: saved ? [] : [{ id: '18', target_table: 'catalog_delivery_options', target_label: '配送规格',
        record_code: 'D1 / 箱', record_name: '原味果粉', missing_labels: '换算系数' }],
      total: saved ? 0 : 1, page: 1, size: 20,
    } }))
    await page.route(root + '/18', route => route.fulfill({ json: {
      draft, fingerprint: 'match', candidates: [
        { code: 'M1', name: '果粉', unit: '克', reasons: ['正式配送别名一致'], warnings: ['已有不同包装规格，请核实换算系数'],
          references: ['原味果粉 · D1 · 500克/袋'] },
        { code: 'M2', name: '果粉', unit: '升', reasons: ['物料名称一致'], warnings: ['草稿换算单位与标准单位不兼容'], references: [] },
      ],
    } }))
    await page.route(root + '/18/explain?*', route => {
      expect(new URL(route.request().url()).searchParams.get('fingerprint')).toBe('match')
      return route.fulfill({ json: { analysis: '请核对净含量', notice: '' } })
    })
    await page.route(root + '/18/confirm', route => {
      expect(route.request().headers()['x-csrf-token']).toBe('test-token')
      expect(route.request().postDataJSON()).toEqual({ fingerprint: 'match', materialCode: 'M1', factor: '5', unit: '千克', confirmed: true })
      saved = true
      return route.fulfill({ status: 204 })
    })
    await page.route(root + '/recent', route => route.fulfill({ json: [{
      deliveryCode: 'D1', deliveryName: draft.name, deliveryUnit: '箱', specification: draft.specification,
      materialCode: 'M1', materialName: '果粉', standardUnit: '克', factor: '5', conversionUnit: '千克',
      actorId: '1', confirmedAt: '2026-12-18T03:00:00Z', basis: '正式配送别名一致',
    }] }))
    await page.goto('/catalog')
    await page.getByRole('button', { name: '待完善', exact: true }).click()
    await page.getByRole('button', { name: 'AI 匹配' }).click()
    const dialog = page.getByRole('dialog', { name: '物料智能匹配' })
    const button = (name: string) => dialog.getByRole('button', { name })
    await expect(button('核对匹配')).toBeDisabled()
    await expect(dialog).toContainText('存在多个候选')
    await expect(dialog).toContainText('不兼容')
    await button('AI 解读候选').click()
    await expect(dialog).toContainText('请核对净含量')
    await expect(button('核对匹配')).toBeDisabled()
    await dialog.getByRole('radio', { name: /M2/ }).check()
    await dialog.getByLabel('换算系数').fill('2')
    await dialog.getByRole('radio', { name: /M1/ }).check()
    await expect(dialog.getByLabel('换算系数')).toHaveValue('')
    await dialog.getByText(/参考配送规格/).click()
    await expect(dialog.getByText(/500克/)).toBeVisible()
    await dialog.getByLabel('换算系数').fill('5')
    await dialog.getByLabel('换算单位').fill('千克')
    await page.screenshot({ path: info.outputPath('match.png'), animations: 'disabled' })
    await button('核对匹配').click()
    await expect(dialog).toContainText('1 箱 = 5 千克')
    await expect(button('确认匹配')).toBeInViewport()
    expect(saved).toBe(false)
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await page.screenshot({ path: info.outputPath('confirm.png'), animations: 'disabled' })
    await button('确认匹配').click()
    await expect(dialog).toHaveCount(0)
    expect(saved).toBe(true)
    await expect(page.getByRole('button', { name: 'AI 匹配' })).toHaveCount(0)
    await page.getByRole('button', { name: '匹配记录' }).click()
    await expect(page.getByRole('dialog', { name: '物料匹配记录' })).toContainText('1 箱 = 5 千克')
  })

  test(`缺配方商品选择参考、确认差异与冲突重载（${width}）`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 780 })
    await setup(page, { ...owner, permissions: [...owner.permissions, 'ai:use'] })
    let saves = 0
    let reads = 0
    const root = '**/api/admin/catalog/recipes/010100002/suggestions'
    await page.route(root, route => {
      reads++
      return route.fulfill({ json: {
        name: '测试商品 2', version: 'v' + reads, fingerprint: 'key',
        candidates: [{ code: 'P1', name: '测试商品 1', similarity: 75, version: 'r1', lines: [
          { id: '11', materialCode: '11003', materialName: '腿肉', quantity: '1', unit: '片' },
          { id: '12', materialCode: '21004', materialName: '沙拉酱', quantity: '16.5', unit: '克' },
        ] }],
      } })
    })
    await page.route(root + '/explain?*', route => {
      expect(route.request().headers()['x-csrf-token']).toBe('test-token')
      expect(new URL(route.request().url()).searchParams.get('fingerprint')).toBe('key')
      return route.fulfill({ json: { analysis: '请核实腿肉规格', notice: '' } })
    })
    await page.route(root + '/apply', route => {
      expect(route.request().headers()['x-csrf-token']).toBe('test-token')
      expect(route.request().postDataJSON()).toEqual({ version: 'v' + reads, source: 'P1', sourceVersion: 'r1',
        lines: [{ id: '11', quantity: '2.25' }], confirmed: true })
      saves++
      return saves === 1 ? route.fulfill({ status: 409, json: { message: '配方已变化' } }) : route.fulfill({ status: 204 })
    })
    await page.goto('/catalog')
    await page.getByRole('button', { name: '仅看缺配方' }).click()
    await expect(page.getByText('香辣鸡腿堡', { exact: true })).toHaveCount(0)
    await page.getByRole('button', { name: 'AI 补配方' }).first().click()
    const dialog = page.getByRole('dialog', { name: 'AI 补配方' })
    const button = (name: string) => dialog.getByRole('button', { name })
    await button('AI 对比参考配方').click()
    await expect(dialog).toContainText('请核实腿肉规格')
    for (let attempt = 0; attempt < 2; attempt++) {
      await expect(button('核对变更')).toBeDisabled()
      await button('测试商品 1').click()
      await dialog.getByRole('checkbox', { name: /沙拉酱/ }).uncheck()
      await dialog.getByLabel('腿肉用量').fill('2.25')
      expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
      await page.screenshot({ path: info.outputPath('recipe.png'), animations: 'disabled' })
      await button('核对变更').click()
      await expect(dialog).toContainText('变更前 · 暂无配方')
      await expect(dialog).toContainText('变更后 · 新增 1 项')
      await expect(dialog).toContainText('+ 2.25 片')
      await expect(dialog).not.toContainText('沙拉酱')
      expect(saves).toBe(attempt)
      await expect(button('确认保存')).toBeInViewport()
      await page.screenshot({ path: info.outputPath('changes.png'), animations: 'disabled' })
      await button('确认保存').click()
      if (!attempt) {
        await expect(dialog).toContainText('配方已变化')
        await expect(dialog).toContainText('+ 2.25 片')
        await expect(button('确认保存')).toBeDisabled()
        await button('重新匹配').click()
        await expect(button('测试商品 1')).toHaveAttribute('aria-pressed', 'false')
      }
    }
    await expect(dialog).toHaveCount(0)
    expect(saves).toBe(2)
  })
}

test('没有完整相似配方时只提供手工维护提示', async ({ page }) => {
  await setup(page, { ...owner, permissions: [...owner.permissions, 'ai:use'] })
  await page.route('**/api/admin/catalog/recipes/*/suggestions', route => route.fulfill({
    json: { name: '测试商品 2', version: 'v1', fingerprint: 'key', candidates: [] },
  }))
  await page.goto('/catalog')
  await page.getByRole('button', { name: 'AI 补配方' }).first().click()
  const dialog = page.getByRole('dialog', { name: 'AI 补配方' })
  await expect(dialog).toContainText('请在「配方」页手工新增')
  await expect(dialog.getByRole('button', { name: /变更|保存|对比/ })).toHaveCount(0)
  await dialog.getByRole('button', { name: '取消' }).click()
  await expect(dialog).toHaveCount(0)
})

test('仅有货物管理权限时保留手工维护并隐藏辅助入口', async ({ page }) => {
  await setup(page)
  await page.goto('/catalog')
  await expect(page.getByText('测试商品 2', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'AI 补配方' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '仅看缺配方' })).toHaveCount(0)
})

test('物料显示系统单价，编辑窗口不允许填写单价', async ({ page }) => {
  await setup(page)
  await page.goto('/catalog')
  await page.getByRole('button', { name: '物料', exact: true }).click()
  await expect(page.getByRole('columnheader', { name: '单价', exact: true })).toBeVisible()
  await expect(page.getByText('0.01376', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '编辑', exact: true }).first().click()
  await expect(page.getByRole('dialog').getByRole('textbox', { name: '单价', exact: true })).toHaveCount(0)
})

for (const identity of ['普通用户','其他管理员']) {
  test(`${identity}看不到菜单，直接地址被移回首页且不请求货物接口`, async ({page}) => {
    const state = await setup(page, {...owner,username:'someone@example.com',superAdmin:false,roles:[identity === '普通用户' ? 'USER' : 'ADMIN'],permissions:owner.permissions.filter(code => code !== 'catalog:manage')})
    await page.goto('/catalog')
    await expect(page).toHaveURL('/')
    const administration = await openNavigationMenu(page, '网站管理')
    await expect(administration.getByRole('menuitem')).toHaveText(['用户管理'])
    expect(state.calls()).toBe(0)
  })
}
test('未登录直接访问进入登录页', async ({page}) => {
  await setup(page,null); await page.goto('/catalog'); await expect(page).toHaveURL('/login')
})
test('admin 可以搜索、翻页和增删改，编辑不会改变编码', async ({page}) => {
  await setup(page)
  await page.goto('/')
  const administration = await openNavigationMenu(page, '网站管理')
  await expect(administration.getByRole('menuitem')).toHaveText(['用户管理', '角色管理', 'AI 调用设置', '货物资料'])
  await administration.getByRole('menuitem', { name: '货物资料', exact: true }).click()
  await expect(page.getByRole('navigation',{name:'资料分类'})).toBeVisible()
  await expect(page.getByText('共 21 条')).toBeVisible()
  await page.getByRole('button',{name:'下一页',exact:true}).click()
  await expect(page.getByRole('cell',{name:'测试商品 21',exact:true})).toBeVisible()
  await page.getByRole('textbox',{name:'搜索资料'}).fill('香辣')
  await page.getByRole('button',{name:'搜索',exact:true}).click()
  await expect(page.getByText('共 1 条')).toBeVisible()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  await expect(page.getByRole('textbox',{name:'商品编码',exact:true})).toBeDisabled()
  await expect(page.getByRole('textbox',{name:'商品编码',exact:true})).toHaveValue('010100001')
  await expect(page.getByRole('dialog').locator('.el-form-item').filter({has:page.getByRole('textbox',{name:'商品编码',exact:true})})).toHaveClass(/is-required/)
  await page.screenshot({path:path.resolve(process.cwd(),'../tmp/catalog-readonly-code.png'),fullPage:true,animations:'disabled'})
  await page.getByRole('textbox',{name:'商品名称',exact:true}).fill('香辣鸡腿堡修订')
  const saved = page.waitForRequest(request =>
    request.method() === 'PUT' && request.url().endsWith('/admin/catalog/catalog_products'),
  )
  await page.getByRole('button',{name:'保存',exact:true}).click()
  expect((await saved).postDataJSON().values.status).toBeNull()
  await expect(page.getByRole('cell',{name:'香辣鸡腿堡修订',exact:true})).toBeVisible()
  await page.getByRole('textbox',{name:'搜索资料'}).fill('')
  await page.getByRole('button',{name:'搜索',exact:true}).click()
  await page.getByRole('button',{name:'新增商品',exact:true}).click()
  await page.getByRole('textbox',{name:'商品编码',exact:true}).fill('000009')
  await page.getByRole('textbox',{name:'商品名称',exact:true}).fill('手工新增商品')
  await page.getByRole('button',{name:'保存',exact:true}).click()
  const row = page.getByRole('row').filter({hasText:'手工新增商品'})
  await expect(row).toContainText('000009')
  await row.getByRole('button',{name:'删除',exact:true}).click()
  await page.getByRole('button',{name:'取消',exact:true}).click()
  await expect(row).toBeVisible()
  await row.getByRole('button',{name:'删除',exact:true}).click()
  await page.getByRole('button',{name:'删除',exact:true}).last().click()
  await expect(row).toHaveCount(0)
})
test('保存冲突保留编辑内容', async ({page}) => {
  const state = await setup(page)
  await page.goto('/catalog')
  await page.getByRole('button',{name:'编辑',exact:true}).first().click()
  await page.getByRole('textbox',{name:'商品名称',exact:true}).fill('保留未保存修改')
  state.conflict()
  await page.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('dialog')).toContainText('已被修改或删除')
  await expect(page.getByRole('textbox',{name:'商品名称',exact:true})).toHaveValue('保留未保存修改')
  await page.getByRole('button',{name:'取消',exact:true}).click()
  await expect(page.getByRole('button',{name:'导入检查',exact:true})).toHaveCount(0)
})
test('桌面与手机页面布局', async ({page}) => {
  await setup(page); await page.goto('/catalog')
  await expect(page.getByRole('cell',{name:'香辣鸡腿堡',exact:true})).toBeVisible()
  const tabs=page.getByRole('navigation',{name:'资料分类'}).getByRole('button')
  await expect(tabs).toHaveText(['商品','物料','配方','配送','配送供应商','供应商','待完善'])
  await expect(page.getByRole('heading')).toHaveCount(0)
  await expect(page.getByText('仅 admin 可见',{exact:true})).toHaveCount(0)
  await expect(page.getByText('维护要货计算使用的商品、配方与配送资料。',{exact:true})).toHaveCount(0)
  await expect(page.getByRole('button',{name:'导入检查',exact:true})).toHaveCount(0)
  await expect(page.getByRole('button',{name:'来源批次',exact:true})).toHaveCount(0)
  await expect(page.getByRole('button',{name:'原始记录',exact:true})).toHaveCount(0)
  await expect(page.getByRole('button',{name:'按 状态 过滤',exact:true})).toBeVisible()
  for (const label of ['来源批次','来源行号','分类 / 原状态','备注','记录编号'])
    await expect(page.getByRole('columnheader',{name:label,exact:true})).toHaveCount(0)
  await page.setViewportSize({width:1440,height:1000})
  await page.screenshot({path:path.resolve(process.cwd(),'../tmp/catalog-admin-desktop.png'),fullPage:true})
  await page.setViewportSize({width:320,height:780})
  const mobileProducts = page.getByRole('table', { name: '商品资料列表' })
  await expect(mobileProducts).toBeVisible()
  const status = page.getByRole('combobox', { name: '状态', exact: true })
  await status.selectOption('已记录')
  await expect(mobileProducts.getByRole('row')).toHaveCount(2)
  await mobileProducts.getByText('2 条配方明细', { exact: true }).click()
  await expect(mobileProducts.getByText(/沙拉酱 × 16.5 克/)).toBeVisible()
  await expect(mobileProducts.getByRole('button', { name: '编辑', exact: true })).toBeVisible()
  expect(await mobileProducts.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth)).toBe(true)
  await page.screenshot({path:path.resolve(process.cwd(),'../tmp/catalog-admin-mobile.png'),fullPage:true})
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.getByRole('button',{name:'物料',exact:true}).click()
  await expect(page.getByRole('cell',{name:'腿肉',exact:true})).toBeVisible()
  for (const label of ['来源批次','来源行号'])
    await expect(page.getByRole('columnheader',{name:label,exact:true})).toHaveCount(0)
  await expect(page.getByRole('columnheader',{name:'标准单位',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'配送',exact:true}).click()
  await expect(page.getByRole('columnheader',{name:'换算系数',exact:true})).toBeVisible()
  await expect(page.getByRole('columnheader',{name:'物料编码',exact:true})).toBeVisible()
  for (const label of ['来源批次','来源行号','货盘物料名称','货盘单位'])
    await expect(page.getByRole('columnheader',{name:label,exact:true})).toHaveCount(0)
  await page.getByRole('button',{name:'供应商',exact:true}).click()
  await expect(page.getByRole('columnheader',{name:'物料ID',exact:true})).toBeVisible()
  await expect(page.getByRole('columnheader',{name:'满意堡物料 Id',exact:true})).toHaveCount(0)
  await page.getByRole('button',{name:'新增供应商',exact:true}).click()
  const supplierDialog = page.getByRole('dialog', { name: '新增供应商' })
  await expect(supplierDialog.getByRole('textbox',{name:'物料ID',exact:true})).toBeVisible()
  const box = (await supplierDialog.boundingBox())!
  expect(box.x + box.width).toBeLessThanOrEqual(320)
  await supplierDialog.getByRole('button', { name: '取消', exact: true }).click()
  await page.getByRole('button', { name: '配方', exact: true }).click()
  await page.getByRole('table', { name: '配方资料列表' }).getByRole('button', { name: '编辑', exact: true }).click()
  const recipeDialog = page.getByRole('dialog', { name: '编辑商品配方' })
  await expect(recipeDialog.getByRole('combobox', { name: '物料 1' })).toBeVisible()
  expect(await recipeDialog.evaluate(dialog => dialog.scrollWidth <= dialog.clientWidth)).toBe(true)
})
test('商品状态列筛选全部商品并与搜索分页配合', async ({page}) => {
  await setup(page);await page.goto('/catalog')
  await page.getByRole('button',{name:'下一页',exact:true}).click()
  await expect(page.getByRole('cell',{name:'测试商品 21',exact:true})).toBeVisible()
  const filter=page.getByRole('button',{name:'按 状态 过滤',exact:true})
  await filter.click()
  const filtered=page.waitForRequest(request=>new URL(request.url()).searchParams.get('status')==='已记录')
  await page.getByText('已记录',{exact:true}).last().click()
  expect(new URL((await filtered).url()).searchParams.get('page')).toBe('1')
  await expect(page.getByText('共 1 条',{exact:true})).toBeVisible()
  await expect(page.getByRole('cell',{name:'香辣鸡腿堡',exact:true})).toBeVisible()
  await filter.click()
  await page.getByText('未记录',{exact:true}).last().click()
  await expect(page.getByText('共 20 条',{exact:true})).toBeVisible()
  await page.getByRole('textbox',{name:'搜索资料',exact:true}).fill('测试商品 21')
  await page.getByRole('button',{name:'搜索',exact:true}).click()
  await expect(page.getByText('共 1 条',{exact:true})).toBeVisible()
  await expect(page.getByRole('cell',{name:'测试商品 21',exact:true})).toBeVisible()
  await filter.click()
  await page.getByText('已下架',{exact:true}).last().click()
  await expect(page.getByText('共 0 条',{exact:true})).toBeVisible()
  await page.getByRole('button',{name:'物料',exact:true}).click()
  await page.getByRole('button',{name:'商品',exact:true}).click()
  await expect(page.getByText('共 21 条',{exact:true})).toBeVisible()
})

test('商品状态下拉枚举特殊状态，记录数量悬浮显示真实配方', async ({page}) => {
  await setup(page); await page.goto('/catalog')
  await page.getByLabel('2 条配方明细').hover()
  await expect(page.getByRole('tooltip')).toContainText('腿肉 × 1 片')
  await page.getByRole('button',{name:'编辑',exact:true}).first().click()
  // 点击会等待弹窗中的控件位置稳定，避免入场动画期间下拉选项发生偏移。
  const statusSelect = page.getByRole('dialog').locator('.el-select').filter({
    has: page.getByRole('combobox', { name: '状态', exact: true }),
  })
  await statusSelect.getByText('自动：已记录', { exact: true }).click()
  for (const status of ['已下架','料包','无需记录','包材','礼品']) await expect(page.getByRole('option',{name:status,exact:true})).toBeVisible()
  await expect(page.getByRole('option',{name:'自动：已记录',exact:true})).toBeVisible()
  await expect(page.getByText('编码保持不变',{exact:false})).toHaveCount(0)
  await expect(page.getByText('由配方决定',{exact:false})).toHaveCount(0)
  await expect(page.getByRole('option',{name:'未记录',exact:true})).toHaveCount(0)
  await page.getByRole('option',{name:'已下架',exact:true}).click()
  await expect(statusSelect).toContainText('已下架')
  const saved = page.waitForRequest(request => request.method() === 'PUT' && request.url().endsWith('/admin/catalog/catalog_products'))
  await page.getByRole('button',{name:'保存',exact:true}).click()
  expect((await saved).postDataJSON().values.status).toBe('_已下架')
  await expect(page.getByRole('cell').filter({hasText:/^已下架/})).toBeVisible()
  await expect(page.getByRole('cell').filter({hasText:'_已下架'})).toHaveCount(0)
  await page.getByRole('button',{name:'编辑',exact:true}).first().click()
  await expect(page.getByRole('dialog').locator('.el-select__selected-item').filter({hasText:/^已下架$/})).toBeVisible()
})
test('配方按商品关联展示，编辑消耗后汇总更新，清空后自动未记录', async ({page}) => {
  await setup(page); await page.goto('/catalog')
  await page.getByRole('button',{name:'配方',exact:true}).click()
  await expect(page.getByRole('cell',{name:'香辣鸡腿堡',exact:true})).toBeVisible()
  await expect(page.getByRole('cell').filter({hasText:'腿肉 × 1 片；沙拉酱 × 16.5 克'})).toBeVisible()
  await page.screenshot({path:path.resolve(process.cwd(),'../tmp/catalog-recipes-desktop.png'),fullPage:true})
  for(const label of ['记录编号','来源批次','来源行号','备注']) await expect(page.getByRole('columnheader',{name:label,exact:true})).toHaveCount(0)
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  await expect(page.getByRole('dialog',{name:'编辑商品配方'})).toBeVisible()
  await expect(page.getByText('记录状态随配方自动更新。清空全部物料并保存会移除该商品的配方。',{exact:true})).toHaveCount(0)
  await expect(page.getByRole('textbox',{name:'用量 1',exact:true})).toBeEnabled()
  await page.screenshot({path:path.resolve(process.cwd(),'../tmp/catalog-recipe-editor.png'),fullPage:true,animations:'disabled'})
  await page.getByRole('textbox',{name:'用量 1',exact:true}).fill('1.25')
  await page.getByRole('button',{name:'保存配方',exact:true}).click()
  await expect(page.getByRole('cell').filter({hasText:'腿肉 × 1.25 片'})).toBeVisible()
  await page.getByRole('button',{name:'删除',exact:true}).click()
  await page.getByRole('button',{name:'删除',exact:true}).last().click()
  await expect(page.getByText('共 0 个商品')).toBeVisible()
  await page.getByRole('button',{name:'商品',exact:true}).click()
  const product=page.getByRole('row').filter({hasText:'香辣鸡腿堡'})
  await expect(product).toContainText('未记录')
  await expect(page.getByLabel('2 条配方明细')).toHaveCount(0)
})
test('新增配方的商品可按名称和编码搜索，候选仅展示本次匹配结果', async ({ page }) => {
  await setup(page)
  await page.goto('/catalog')
  await page.getByRole('button', { name: '配方', exact: true }).click()
  await page.getByRole('button', { name: '新增配方', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: '编辑商品配方' })
  const input = dialog.getByRole('combobox', { name: '商品', exact: true })
  await input.fill('测试商品 21')
  await expect(page.getByRole('option', { name: '测试商品 21（010100021）', exact: true })).toBeVisible()
  await expect(page.getByRole('option', { name: '香辣鸡腿堡（010100001）', exact: true })).toHaveCount(0)
  await input.fill('没有这个商品')
  await expect(page.getByRole('option')).toHaveCount(0)
  await input.fill('010100021')
  await page.getByRole('option', { name: '测试商品 21（010100021）', exact: true }).click()
  await expect(dialog.locator('.el-select').first()).toContainText('测试商品 21（010100021）')
  await expect(dialog.getByRole('button', { name: '添加物料', exact: true })).toBeEnabled()
})

test('等待配方详情时关闭编辑器，重新打开后仍能选择商品', async ({ page }) => {
  await setup(page)
  let release = () => {}
  const gate = new Promise<void>(resolve => { release = resolve })
  await page.route('**/api/admin/catalog/recipes/010100021', async route => {
    await gate
    await route.fallback()
  })
  await page.goto('/catalog')
  await page.getByRole('button', { name: '配方', exact: true }).click()
  const addRecipe = page.getByRole('button', { name: '新增配方', exact: true })
  await addRecipe.click()
  const dialog = page.getByRole('dialog', { name: '编辑商品配方' })
  const product = dialog.getByRole('combobox', { name: '商品', exact: true })

  try {
    await product.fill('010100021')
    const requested = page.waitForRequest('**/api/admin/catalog/recipes/010100021')
    await page.getByRole('option', { name: '测试商品 21（010100021）', exact: true }).click()
    await requested
    await dialog.getByRole('button', { name: '取消', exact: true }).click()
    await addRecipe.click()
    await expect(product).toBeEnabled()
  } finally {
    release()
  }
})

test('商品搜索迟到响应不覆盖新关键词结果，关闭后不污染重新打开的候选', async ({ page }) => {
  await setup(page)
  let release = () => {}, requested = false
  const gate = new Promise<void>(resolve => { release = resolve })
  await page.route('**/api/admin/catalog/choices/products?**', async route => {
    const query = new URL(route.request().url()).searchParams.get('query')
    if (query !== '旧商品') return route.fallback()
    requested = true
    await gate
    await route.fulfill({ json: [{ code: 'OLD', name: '旧商品', unit: null }] }).catch(() => {})
  })
  await page.goto('/catalog')
  await page.getByRole('button', { name: '配方', exact: true }).click()
  await page.getByRole('button', { name: '新增配方', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: '编辑商品配方' })
  const input = dialog.getByRole('combobox', { name: '商品', exact: true })
  await input.fill('旧商品')
  await expect.poll(() => requested).toBe(true)
  await input.fill('测试商品 21')
  await expect(page.getByRole('option', { name: '测试商品 21（010100021）', exact: true })).toBeVisible()
  release()
  await expect(page.getByRole('option', { name: '旧商品（OLD）', exact: true })).toHaveCount(0)
  await expect(page.getByRole('option', { name: '香辣鸡腿堡（010100001）', exact: true })).toHaveCount(0)
  await dialog.getByRole('button', { name: '取消', exact: true }).click()
  await page.getByRole('button', { name: '新增配方', exact: true }).click()
  await dialog.getByRole('combobox', { name: '商品', exact: true }).click()
  await expect(page.getByRole('option', { name: '香辣鸡腿堡（010100001）', exact: true })).toBeVisible()
  await expect(page.getByRole('option', { name: '旧商品（OLD）', exact: true })).toHaveCount(0)
})

test('打开配方物料时优先展示商品同名和近似物料，手动搜索只展示关键词结果', async ({ page }) => {
  await setup(page)
  await page.route('**/api/admin/catalog/choices/materials?**', async route => {
    const query = new URL(route.request().url()).searchParams.get('query') || ''
    if (query === '香辣鸡腿堡') return route.fulfill({ json: [{ code: 'EXACT', name: '香辣鸡腿堡', unit: '份' }] })
    if (!query) return route.fulfill({ json: [{ code: '000', name: '普通物料', unit: '克' }, { code: 'SIM', name: '香辣鸡腿', unit: '片' }] })
    return route.fallback()
  })
  await page.goto('/catalog')
  await page.getByRole('button', { name: '配方', exact: true }).click()
  await page.getByRole('button', { name: '编辑', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: '编辑商品配方' })
  await expect(dialog.getByRole('textbox', { name: '用量 1', exact: true })).toBeEnabled()
  const material = dialog.getByRole('combobox', { name: '物料 1', exact: true })
  await material.click()
  const options = page.getByRole('listbox').getByRole('option')
  await expect(options).toHaveText(['香辣鸡腿堡（EXACT）', '香辣鸡腿（SIM）', '普通物料（000）'])
  await material.fill('21004')
  await expect(options).toHaveText(['沙拉酱（21004）'])
  await options.first().click()
  await expect(dialog.locator('.recipe-input-row').first().locator('.recipe-unit')).toHaveText('克')
})

test('推荐物料的迟到响应不会覆盖用户后来输入的搜索结果', async ({ page }) => {
  await setup(page)
  let release = () => {}, requested = false, returned = false
  const gate = new Promise<void>(resolve => { release = resolve })
  await page.route('**/api/admin/catalog/choices/materials?**', async route => {
    if (new URL(route.request().url()).searchParams.get('query') !== '香辣鸡腿堡') return route.fallback()
    requested = true
    await gate
    await route.fulfill({ json: [{ code: 'EXACT', name: '香辣鸡腿堡', unit: '份' }] })
    returned = true
  })
  await page.goto('/catalog')
  await page.getByRole('button', { name: '配方', exact: true }).click()
  await page.getByRole('button', { name: '编辑', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: '编辑商品配方' })
  await expect(dialog.getByRole('textbox', { name: '用量 1', exact: true })).toBeEnabled()
  const material = dialog.getByRole('combobox', { name: '物料 1', exact: true })
  await material.click()
  await expect.poll(() => requested).toBe(true)
  await material.fill('21004')
  await expect(page.getByRole('listbox').getByRole('option')).toHaveText(['沙拉酱（21004）'])
  release()
  await expect.poll(() => returned).toBe(true)
  await expect(page.getByRole('listbox').getByRole('option')).toHaveText(['沙拉酱（21004）'])
})

test('配方物料支持名称编码搜索且不混入旧结果',async ({page})=>{
  await setup(page);await page.goto('/catalog')
  await page.getByRole('button',{name:'配方',exact:true}).click()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  const dialog=page.getByRole('dialog',{name:'编辑商品配方'})
  const material=dialog.getByRole('combobox',{name:'物料 1',exact:true})
  await expect(dialog.getByRole('textbox',{name:'用量 1',exact:true})).toBeEnabled()
  await material.fill('沙拉')
  await expect(page.getByRole('option',{name:'沙拉酱（21004）',exact:true})).toBeVisible()
  await expect(page.getByRole('option',{name:'腿肉（11003）',exact:true})).not.toBeVisible()
  await material.fill('M999')
  await expect(page.getByRole('option',{name:'后续物料（M999）',exact:true})).toBeVisible()
  await expect(page.getByRole('option',{name:'沙拉酱（21004）',exact:true})).not.toBeVisible()
  await page.getByRole('option',{name:'后续物料（M999）',exact:true}).click()
  await expect(dialog.getByText('包',{exact:true})).toBeVisible()
  await expect(dialog.getByText('沙拉酱（21004）',{exact:true})).toBeVisible()
  await material.fill('没有这种物料')
  await expect(page.getByRole('listbox').getByRole('option')).not.toBeVisible()
  await material.fill('M999')
  await page.getByRole('option',{name:'后续物料（M999）',exact:true}).click()
  await dialog.getByRole('button',{name:'保存配方',exact:true}).click()
  await expect(dialog).not.toBeVisible()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  await expect(dialog.getByText('后续物料（M999）',{exact:true})).toBeVisible()
})

test('配送编码排首列物料编码排末列，按配送编码编辑和删除',async ({page})=>{
  await setup(page);await page.goto('/catalog')
  await page.getByRole('button',{name:'配送',exact:true}).click()
  const headers=await page.getByRole('columnheader').allTextContents()
  expect(headers[0]!.trim()).toBe('配送编码')
  expect(headers.at(-2)!.trim()).toBe('物料编码')
  await expect(page.getByRole('columnheader',{name:'记录编号',exact:true})).toHaveCount(0)
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  await expect(page.getByRole('textbox',{name:'配送编码',exact:true})).toBeDisabled()
  await expect(page.getByRole('textbox',{name:'配送编码',exact:true})).toHaveValue('113001')
  await page.getByRole('textbox',{name:'换算系数',exact:true}).fill('151')
  await page.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('cell',{name:'151',exact:true})).toBeVisible()
  await expect(page.getByRole('cell',{name:'113001',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'删除',exact:true}).click()
  await page.getByRole('button',{name:'删除',exact:true}).last().click()
  await expect(page.getByText('共 0 条')).toBeVisible()
})
test('配送新增编辑用物料名称编码下拉选择，编辑回显不在初始结果中的物料',async ({page})=>{
  const state=await setup(page);state.setDeliveryMaterial('M999')
  await page.goto('/catalog')
  await page.getByRole('button',{name:'配送',exact:true}).click()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  const dialog=page.getByRole('dialog')
  await expect(dialog.getByText('后续物料（M999）',{exact:true})).toBeVisible()
  await expect(dialog.getByRole('textbox',{name:'物料编码',exact:true})).toHaveCount(0)
  await dialog.getByRole('combobox',{name:'物料编码',exact:true}).fill('沙拉')
  await page.getByRole('option',{name:'沙拉酱（21004）',exact:true}).click()
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('cell',{name:'21004',exact:true})).toBeVisible()
  await expect(page.getByRole('cell',{name:'113001',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'新增配送',exact:true}).click()
  await dialog.getByRole('textbox',{name:'配送编码',exact:true}).fill('NEW-DELIVERY')
  await dialog.getByRole('combobox',{name:'物料编码',exact:true}).fill('11003')
  await page.getByRole('option',{name:'腿肉（11003）',exact:true}).click()
  await dialog.getByRole('textbox',{name:'配送名称',exact:true}).fill('新增规格')
  await dialog.getByRole('combobox',{name:'配送单位',exact:true}).click()
  await page.getByRole('option',{name:'箱',exact:true}).click()
  await dialog.getByRole('textbox',{name:'换算系数',exact:true}).fill('10')
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  const row=page.getByRole('row').filter({hasText:'NEW-DELIVERY'})
  await expect(row).toContainText('11003')
  await page.getByRole('button',{name:'编辑',exact:true}).first().click()
  await expect(dialog.getByText('沙拉酱（21004）',{exact:true})).toBeVisible()
  await page.screenshot({path:path.resolve(process.cwd(),'../tmp/catalog-delivery-material-select.png'),fullPage:true,animations:'disabled'})
})
test('供应商新增编辑的保存条件下拉仅常温和冷冻',async ({page})=>{
  await setup(page);await page.goto('/catalog')
  await page.getByRole('button',{name:'供应商',exact:true}).click()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  const dialog=page.getByRole('dialog')
  await expect(dialog.getByText('冷冻',{exact:true})).toBeVisible()
  await dialog.getByRole('combobox',{name:'保存条件',exact:true}).press('Enter')
  await expect(page.getByRole('listbox').getByRole('option')).toHaveText(['常温','冷冻'])
  await page.getByRole('option',{name:'常温',exact:true}).click()
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('cell',{name:'常温',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'新增供应商',exact:true}).click()
  await dialog.getByRole('textbox',{name:'物料ID',exact:true}).fill('101')
  await dialog.getByRole('textbox',{name:'物料名称',exact:true}).fill('新物料')
  await dialog.getByRole('combobox',{name:'保存条件',exact:true}).press('Enter')
  await expect(page.getByRole('listbox').getByRole('option')).toHaveText(['常温','冷冻'])
  await page.getByRole('option',{name:'冷冻',exact:true}).click()
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('row').filter({hasText:'新物料'})).toContainText('冷冻')
})
test('标准单位配送单位换算单位支持常用选项和自定义，保存后可回显',async ({page})=>{
  await setup(page);await page.goto('/catalog')
  await page.getByRole('button',{name:'物料',exact:true}).click()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  const dialog=page.getByRole('dialog')
  await expect(dialog.getByRole('textbox',{name:'物料编码',exact:true})).toBeDisabled()
  await expect(dialog.getByRole('textbox',{name:'物料编码',exact:true})).toHaveValue('11003')
  const standard=dialog.getByRole('combobox',{name:'标准单位',exact:true})
  await standard.press('Enter')
  for(const unit of ['个','片','克','千克','箱','包','袋','毫升','升']) await expect(page.getByRole('option',{name:unit,exact:true})).toBeVisible()
  await page.getByRole('option',{name:'克',exact:true}).click()
  await standard.fill('小份')
  await standard.press('Enter')
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('cell',{name:'小份',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  await expect(dialog.getByText('小份',{exact:true})).toBeVisible()
  await dialog.getByRole('button',{name:'取消',exact:true}).click()
  await page.getByRole('button',{name:'新增物料',exact:true}).click()
  await dialog.getByRole('textbox',{name:'物料编码',exact:true}).fill('CUSTOM-MATERIAL')
  await dialog.getByRole('textbox',{name:'物料名称',exact:true}).fill('自定义单位物料')
  await dialog.getByRole('combobox',{name:'标准单位',exact:true}).fill('大份')
  await dialog.getByRole('combobox',{name:'标准单位',exact:true}).press('Enter')
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('row').filter({hasText:'CUSTOM-MATERIAL'})).toContainText('大份')
  await page.getByRole('button',{name:'配送',exact:true}).click()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  await expect(dialog.getByRole('textbox',{name:'配送编码',exact:true})).toBeDisabled()
  await expect(dialog.getByRole('textbox',{name:'配送编码',exact:true})).toHaveValue('113001')
  await expect(dialog.getByRole('textbox',{name:'配送单位',exact:true})).toBeDisabled()
  await dialog.getByRole('combobox',{name:'换算单位',exact:true}).fill('小包份')
  await dialog.getByRole('combobox',{name:'换算单位',exact:true}).press('Enter')
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('cell',{name:'箱',exact:true})).toBeVisible()
  await expect(page.getByRole('cell',{name:'小包份',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  await expect(dialog.getByRole('textbox',{name:'配送单位',exact:true})).toHaveValue('箱')
  await expect(dialog.getByText('小包份',{exact:true})).toBeVisible()
  await page.screenshot({path:path.resolve(process.cwd(),'../tmp/catalog-custom-units.png'),fullPage:true,animations:'disabled'})
})


test('盘点物料候选保留来源并由管理员确认', async ({ page }) => {
  await setup(page)
  let completed = false
  await page.route('**/api/admin/catalog/pending**', async route => {
    if (route.request().method() === 'POST') {
      expect(route.request().postDataJSON()).toEqual({version:'601',values:{code:'INV-M1',name:'盘点新物料',standard_unit:'片'}})
      completed = true
      return route.fulfill({status:204,body:''})
    }
    return route.fulfill({json:{items:completed?[]:[{id:'61',version:'601',target_table:'catalog_materials',target_label:'物料',record_code:'INV-M1',record_name:'盘点新物料',missing_labels:'待管理员确认',source_label:'盘点：献县店 · 2026-09-30 · INV900',data_json:JSON.stringify({code:'INV-M1',name:'盘点新物料',standard_unit:'片'})}],total:completed?0:1,page:1,size:20}})
  })
  await page.goto('/catalog')
  await page.getByRole('button',{name:'待完善',exact:true}).click()
  await expect(page.getByRole('cell',{name:'待管理员确认',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'补充资料',exact:true}).click()
  const dialog=page.getByRole('dialog')
  await expect(dialog.getByText('盘点：献县店 · 2026-09-30 · INV900',{exact:true})).toBeVisible()
  await expect(dialog.getByRole('textbox',{name:'物料编码',exact:true})).toHaveValue('INV-M1')
  await expect(dialog.getByRole('textbox',{name:'物料编码',exact:true})).toBeDisabled()
  await expect(dialog.getByRole('textbox',{name:'物料名称',exact:true})).toHaveValue('盘点新物料')
  expect(completed).toBe(false)
  await dialog.getByRole('button',{name:'补齐并转入正式资料',exact:true}).click()
  await expect(dialog).not.toBeVisible()
  expect(completed).toBe(true)
})

test('要货供应商候选保留物料ID和来源，补充后提交正式资料', async ({ page }) => {
  await setup(page)
  let completed=false
  const initial={manyibao_material_id:'27471',material_name:'小番茄沙司',supplier_name:'河北配送',contact_phone:null,storage_condition:null}
  await page.route('**/api/admin/catalog/pending**',async route=>{
    if(route.request().method()==='POST') {
      expect(route.request().postDataJSON()).toEqual({version:'701',values:{...initial,contact_phone:'13800138000',storage_condition:'常温'}})
      completed=true;return route.fulfill({status:204,body:''})
    }
    return route.fulfill({json:{items:completed?[]:[{id:'71',version:'701',target_table:'catalog_supplier_materials',target_label:'供应商',record_code:'27471',record_name:'小番茄沙司',missing_labels:'联系电话、保存条件',source_type:'demand_supplier',source_label:'要货：献县店 · 2026-10-27 · PS1001',data_json:JSON.stringify(initial)}],total:completed?0:1,page:1,size:20}})
  })
  await page.goto('/catalog')
  await page.getByRole('button',{name:'待完善',exact:true}).click()
  await page.getByRole('button',{name:'补充资料',exact:true}).click()
  const dialog=page.getByRole('dialog')
  await expect(dialog.getByText('要货：献县店 · 2026-10-27 · PS1001',{exact:true})).toBeVisible()
  await expect(dialog.getByRole('textbox',{name:'物料ID',exact:true})).toHaveValue('27471')
  await expect(dialog.getByRole('textbox',{name:'物料ID',exact:true})).toBeDisabled()
  await expect(dialog.getByText('以下为要货明细生成的供应商候选资料，请核对物料和供应商名称，补充联系电话及保存条件后保存。',{exact:true})).toBeVisible()
  await dialog.getByRole('textbox',{name:'联系电话',exact:true}).fill('13800138000')
  await dialog.getByRole('combobox',{name:'保存条件',exact:true}).press('Enter')
  await page.getByRole('option',{name:'常温',exact:true}).click()
  await dialog.getByRole('button',{name:'补齐并转入正式资料',exact:true}).click()
  await expect(dialog).not.toBeVisible();expect(completed).toBe(true)
})

test('待完善资料类型跨页筛选并与搜索叠加', async ({ page }) => {
  await setup(page)
  const pending = Array.from({ length: 21 }, (_, index) => ({
    id: String(index + 1), target_table: 'catalog_delivery_options', target_label: '配送规格',
    record_code: 'D-' + index, record_name: '配送物料 ' + index,
  }))
  pending.push({ id: '22', target_table: 'catalog_delivery_suppliers', target_label: '配送供应商',
    record_code: 'S-22', record_name: '待补联系人' })
  await page.route('**/api/admin/catalog/pending**', route => {
    const params = new URL(route.request().url()).searchParams
    const target = params.get('targetTable')
    const query = params.get('query') || ''
    const current = Number(params.get('page'))
    const rows = pending.filter(row => (!target || row.target_table === target) && row.record_name.includes(query))
    return route.fulfill({ json: { items: rows.slice((current - 1) * 20, current * 20), total: rows.length, page: current, size: 20 } })
  })
  await page.goto('/catalog')
  await page.getByRole('button', { name: '待完善', exact: true }).click()
  await expect(page.getByText('共 22 条', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一页', exact: true }).click()
  await expect(page.getByRole('cell', { name: 'S-22', exact: true })).toBeVisible()
  const filter = page.getByRole('button', { name: '按 资料类型 过滤', exact: true })
  await filter.click()
  await expect(page.getByRole('radio', { name: '配送规格', exact: true })).toBeVisible()
  const filtered = page.waitForRequest(request => new URL(request.url()).searchParams.get('targetTable') === 'catalog_delivery_suppliers')
  await page.getByRole('radio', { name: '配送供应商', exact: true }).click()
  expect(new URL((await filtered).url()).searchParams.get('page')).toBe('1')
  await expect(page.getByText('共 1 条', { exact: true })).toBeVisible()
  await expect(page.getByRole('cell', { name: 'S-22', exact: true })).toBeVisible()
  await page.getByRole('textbox', { name: '搜索资料', exact: true }).fill('配送物料')
  await page.getByRole('button', { name: '搜索', exact: true }).click()
  await expect(page.getByText('共 0 条', { exact: true })).toBeVisible()
  await filter.click()
  await page.getByRole('radio', { name: '全部', exact: true }).click()
  await expect(page.getByText('共 21 条', { exact: true })).toBeVisible()
})

test('配送供应商补充表单可搜索并带入联系人，保留已有正式字段', async ({ page }) => {
  await setup(page)
  const records = [
    { manyibao_material_id: '00341', material_name: '配送原料甲', supplier_name: '华北供应商', contact_phone: '010-12345678', storage_condition: '常温' },
    { manyibao_material_id: '00452', material_name: '配送原料乙', supplier_name: '其他供应商', contact_phone: '0317-1234567', storage_condition: '冷冻' },
  ]
  const initial = { delivery_code: 'S-22', material_name: '配送货物甲', supplier_name: null, contact_phone: null, storage_condition: null }
  const partial = { ...initial, delivery_code: 'S-23', material_name: '配送货物乙', supplier_name: '华北供应商', storage_condition: '冷藏' }
  const submissions: unknown[] = []
  await page.route('**/api/admin/catalog/catalog_supplier_materials?**', route => {
    const query = new URL(route.request().url()).searchParams.get('query') || ''
    const rows = records.filter(row => Object.values(row).some(value => value.includes(query)))
    return route.fulfill({ json: { items: rows, total: rows.length, page: 1, size: 20 } })
  })
  await page.route('**/api/admin/catalog/pending**', route => {
    if (route.request().method() === 'POST') {
      submissions.push(route.request().postDataJSON())
      return route.fulfill({ status: 204 })
    }
    const items = [initial, partial].map((values, index) => ({
      id: String(index + 1), version: '701', action: index === 0 ? 'create' : 'update',
      target_table: 'catalog_delivery_suppliers', target_label: '配送供应商',
      record_code: values.delivery_code, record_name: values.material_name, data_json: JSON.stringify(values),
    }))
    return route.fulfill({ json: { items, total: items.length, page: 1, size: 20 } })
  })
  await page.goto('/catalog')
  await page.getByRole('button', { name: '待完善', exact: true }).click()
  const dialog = page.getByRole('dialog')
  const picker = dialog.getByRole('combobox', { name: '从供应商资料带入', exact: true })
  const supplier = dialog.getByRole('textbox', { name: '供应商', exact: true })
  const phone = dialog.getByRole('textbox', { name: '联系电话', exact: true })
  await page.getByRole('row').filter({ hasText: 'S-22' }).getByRole('button', { name: '补充资料' }).click()
  await picker.click()
  const searched = page.waitForRequest(request => new URL(request.url()).searchParams.get('query') === '00341')
  await picker.fill('00341')
  await searched
  await page.getByRole('option', { name: '华北供应商 · 010-12345678 · 配送原料甲 · 00341', exact: true }).click()
  await expect(supplier).toHaveValue('华北供应商')
  await expect(phone).toHaveValue('010-12345678')
  await expect(dialog.getByRole('textbox', { name: '配送名称', exact: true })).toHaveValue('配送货物甲')
  expect(submissions).toHaveLength(0)
  await dialog.getByRole('combobox', { name: '保存条件', exact: true }).press('Enter')
  await page.getByRole('option', { name: '冷冻', exact: true }).click()
  await dialog.getByRole('button', { name: '补齐并转入正式资料', exact: true }).click()
  await expect(dialog).not.toBeVisible()
  expect(submissions).toEqual([{ version: '701', values: { ...initial, supplier_name: '华北供应商', contact_phone: '010-12345678', storage_condition: '冷冻' } }])

  await page.getByRole('row').filter({ hasText: 'S-23' }).getByRole('button', { name: '补充资料' }).click()
  await expect(supplier).toBeDisabled()
  await expect(phone).toHaveValue('')
  await picker.click()
  await expect(page.getByRole('option', { name: /华北供应商/ })).toBeVisible()
  await expect(page.getByRole('option', { name: /其他供应商/ })).toHaveCount(0)
  await page.getByRole('option', { name: /华北供应商/ }).click()
  await expect(supplier).toHaveValue('华北供应商')
  await expect(phone).toHaveValue('010-12345678')
  await expect(dialog.getByText('冷藏', { exact: true })).toBeVisible()
})

test('待完善资料使用对应类型表单，补齐后转入正式表', async ({ page }) => {
  await setup(page)
  const initial = { delivery_code: 'D-PENDING', delivery_name: '待完善腿肉', specification: '150片/箱', delivery_unit: '箱', material_code: null, conversion_factor: null, conversion_unit: null }
  let done = false
  let submitted: Record<string, string | null> | undefined
  await page.route('**/api/admin/catalog/pending**', async route => {
    if (route.request().method() === 'POST') {
      const body = route.request().postDataJSON()
      expect(body.version).toBe('501')
      expect(route.request().headers()['x-csrf-token']).toBe('test-token')
      submitted = body.values
      done = true
      return route.fulfill({ status: 204, body: '' })
    }
    return route.fulfill({ json: { items: done ? [] : [{ id:'31', version:'501', created_at:'2026-10-27T18:56:05.186443Z', target_table:'catalog_delivery_options', target_label:'配送规格', record_code:'D-PENDING', record_name:'待完善腿肉', missing_labels:'物料编码、换算系数、换算单位', data_json:JSON.stringify(initial), keys_json:JSON.stringify({delivery_code:'D-PENDING'}) }], total:done ? 0 : 1, page:1,size:20 } })
  })
  await page.goto('/catalog')
  await page.getByRole('button', { name:'待完善',exact:true }).click()
  await expect(page.getByRole('cell', { name:'D-PENDING',exact:true })).toBeVisible()
  await expect(page.getByRole('cell', { name:'2026-10-28 02:56:05',exact:true })).toBeVisible()
  await page.getByRole('button', { name:'补充资料',exact:true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByRole('textbox', { name:'配送编码',exact:true })).toHaveValue('D-PENDING')
  await expect(dialog.getByRole('textbox', { name:'配送编码',exact:true })).toBeDisabled()
  await expect(dialog.getByRole('textbox', { name:'配送名称',exact:true })).toHaveValue('待完善腿肉')
  await dialog.getByRole('button', { name:'补齐并转入正式资料',exact:true }).click()
  await expect(dialog.getByText('请填写物料编码', {exact:true})).toBeVisible()
  expect(submitted).toBeUndefined()
  await dialog.getByRole('combobox', { name:'物料编码',exact:true }).click()
  await page.getByRole('option', { name:'腿肉（11003）',exact:true }).click()
  await dialog.getByRole('textbox', { name:'换算系数',exact:true }).fill('150')
  await dialog.getByRole('combobox', { name:'换算单位',exact:true }).click()
  await page.getByRole('option', { name:'片',exact:true }).click()
  await dialog.getByRole('button', { name:'补齐并转入正式资料',exact:true }).click()
  await expect(dialog).not.toBeVisible()
  await expect(page.getByText('共 0 条', {exact:true})).toBeVisible()
  expect(submitted).toEqual({...initial,material_code:'11003',conversion_factor:'150',conversion_unit:'片'})
})


test('配送补充时新增缺失物料，冲突保留表单且成功自动选入', async ({ page }) => {
  await setup(page)
  const initial = { delivery_code:'D-NEW-MATERIAL', delivery_name:'待完善礼品', specification:'20个/盒', delivery_unit:'盒', material_code:null, conversion_factor:null, conversion_unit:null }
  const created: Record<string, string>[] = []
  let completes = 0
  await page.route('**/api/admin/catalog/pending**', async route => {
    if (route.request().method() === 'POST') { completes++; return route.fulfill({status:204,body:''}) }
    return route.fulfill({json:{items:[{id:'32',version:'502',target_table:'catalog_delivery_options',target_label:'配送规格',record_code:'D-NEW-MATERIAL',record_name:'待完善礼品',missing_labels:'物料编码、换算系数',data_json:JSON.stringify(initial)}],total:1,page:1,size:20}})
  })
  await page.route('**/api/admin/catalog/catalog_materials', async route => {
    if (route.request().method() !== 'POST') return route.fallback()
    expect(route.request().headers()['x-csrf-token']).toBe('test-token')
    const values = route.request().postDataJSON().values
    created.push(values)
    return values.code === '11003' ? route.fulfill({status:409,json:{message:'物料编码已存在'}}) : route.fulfill({status:201,body:''})
  })
  await page.goto('/catalog')
  await page.getByRole('button',{name:'待完善',exact:true}).click()
  await page.getByRole('button',{name:'补充资料',exact:true}).click()
  const parent = page.getByRole('dialog',{name:'补充配送资料',exact:true})
  await parent.getByRole('button',{name:'新增物料',exact:true}).click()
  const child = page.getByRole('dialog',{name:'新增物料并选入配送',exact:true})
  await expect(child.getByRole('textbox',{name:'新物料名称',exact:true})).toHaveValue('待完善礼品')
  await child.getByRole('button',{name:'取消',exact:true}).click()
  await expect(parent).toBeVisible()
  await expect(parent.getByRole('textbox',{name:'规格',exact:true})).toHaveValue('20个/盒')
  await parent.getByRole('button',{name:'新增物料',exact:true}).click()
  await child.getByRole('button',{name:'新增并选入',exact:true}).click()
  await expect(child.getByText('请填写物料编码、物料名称和标准单位',{exact:true})).toBeVisible()
  expect(created).toHaveLength(0)
  await child.getByRole('textbox',{name:'新物料编码',exact:true}).fill('11003')
  await child.getByRole('combobox',{name:'新物料标准单位',exact:true}).click()
  await page.getByRole('option',{name:'个',exact:true}).click()
  await child.getByRole('button',{name:'新增并选入',exact:true}).click()
  await expect(child.getByText('物料编码已存在',{exact:true})).toBeVisible()
  await child.getByRole('textbox',{name:'新物料编码',exact:true}).fill('M-GIFT-NEW')
  await child.getByRole('button',{name:'新增并选入',exact:true}).click()
  await expect(child).not.toBeVisible()
  await expect(parent.getByText('待完善礼品（M-GIFT-NEW）',{exact:true})).toBeVisible()
  await expect(parent.getByRole('textbox',{name:'配送名称',exact:true})).toHaveValue(initial.delivery_name)
  await expect(parent.getByRole('textbox',{name:'规格',exact:true})).toHaveValue(initial.specification)
  await expect(parent.getByRole('textbox',{name:'换算系数',exact:true})).toHaveValue('')
  await parent.getByRole('button',{name:'补齐并转入正式资料',exact:true}).click()
  await expect(parent.getByText('请填写换算系数',{exact:true})).toBeVisible()
  expect(completes).toBe(0)
  expect(created[1]).toEqual({code:'M-GIFT-NEW',name:'待完善礼品',standard_unit:'个'})
})
