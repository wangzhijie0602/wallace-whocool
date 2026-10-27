import { expect, test, type Page } from '@playwright/test'
import path from 'node:path'

const owner = { id: 1, username: 'admin', displayName: '超级管理员', email: null, enabled: true, superAdmin: true, createdAt: '2026-10-27T00:00:00Z', roles: ['SUPER_ADMIN'], permissions: ['users:read','users:write','roles:read','roles:write'], directPermissions: [] }
const field = (name: string, label: string, required = false, editable = true, type = 'text') => ({ name, label, required, editable, type })
const tables = [
  { name: 'catalog_products', label: '商品', description: '记录状态由配方自动计算。', editable: true, keys: ['code'], generatedKey: false, fields: [field('code','商品编码',true),field('name','商品名称',true),field('status','状态',false,true,'status')] },
  { name: 'catalog_materials', label: '物料', description: '标准单位用于配方用量与配送换算。', editable: true, keys: ['code'], generatedKey: false, fields: [field('code','物料编码',true),field('name','物料名称',true),field('standard_unit','标准单位')] },
  ...[['catalog_recipe_lines','配方明细']].map(([name,label]) => ({ name,label,description:'维护要货基础资料',editable:true,keys:['id'],generatedKey:true,fields:[field('id','记录编号',false,false)] })),
  { name:'catalog_supplier_materials',label:'供应商台账',description:'维护供应商',editable:true,keys:['manyibao_material_id'],generatedKey:false,fields:[field('manyibao_material_id','物料ID',true),field('material_name','物料名称',true),field('supplier_name','供应商'),field('contact_phone','联系电话'),field('storage_condition','保存条件',true)] },
  { name:'catalog_delivery_options',label:'配送规格',description:'维护配送规格及换算关系',editable:true,keys:['delivery_code'],generatedKey:false,fields:[field('delivery_code','配送编码',true),field('material_code','物料编码',true),field('delivery_name','配送名称',true),field('specification','规格'),field('delivery_unit','配送单位'),field('conversion_factor','换算系数',true,true,'decimal'),field('conversion_unit','换算单位')] },
]

async function setup(page: Page, user: typeof owner | null = owner) {
  let products = Array.from({ length: 21 }, (_, i) => ({ code: `010100${String(i + 1).padStart(3,'0')}`, name: i ? `测试商品 ${i + 1}` : '香辣鸡腿堡', status: i ? '未记录' : '已记录', status_override:'',recipe_line_count:i ? '0' : '2',recipe_summary:i ? '' : '腿肉 × 1 片；沙拉酱 × 16.5 克',version:'100' }))
  const materialChoices=[{code:'11003',name:'腿肉',unit:'片'},{code:'21004',name:'沙拉酱',unit:'克'}]
  let recipeLines=[{id:'1',materialCode:'11003',materialName:'腿肉',quantity:'1',unit:'片'},{id:'2',materialCode:'21004',materialName:'沙拉酱',quantity:'16.5',unit:'克'}]
  let recipeVersion='r1'
  let deliveryRows=[{delivery_code:'113001',material_code:'11003',delivery_name:'腿肉',specification:'150片/箱',delivery_unit:'箱',conversion_factor:'150',conversion_unit:'片',version:'100'}]
  let supplierRows=[{manyibao_material_id:'100',material_name:'豆浆粉',supplier_name:'测试供应商',contact_phone:'010-12345678',storage_condition:'冷冻',version:'100'}]
  let materialRows=[{code:'11003',name:'腿肉',standard_unit:'片',version:'100'}]
  let conflict = false
  let catalogCalls = 0
  await page.route(/^https?:\/\/[^/]+\/api\//, async route => {
    const url = new URL(route.request().url())
    const method = route.request().method()
    const endpoint = url.pathname.replace('/api','')
    if (endpoint === '/auth/me') { await route.fulfill(user ? { json:user } : { status:401,json:{message:'请先登录'} }); return }
    if (endpoint === '/auth/csrf') { await route.fulfill({json:{headerName:'X-CSRF-TOKEN',token:'test-token'}}); return }
    if (endpoint.startsWith('/admin/catalog')) {
      catalogCalls++
      if (endpoint.endsWith('/tables')) { await route.fulfill({json:tables}); return }
      if (endpoint.endsWith('/statuses')) {await route.fulfill({json:['_已下架','_料包','_无需记录','_包材','_礼品']});return}
      if(endpoint.includes('/choices/')) {
        const query=url.searchParams.get('query') || ''
        const choices=endpoint.endsWith('/products') ? products.map(p=>({code:p.code,name:p.name,unit:null})) : query ? [...materialChoices,{code:'M999',name:'后续物料',unit:'包'}].filter(item=>item.name.includes(query)||item.code.includes(query)) : materialChoices
        await route.fulfill({json:choices});return
      }
      if(endpoint.includes('/recipes/')) {
        const code=decodeURIComponent(endpoint.split('/').at(-1) || '')
        const product=products.find(p=>p.code===code)!
        if(method==='GET') {await route.fulfill({json:{productCode:code,productName:product.name,version:recipeVersion,lines:recipeLines}});return}
        const body=route.request().postDataJSON()
        if(conflict || body.version!==recipeVersion) {await route.fulfill({status:409,json:{message:'配方已被修改，请重新打开后编辑'}});return}
        recipeLines=body.lines.map((line:{id:string|null;materialCode:string;quantity:string},index:number)=>{const m=materialChoices.find(m=>m.code===line.materialCode)!;return {...line,id:line.id||String(index+10),materialName:m.name,unit:m.unit}})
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
        else if(!body.keys?.delivery_code || body.keys.id) {await route.fulfill({status:400,json:{message:'必须使用配送编码'}});return}
        else if(method==='PUT') deliveryRows=deliveryRows.map(row=>row.delivery_code===body.keys.delivery_code ? {...row,...body.values,version:'102'}:row)
        else if(method==='DELETE') deliveryRows=deliveryRows.filter(row=>row.delivery_code!==body.keys.delivery_code)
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

for (const identity of ['普通用户','其他管理员']) {
  test(`${identity}看不到菜单，直接地址被移回概览且不请求货物接口`, async ({page}) => {
    const state = await setup(page, {...owner,username:'someone@example.com',superAdmin:false,roles:[identity === '普通用户' ? 'USER' : 'ADMIN']})
    await page.goto('/catalog')
    await expect(page).toHaveURL('/')
    await expect(page.getByRole('navigation').getByRole('link',{name:'货物资料'})).toHaveCount(0)
    expect(state.calls()).toBe(0)
  })
}
test('未登录直接访问进入登录页', async ({page}) => {
  await setup(page,null); await page.goto('/catalog'); await expect(page).toHaveURL('/login')
})
test('admin 可以搜索、翻页和增删改，编辑不会改变编码', async ({page}) => {
  await setup(page)
  await page.goto('/catalog')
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
  await page.getByRole('button',{name:'保存',exact:true}).click()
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
  await expect(tabs).toHaveText(['商品','物料','配方','配送','供应商'])
  await expect(page.getByRole('heading')).toHaveCount(0)
  await expect(page.getByText('仅 admin 可见',{exact:true})).toHaveCount(0)
  await expect(page.getByText('维护要货计算使用的商品、配方与配送资料。',{exact:true})).toHaveCount(0)
  await expect(page.getByRole('button',{name:'导入检查',exact:true})).toHaveCount(0)
  await expect(page.getByRole('button',{name:'来源批次',exact:true})).toHaveCount(0)
  await expect(page.getByRole('button',{name:'原始记录',exact:true})).toHaveCount(0)
  await expect(page.getByRole('columnheader',{name:'状态',exact:true})).toBeVisible()
  for (const label of ['来源批次','来源行号','分类 / 原状态','备注','记录编号'])
    await expect(page.getByRole('columnheader',{name:label,exact:true})).toHaveCount(0)
  await page.setViewportSize({width:1440,height:1000})
  await page.screenshot({path:path.resolve(process.cwd(),'../tmp/catalog-admin-desktop.png'),fullPage:true})
  await page.setViewportSize({width:390,height:844})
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
  await expect(page.getByRole('textbox',{name:'物料ID',exact:true})).toBeVisible()
})
test('商品状态下拉枚举特殊状态，记录数量悬浮显示真实配方', async ({page}) => {
  await setup(page); await page.goto('/catalog')
  await page.getByLabel('2 条配方明细').hover()
  await expect(page.getByRole('tooltip')).toContainText('腿肉 × 1 片')
  await page.getByRole('button',{name:'编辑',exact:true}).first().click()
  await page.getByRole('combobox',{name:'状态',exact:true}).press('Enter')
  for (const status of ['已下架','料包','无需记录','包材','礼品']) await expect(page.getByRole('option',{name:status,exact:true})).toBeVisible()
  await expect(page.getByRole('option',{name:'自动：已记录',exact:true})).toBeVisible()
  await expect(page.getByText('编码保持不变',{exact:false})).toHaveCount(0)
  await expect(page.getByText('由配方决定',{exact:false})).toHaveCount(0)
  await expect(page.getByRole('option',{name:'未记录',exact:true})).toHaveCount(0)
  await page.getByRole('option',{name:'已下架',exact:true}).click()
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
  await expect(page.getByRole('option')).toHaveText(['常温','冷冻'])
  await page.getByRole('option',{name:'常温',exact:true}).click()
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('cell',{name:'常温',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'新增供应商',exact:true}).click()
  await dialog.getByRole('textbox',{name:'物料ID',exact:true}).fill('101')
  await dialog.getByRole('textbox',{name:'物料名称',exact:true}).fill('新物料')
  await dialog.getByRole('combobox',{name:'保存条件',exact:true}).press('Enter')
  await expect(page.getByRole('option')).toHaveText(['常温','冷冻'])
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
  await dialog.getByRole('combobox',{name:'配送单位',exact:true}).fill('托盘')
  await dialog.getByRole('combobox',{name:'配送单位',exact:true}).press('Enter')
  await dialog.getByRole('combobox',{name:'换算单位',exact:true}).fill('小包份')
  await dialog.getByRole('combobox',{name:'换算单位',exact:true}).press('Enter')
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  await expect(page.getByRole('cell',{name:'托盘',exact:true})).toBeVisible()
  await expect(page.getByRole('cell',{name:'小包份',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'编辑',exact:true}).click()
  await expect(dialog.getByText('托盘',{exact:true})).toBeVisible()
  await expect(dialog.getByText('小包份',{exact:true})).toBeVisible()
  await page.screenshot({path:path.resolve(process.cwd(),'../tmp/catalog-custom-units.png'),fullPage:true,animations:'disabled'})
})
