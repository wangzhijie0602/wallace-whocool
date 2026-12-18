<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, onUnmounted, ref, watch } from 'vue'
import axios from 'axios'
import { ElAlert, ElButton, ElDialog, ElForm, ElFormItem, ElInput, ElMessage, ElMessageBox, ElOption, ElPagination, ElSelect, ElTable, ElTableColumn, ElTooltip } from 'element-plus'
import { useMediaQuery } from '../composables/useMediaQuery'
import CatalogRecipeEditor from '../components/CatalogRecipeEditor.vue'
import AppShell from '../layouts/AppShell.vue'
import { CATALOG_PAGE_SIZE, catalogApi, type CatalogChoice, type CatalogRow, type CatalogTable } from '../api/catalog'
import { errorMessage } from '../api/errors'
import { formatUnitPrice } from '../utils/demand-price'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const canManageCatalog = computed(() => auth.can('catalog:manage'))
const MaterialMatches = defineAsyncComponent(() => import('../components/MaterialMatches.vue'))
// 空字符串显示最近的确认记录，null 关闭弹窗。
const matchId = ref<string | null>(null)
const RecipeSuggestions = defineAsyncComponent(() => import('../components/RecipeSuggestions.vue'))
const suggestionCode = ref('')
const canSuggest = computed(() => canManageCatalog.value && auth.can('ai:use'))
watch(canSuggest, allowed => {
  if (!allowed) {
    suggestionCode.value = ''
    matchId.value = null
  }
})
const tables = ref<(CatalogTable & { typeLabel: string })[]>([])
const activeName = ref('catalog_products')
const isPending = computed(() => activeName.value === 'catalog_pending_items')
const editor = computed(() => isPending.value ? tables.value.find(table => table.name === selected.value?.target_table) : active.value)
const active = computed(() => tables.value.find(table => table.name === activeName.value))
const rows = ref<CatalogRow[]>([])
const total = ref(0)
const page = ref(1)
const search = ref('')
const appliedSearch = ref('')
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const formError = ref('')
const dialog = ref(false)
const selected = ref<CatalogRow | null>(null)
const form = ref<Record<string, string>>({})
const initialForm = ref<CatalogRow>({})
const pendingDeliverySupplier = computed(() => isPending.value && selected.value?.target_table === 'catalog_delivery_suppliers')
const supplierContactFields = ['supplier_name', 'contact_phone']
const supplierFields = [...supplierContactFields, 'storage_condition']
function preserveSupplierField(name: string) {
  return pendingDeliverySupplier.value && selected.value?.action === 'update' && !!initialForm.value[name]?.trim()
}
const canCopySupplier = computed(() => pendingDeliverySupplier.value && supplierContactFields.some(field => !preserveSupplierField(field)))
const supplierRecords = ref<CatalogRow[]>([])
const supplierSearchLoading = ref(false)
const supplierSearchError = ref('')
let supplierSearchId = 0
function matchesSupplierForm(record: CatalogRow) {
  return supplierContactFields.every(field => !preserveSupplierField(field) || record[field]?.trim() === initialForm.value[field]?.trim())
    && supplierContactFields.some(field => !preserveSupplierField(field) && !!record[field]?.trim())
}
async function searchSupplierRecords(query: string) {
  if (!dialog.value || !canCopySupplier.value) return
  const id = ++supplierSearchId
  supplierSearchLoading.value = true
  supplierSearchError.value = ''
  supplierRecords.value = []
  try {
    const { data } = await catalogApi.list('catalog_supplier_materials', 1, query.trim().slice(0, 200))
    if (id === supplierSearchId && dialog.value) supplierRecords.value = data.items.filter(matchesSupplierForm)
  } catch (cause) {
    if (id === supplierSearchId && dialog.value) supplierSearchError.value = await failure(cause)
  } finally {
    if (id === supplierSearchId) supplierSearchLoading.value = false
  }
}
function copySupplierContact(code: string) {
  if (busy.value || !dialog.value || !canCopySupplier.value) return
  const record = supplierRecords.value.find(row => row.manyibao_material_id === code)
  if (!record || !matchesSupplierForm(record)) return
  for (const field of supplierContactFields) {
    const value = record[field]?.trim()
    if (value && !preserveSupplierField(field)) form.value[field] = value
  }
}
function supplierRecordLabel(record: CatalogRow) {
  return [record.supplier_name, record.contact_phone, record.material_name, record.manyibao_material_id].filter(Boolean).join(' · ')
}
const commonUnits = ['个', '只', '片', '块', '份', '对', '串', '张', '支', '根', '条', '粒', '套', '包', '袋', '盒', '箱', '件', '瓶', '桶', '罐', '杯', '卷', '本', '双', '克', '千克', 'kg', '毫克', '毫升', '升']
const unitFields = ['standard_unit', 'delivery_unit', 'conversion_unit']
const unitOptions = (field: string) => [...new Set([...(form.value[field] ? [form.value[field]] : []), ...commonUnits])]
const statuses = ref<string[]>([])
const statusLabel = (status: string) => status.replace(/^_/, '')
const tableFilter = ref('')
const filterColumn = computed(() => isPending.value ? 'target_label' : activeName.value === 'catalog_products' ? 'status' : '')
const filterOptions = computed(() => isPending.value
  ? tables.value.filter(table => table.editable).map(table => ({ text: table.typeLabel, value: table.name }))
  : ['已记录', '未记录', ...statuses.value].map(value => ({ text: statusLabel(value), value })))
function filterRows(filters: Record<string, string[]>) {
  applyFilter(filters[filterColumn.value]?.[0] || '')
}
function applyFilter(value: string) {
  tableFilter.value = value
  page.value = 1
  void load()
}
const deliveryMaterials = ref<CatalogChoice[]>([])
const chosenDeliveryMaterial = ref<CatalogChoice | null>(null)
const materialDialog = ref(false), materialError = ref('')
const newMaterial = ref({ code: '', name: '', standard_unit: '' })
function openNewMaterial() {
  if (busy.value) return
  newMaterial.value = { code: '', name: form.value.delivery_name || '', standard_unit: '' }
  materialError.value = ''; materialDialog.value = true
}
async function createDeliveryMaterial() {
  if (busy.value) return
  const values = Object.fromEntries(Object.entries(newMaterial.value).map(([key, value]) => [key, value.trim()]))
  if (!values.code || !values.name || !values.standard_unit) { materialError.value = '请填写物料编码、物料名称和标准单位'; return }
  const parentForm = form.value
  busy.value = true; materialError.value = ''
  try {
    await catalogApi.create('catalog_materials', { values })
    if (dialog.value && form.value === parentForm && canManageCatalog.value) {
      materialSearchId++
      form.value.material_code = values.code
      chosenDeliveryMaterial.value = { code: values.code, name: values.name, unit: values.standard_unit }
      deliveryMaterialsLoading.value = false
    }
    materialDialog.value = false
    ElMessage.success('物料已新增并选入配送资料，请继续填写换算信息')
  } catch (cause) { materialError.value = await failure(cause) }
  finally { busy.value = false }
}
const dateFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
  hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false,
})
function displayDate(value: string | null | undefined) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  const parts = Object.fromEntries(dateFormatter.formatToParts(date).map(part => [part.type, part.value]))
  return `${parts.year}-${parts.month}-${parts.day} ${parts.hour}:${parts.minute}:${parts.second}`
}
const deliveryMaterialsLoading = ref(false)
let materialSearchId = 0
const deliveryMaterialOptions = computed(() => [...new Map([
  ...(chosenDeliveryMaterial.value ? [chosenDeliveryMaterial.value] : []),
  ...deliveryMaterials.value,
].map(item => [item.code, item])).values()])
const recipeDialog = ref(false), recipeProduct = ref('')
const isRecipe = computed(() => activeName.value === 'catalog_recipe_lines')
const shownFields = computed(() => {
  if (isRecipe.value) return [
    { name: 'product_name', label: '商品名称', type: 'text' },
    { name: 'recipe_summary', label: '物料消耗', type: 'text' },
  ]
  const fields = (active.value?.fields || []).filter(field => !['id', 'notes', 'import_id', 'source_row'].includes(field.name))
  return activeName.value === 'catalog_delivery_options'
    ? [...fields.filter(field => field.name !== 'material_code'), ...fields.filter(field => field.name === 'material_code')]
    : fields
})
const recordTitleFields = new Set(['name', 'product_name', 'delivery_name', 'material_name', 'record_name'])
const centeredFields = new Set(['created_at', 'updated_at', 'standard_unit', 'delivery_unit', 'conversion_unit', 'unit', 'storage_condition'])
function columnAlignment(field: { name: string; type: string }) {
  if (field.type === 'decimal') return 'right'
  return field.type === 'status' || centeredFields.has(field.name) ? 'center' : 'left'
}
const sections = [
  ['catalog_products', '商品'], ['catalog_materials', '物料'], ['catalog_recipe_lines', '配方'],
  ['catalog_delivery_options', '配送'], ['catalog_delivery_suppliers', '配送供应商'], ['catalog_supplier_materials', '供应商'], ['catalog_pending_items', '待完善'],
] as const
let requestId = 0
const compact = useMediaQuery('(max-width: 760px)')
const formFields = computed(() => editor.value?.fields.filter(field => field.editable && (isPending.value || !selected.value || !editor.value?.keys.includes(field.name))) || [])
const lockedFields = computed(() => selected.value && !isPending.value && !editor.value?.generatedKey
  ? editor.value?.fields.filter(field => editor.value?.keys.includes(field.name)) || []
  : [])

async function failure(cause: unknown) {
  if (axios.isAxiosError(cause) && cause.response?.status === 403) {
    rows.value = []
    dialog.value = false
  }
  return errorMessage(cause)
}

async function load() {
  const id = ++requestId
  const name = activeName.value
  loading.value = true
  error.value = ''
  rows.value = []
  try {
    const filters = tableFilter.value ? (isPending.value ? { targetTable: tableFilter.value } : { status: tableFilter.value }) : {}
    const result = await catalogApi.list(name, page.value, appliedSearch.value, filters)
    if (id !== requestId || !canManageCatalog.value) return
    rows.value = result.data.items
    total.value = result.data.total
    const lastPage = Math.max(1, Math.ceil(total.value / CATALOG_PAGE_SIZE))
    if (rows.value.length === 0 && page.value > lastPage) {
      page.value = lastPage
      await load()
    }
  } catch (cause) {
    if (id === requestId) { total.value = 0; error.value = await failure(cause) }
  } finally {
    if (id === requestId) loading.value = false
  }
}

function switchTable(table: CatalogTable) {
  if (busy.value || table.name === activeName.value) return
  activeName.value = table.name
  tableFilter.value = ''
  page.value = 1
  total.value = 0
  search.value = ''
  appliedSearch.value = ''
  void load()
}
function find() { appliedSearch.value = search.value; page.value = 1; void load() }
async function searchDeliveryMaterials(query = '', currentCode = '') {
  const id = ++materialSearchId
  deliveryMaterialsLoading.value = true
  try {
    const result = (await catalogApi.choices('materials', query)).data
    let current = result.find(item => item.code === currentCode)
    if (currentCode && !current) current = (await catalogApi.choices('materials', currentCode)).data.find(item => item.code === currentCode)
    if (id !== materialSearchId || !dialog.value || editor.value?.name !== 'catalog_delivery_options') return
    deliveryMaterials.value = result
    if (current) chosenDeliveryMaterial.value = current
  } catch (cause) { if (id === materialSearchId) formError.value = await failure(cause) }
  finally { if (id === materialSearchId) deliveryMaterialsLoading.value = false }
}
function selectDeliveryMaterial(code: string) {
  chosenDeliveryMaterial.value = deliveryMaterialOptions.value.find(item => item.code === code) || null
}
function open(row: CatalogRow | null) {
  if (isRecipe.value) { recipeProduct.value = row?.product_code || ''; recipeDialog.value = true; return }
  selected.value = row
  formError.value = ''
  const initial: CatalogRow = isPending.value ? JSON.parse(row?.data_json || '{}') : row || {}
  initialForm.value = initial
  supplierSearchId++
  supplierRecords.value = []
  supplierSearchError.value = ''
  supplierSearchLoading.value = false
  form.value = Object.fromEntries((editor.value?.fields || []).filter(field => field.editable).map(field => [field.name, initial[field.name] ?? '']))
  if (editor.value?.name === 'catalog_products') {
    // 正式列表的 status 是计算后的展示值。草稿中的 status 可以是手工覆盖值。
    const override = isPending.value ? initial.status : initial.status_override
    form.value.status = override && statuses.value.includes(override) ? override : 'AUTO'
  }
  dialog.value = true
  materialSearchId++
  deliveryMaterials.value = []
  chosenDeliveryMaterial.value = null
  if (editor.value?.name === 'catalog_delivery_options') void searchDeliveryMaterials('', initial.material_code || '')
  if (canCopySupplier.value) void searchSupplierRecords('')
}
function credentials(row: CatalogRow) {
  return { keys: Object.fromEntries((active.value?.keys || []).map(key => [key, row[key] ?? null])), version: row.version }
}
async function save() {
  if (!active.value || busy.value) return
  for (const field of formFields.value) {
    if (field.required && !form.value[field.name]?.trim()) { formError.value = `请填写${field.label}`; return }
  }
  busy.value = true
  formError.value = ''
  try {
    const values = Object.fromEntries(formFields.value.map(field => [field.name, field.name === 'status' && form.value[field.name] === 'AUTO' ? null : form.value[field.name] || null]))
    if (isPending.value && selected.value?.id) await catalogApi.completePending(selected.value.id, { version: selected.value.version, values })
    else if (selected.value) await catalogApi.update(activeName.value, { ...credentials(selected.value), values })
    else await catalogApi.create(activeName.value, { values })
    dialog.value = false
    ElMessage.success(isPending.value ? (selected.value?.action === 'update' ? '资料已补齐并更新正式资料' : '资料已补齐并转入正式资料') : '资料已保存')
    await load()
  } catch (cause) { formError.value = await failure(cause) }
  finally { busy.value = false }
}
async function remove(row: CatalogRow) {
  if (!active.value || busy.value) return
  const label = row.product_name || row.name || row.material_name || row.delivery_name || active.value.keys.map(key => row[key]).join(' / ')
  try {
    await ElMessageBox.confirm(`确定删除“${label}”吗？删除后将影响后续要货计算；有关联配方或配送规格的资料需先处理关联记录。`, '删除资料', { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' })
  } catch { return }
  busy.value = true
  try {
    if (isRecipe.value) await catalogApi.saveRecipe(row.product_code || '', row.recipe_version || '', [])
    else await catalogApi.remove(activeName.value, credentials(row))
    ElMessage.success('资料已删除'); await load()
  }
  catch (cause) { error.value = await failure(cause) }
  finally { busy.value = false }
}
function formatted(value: string | null | undefined, type: string) {
  if (value == null) return '—'
  if (type === 'json') { try { return JSON.stringify(JSON.parse(value), null, 2) } catch { return value } }
  return value
}
watch(canManageCatalog, allowed => { if (!allowed) { requestId++; rows.value = []; dialog.value = false; recipeDialog.value = false } })
async function initialize() {
  if (!canManageCatalog.value) return
  loading.value = true
  try {
    const [tableResult, statusResult] = await Promise.all([catalogApi.tables(), catalogApi.statuses()])
    tables.value = sections.flatMap(([name, label]) => {
      const table = tableResult.data.find(item => item.name === name)
      return table ? [{ ...table, label, typeLabel: table.label }] : []
    })
    statuses.value = statusResult.data
    await load()
  }
  catch (cause) { error.value = await failure(cause); loading.value = false }
}
onMounted(initialize)
onUnmounted(() => { requestId++ })
watch(dialog, opened => { if (!opened) { materialDialog.value = false; materialSearchId++; deliveryMaterialsLoading.value = false } })
</script>

<template>
  <AppShell>
    <template v-if="canManageCatalog">
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon class="page-alert" />
      <nav class="catalog-tabs" aria-label="资料分类">
        <button v-for="table in tables" :key="table.name" :class="{ selected: activeName === table.name }" :aria-current="activeName === table.name ? 'page' : undefined" :disabled="busy" @click="switchTable(table)">{{ table.label }}</button>
      </nav>
      <section class="surface catalog-surface" :aria-label="active?.label || '货物资料'" :aria-busy="loading">
        <form class="catalog-toolbar" @submit.prevent="find">
          <ElInput v-model="search" aria-label="搜索资料" placeholder="搜索编码、名称或其他字段" clearable :maxlength="200" :disabled="busy" />
          <ElButton native-type="submit" :disabled="busy || !active" :loading="loading">搜索</ElButton>
          <ElButton :disabled="busy || loading" @click="active ? load() : initialize()">刷新</ElButton>
          <ElButton v-if="canSuggest && activeName === 'catalog_products'" :disabled="busy || loading"
            :aria-pressed="tableFilter === '未记录'" @click="applyFilter(tableFilter === '未记录' ? '' : '未记录')">
            {{ tableFilter === '未记录' ? '取消缺配方筛选' : '仅看缺配方' }}
          </ElButton>
          <ElButton v-if="canSuggest && isPending" :disabled="busy" @click="matchId = ''">匹配记录</ElButton>
          <span class="catalog-count">共 {{ total }} {{ isRecipe ? '个商品' : '条' }}</span>
          <ElButton v-if="active?.editable" type="primary" :disabled="busy || loading" @click="open(null)">{{ isRecipe ? '新增配方' : `新增${active.label}` }}</ElButton>
        </form>
        <label v-if="compact && filterColumn" class="catalog-mobile-filter">
          {{ isPending ? '资料类型' : '状态' }}
          <select :value="tableFilter" :disabled="busy || loading" @change="applyFilter(($event.target as HTMLSelectElement).value)">
            <option value="">全部</option>
            <option v-for="option in filterOptions" :key="option.value" :value="option.value">{{ option.text }}</option>
          </select>
        </label>
        <div v-if="compact" class="mobile-record-scroll catalog-records">
          <table v-if="rows.length" class="mobile-record-list catalog-record-table" role="table" :aria-label="`${active?.label ?? '货物'}资料列表`">
            <thead role="rowgroup">
              <tr role="row">
                <th v-for="field in shownFields" :key="field.name" role="columnheader" scope="col">{{ field.label }}</th>
                <th role="columnheader" scope="col">操作</th>
              </tr>
            </thead>
            <tbody role="rowgroup">
              <tr v-for="row in rows" :key="row.product_code || JSON.stringify(active?.keys.map(key => row[key]))" role="row">
                <td v-for="field in shownFields" :key="field.name" role="cell"
                  :data-mobile="recordTitleFields.has(field.name) ? 'title' : 'field'"
                  :data-label="recordTitleFields.has(field.name) ? undefined : field.label"
                  :class="{ 'catalog-wide-field': ['status', 'recipe_summary', 'specification', 'missing_labels'].includes(field.name) }">
                  <template v-if="activeName === 'catalog_products' && field.name === 'status'">
                    {{ statusLabel(row.status ?? '') || '—' }}
                    <ElButton v-if="canSuggest && row.status === '未记录' && row.code" class="suggest-link" link type="primary"
                      @click="suggestionCode = row.code">AI 补配方</ElButton>
                    <details v-if="Number(row.recipe_line_count) > 0" class="catalog-recipe-details">
                      <summary>{{ row.recipe_line_count }} 条配方明细</summary>
                      <div class="catalog-recipe-lines">{{ row.recipe_summary?.replaceAll('；', '\n') }}</div>
                    </details>
                  </template>
                  <span v-else-if="field.name === 'unit_price'">{{ row.unit_price == null ? '—' : `${formatUnitPrice(row.unit_price)} 元/${row.standard_unit || '标准单位'}` }}</span>
                  <span v-else-if="field.name === 'recipe_summary'" class="catalog-recipe-lines">{{ row.recipe_summary?.replaceAll('；', '\n') || '—' }}</span>
                  <template v-else>{{ ['created_at', 'updated_at'].includes(field.name) ? displayDate(row[field.name]) : row[field.name] ?? '—' }}</template>
                </td>
                <td v-if="active" role="cell" data-mobile="actions">
                  <ElButton v-if="canSuggest && isPending && row.target_table === 'catalog_delivery_options' && row.id"
                    link type="primary" :disabled="busy" @click="matchId = row.id">AI 匹配</ElButton>
                  <ElButton link type="primary" :disabled="busy" @click="open(row)">{{ isPending ? '补充资料' : active.editable ? '编辑' : '查看' }}</ElButton>
                  <ElButton v-if="active.editable" link type="danger" :disabled="busy" @click="remove(row)">删除</ElButton>
                </td>
              </tr>
            </tbody>
          </table>
          <p v-else class="catalog-record-empty" role="status">{{ loading ? '正在加载资料…' : '暂无符合条件的资料' }}</p>
        </div>
        <ElTable v-else :key="activeName" :data="rows" stripe border :empty-text="loading ? '正在加载资料…' : '暂无符合条件的资料'" max-height="580" class="catalog-table" @filter-change="filterRows">
          <ElTableColumn v-for="field in shownFields" :key="field.name" :prop="field.name" :label="field.label" :align="columnAlignment(field)" :column-key="field.name" :filters="field.name === filterColumn ? filterOptions : undefined" :filter-multiple="false" :filtered-value="field.name === filterColumn && tableFilter ? [tableFilter] : []" :min-width="field.name === 'recipe_summary' ? 500 : field.type === 'json' || ['specification', 'message'].includes(field.name) ? 260 : 150" :show-overflow-tooltip="field.name !== 'recipe_summary'">
            <template #default="scope">
              <template v-if="activeName === 'catalog_products' && field.name === 'status'">
                {{ statusLabel(scope.row.status) }}
                <ElButton v-if="canSuggest && scope.row.status === '未记录'" link type="primary"
                  @click="suggestionCode = scope.row.code">AI 补配方</ElButton>
                <ElTooltip v-if="Number(scope.row.recipe_line_count) > 0" placement="top" :trigger="['hover', 'focus']">
                  <template #content><div class="recipe-hover">{{ scope.row.recipe_summary?.replaceAll('；', '\n') }}</div></template>
                  <span class="recipe-count" tabindex="0" :aria-label="`${scope.row.recipe_line_count} 条配方明细`">{{ scope.row.recipe_line_count }}</span>
                </ElTooltip>
              </template>
              <span v-else-if="field.name === 'unit_price'" :title="`系统自动更新 · 元/${scope.row.standard_unit || '标准单位'}`">{{ scope.row.unit_price == null ? '-' : formatUnitPrice(scope.row.unit_price) }}</span>
              <span v-else :class="{ 'recipe-summary': field.name === 'recipe_summary' }">{{ ['created_at', 'updated_at'].includes(field.name) ? displayDate(scope.row[field.name]) : scope.row[field.name] ?? '—' }}</span>
            </template>
          </ElTableColumn>
          <ElTableColumn v-if="active" label="操作" align="right" fixed="right" :width="isPending && canSuggest ? 180 : active.editable ? 156 : 80">
            <template #default="scope">
              <ElButton v-if="canSuggest && isPending && scope.row.target_table === 'catalog_delivery_options'"
                link type="primary" :disabled="busy" @click="matchId = scope.row.id">AI 匹配</ElButton>
              <ElButton link type="primary" :disabled="busy" @click="open(scope.row)">{{ isPending ? '补充资料' : active.editable ? '编辑' : '查看' }}</ElButton>
              <ElButton v-if="active.editable" link type="danger" :disabled="busy" @click="remove(scope.row)">删除</ElButton>
            </template>
          </ElTableColumn>
        </ElTable>
        <div class="catalog-pagination"><ElPagination v-model:current-page="page" :page-size="CATALOG_PAGE_SIZE" :total="total" layout="prev, pager, next" :pager-count="5" :disabled="loading || busy" @current-change="load" /></div>
      </section>
      <ElDialog v-model="dialog" :title="isPending ? `补充${editor?.label || ''}资料` : `${active?.editable ? (selected ? '编辑' : '新增') : '查看'}${active?.label || ''}`" width="640px" class="catalog-dialog responsive-dialog management-dialog" :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy">
        <template v-if="editor?.editable">
          <ElAlert v-if="isPending && selected?.source_label" :title="selected.source_label" :description="pendingDeliverySupplier ? '请补齐供应商、联系电话和保存条件。正式资料中已填写的内容会保留。' : selected.source_type === 'demand_supplier' ? '以下为要货明细生成的供应商候选资料，请核对物料和供应商名称，补充联系电话及保存条件后保存。' : '以下为盘点原始数据生成的候选资料，请核对名称和标准单位后确认。'" type="info" :closable="false" show-icon class="page-alert" />
          <ElAlert v-if="formError" :title="formError" type="error" :closable="false" show-icon class="page-alert" />
          <ElForm label-position="top" @submit.prevent="save">
            <ElFormItem v-if="dialog && canCopySupplier" label="从供应商资料带入" for="supplier-contact-search">
              <ElSelect id="supplier-contact-search" :model-value="''" aria-label="从供应商资料带入" filterable remote
                :remote-method="searchSupplierRecords" :loading="supplierSearchLoading" :disabled="busy"
                placeholder="搜索供应商、电话、物料名称或 ID" style="width:100%" @change="copySupplierContact">
                <ElOption v-for="record in supplierRecords" :key="record.manyibao_material_id!" :value="record.manyibao_material_id!" :label="supplierRecordLabel(record)" />
                <template #empty>
                  <p class="supplier-search-empty">{{ supplierSearchLoading ? '正在查找…' : '暂无可带入的记录' }}</p>
                </template>
              </ElSelect>
              <div v-if="supplierSearchError" role="alert" class="el-form-item__error">{{ supplierSearchError }}</div>
            </ElFormItem>
            <ElFormItem v-for="field in lockedFields" :key="field.name" :label="field.label" :required="field.required" :for="`catalog-${field.name}`">
              <ElInput :id="`catalog-${field.name}`" :model-value="selected?.[field.name] ?? ''" :aria-label="field.label" disabled />
            </ElFormItem>
            <ElFormItem v-for="field in formFields" :key="field.name" :label="field.label" :required="field.required || (pendingDeliverySupplier && supplierFields.includes(field.name))" :for="`catalog-${field.name}`">
              <template v-if="editor?.name === 'catalog_delivery_options' && field.name === 'material_code'">
                <ElSelect :id="`catalog-${field.name}`" v-model="form[field.name]" aria-label="物料编码" filterable remote :remote-method="query => searchDeliveryMaterials(query)" :loading="deliveryMaterialsLoading" :disabled="busy" placeholder="输入物料名称或编码搜索" style="width:100%" @change="selectDeliveryMaterial">
                  <ElOption v-for="material in deliveryMaterialOptions" :key="material.code" :label="`${material.name}（${material.code}）`" :value="material.code" />
                </ElSelect>
                <div class="material-help">找不到对应物料？<ElButton link type="primary" :disabled="busy" @click="openNewMaterial">新增物料</ElButton></div>
              </template>
              <ElSelect v-else-if="unitFields.includes(field.name)" :id="`catalog-${field.name}`" v-model="form[field.name]" :aria-label="field.label" filterable allow-create default-first-option clearable :reserve-keyword="false" :disabled="busy" placeholder="选择或输入单位" style="width:100%">
                <ElOption v-for="unit in unitOptions(field.name)" :key="unit" :label="unit" :value="unit" />
              </ElSelect>
              <ElSelect v-else-if="(editor?.name === 'catalog_supplier_materials' || editor?.name === 'catalog_delivery_suppliers') && field.name === 'storage_condition'" :id="`catalog-${field.name}`" v-model="form[field.name]" aria-label="保存条件" :disabled="busy || preserveSupplierField(field.name)" placeholder="请选择保存条件" style="width:100%">
                <ElOption label="常温" value="常温" />
                <ElOption label="冷冻" value="冷冻" />
                <ElOption v-if="editor?.name === 'catalog_delivery_suppliers'" label="冷藏" value="冷藏" />
              </ElSelect>
              <ElSelect v-else-if="field.type === 'status'" :id="`catalog-${field.name}`" v-model="form[field.name]" aria-label="状态" :disabled="busy" style="width:100%">
                <ElOption :label="`自动：${Number(selected?.recipe_line_count) > 0 ? '已记录' : '未记录'}`" value="AUTO" />
                <ElOption v-for="status in statuses" :key="status" :label="statusLabel(status)" :value="status" />
              </ElSelect>
              <ElInput v-else :id="`catalog-${field.name}`" v-model="form[field.name]" :aria-label="field.label" :disabled="busy || preserveSupplierField(field.name) || (isPending && !!editor?.keys.includes(field.name))" :maxlength="4000" :type="field.name === 'specification' ? 'textarea' : 'text'" :rows="3" :inputmode="field.type === 'decimal' ? 'decimal' : 'text'" />
            </ElFormItem>
          </ElForm>
        </template>
        <dl v-else class="catalog-details"><template v-for="field in shownFields" :key="field.name"><dt>{{ field.label }}</dt><dd><pre>{{ formatted(selected?.[field.name], field.type) }}</pre></dd></template></dl>
        <template #footer><ElButton :disabled="busy" @click="dialog = false">{{ editor?.editable ? '取消' : '关闭' }}</ElButton><ElButton v-if="editor?.editable" type="primary" :loading="busy" @click="save">{{ isPending ? (selected?.action === 'update' ? '补齐并更新正式资料' : '补齐并转入正式资料') : '保存' }}</ElButton></template>
      </ElDialog>
      <ElDialog v-model="materialDialog" title="新增物料并选入配送" width="520px" class="catalog-dialog responsive-dialog management-dialog" append-to-body :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy">
        <ElAlert v-if="materialError" :title="materialError" type="error" :closable="false" show-icon class="page-alert" />
        <ElForm label-position="top" @submit.prevent="createDeliveryMaterial">
          <ElFormItem label="物料编码" required for="new-material-code"><ElInput id="new-material-code" v-model="newMaterial.code" aria-label="新物料编码" :disabled="busy" :maxlength="4000" /></ElFormItem>
          <ElFormItem label="物料名称" required for="new-material-name"><ElInput id="new-material-name" v-model="newMaterial.name" aria-label="新物料名称" :disabled="busy" :maxlength="4000" /></ElFormItem>
          <ElFormItem label="标准单位" required for="new-material-unit">
            <ElSelect id="new-material-unit" v-model="newMaterial.standard_unit" aria-label="新物料标准单位" filterable allow-create default-first-option :reserve-keyword="false" :disabled="busy" placeholder="选择或输入标准单位" style="width:100%">
              <ElOption v-for="unit in commonUnits" :key="unit" :label="unit" :value="unit" />
            </ElSelect>
          </ElFormItem>
        </ElForm>
        <template #footer><ElButton :disabled="busy" @click="materialDialog = false">取消</ElButton><ElButton type="primary" :loading="busy" @click="createDeliveryMaterial">新增并选入</ElButton></template>
      </ElDialog>
      <MaterialMatches v-if="matchId !== null && canSuggest" :key="matchId" :id="matchId"
        @close="matchId = null" @saved="matchId = null; ElMessage.success('已确认物料并新增配送规格'); load()" />
      <RecipeSuggestions v-if="suggestionCode && canSuggest" :key="suggestionCode" :code="suggestionCode"
        @close="suggestionCode = ''" @saved="suggestionCode = ''; ElMessage.success('配方已保存'); load()" />
      <CatalogRecipeEditor v-model="recipeDialog" :product-code="recipeProduct" @saved="ElMessage.success('配方已保存'); load()" />
    </template>
  </AppShell>
</template>

<style scoped>
.catalog-tabs { display: flex; gap: 6px; overflow-x: auto; padding: 16px 0; }
.catalog-tabs button { border: 1px solid #dce5de; border-radius: 9px; background: #fff; color: #526b60; padding: 11px 17px; font: inherit; white-space: nowrap; cursor: pointer; }
.catalog-tabs button.selected { color: #fff; background: #25675a; border-color: #25675a; }
.catalog-surface { padding: 24px; min-width: 0; }
.catalog-toolbar { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin-bottom: 18px; }
.catalog-toolbar > .el-input { width: min(330px,100%); }
.catalog-count { color: #75827b; font-size: 13px; margin-right: auto; }
.catalog-pagination { display: flex; justify-content: flex-end; padding-top: 20px; }
.catalog-details { margin: 0; }
.catalog-details dt { font-weight: 600; margin: 18px 0 6px; }
.catalog-details dd { margin: 0; }
.catalog-details pre { white-space: pre-wrap; overflow-wrap: anywhere; background: #f5f6f2; padding: 12px; border-radius: 6px; font: inherit; }
.material-help { width:100%; color:#75827b; font-size:12px; margin-top:6px; }
.supplier-search-empty { margin: 0; padding: 10px 12px; color: #75827b; font-size: 13px; }
.recipe-count { display:inline-block; margin-left:8px; padding:1px 9px; border-radius:12px; color:#25675a; background:#e8f2ed; cursor:help; font-weight:600; }
.recipe-summary { white-space:normal; line-height:1.8; }
.recipe-hover { max-width:480px; white-space:pre-wrap; line-height:1.8; }
@media (max-width: 760px) {
  .catalog-tabs { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); overflow: visible; }
  .catalog-tabs button { min-height: 44px; padding: 6px 4px; font-size: 14px; white-space: normal; }
  .catalog-surface { padding: 14px; }
  .suggest-link { min-height: 44px; margin-left: 6px; }
  .catalog-toolbar { gap: 8px; margin-bottom: 12px; }
  .catalog-toolbar > .el-input { width: 100%; }
  .catalog-toolbar .el-button { min-height: 44px; margin-left: 0; }
  .catalog-toolbar :deep(.el-input__wrapper) { min-height: 44px; }
  .catalog-toolbar :deep(.el-input__inner) { font-size: 16px; }
  .catalog-mobile-filter { display: grid; gap: 6px; margin-bottom: 14px; color: #596f63; font-size: 13px; }
  .catalog-mobile-filter select { min-height: 44px; width: 100%; padding: 6px 10px; border: 1px solid #dce5de; border-radius: 7px; background: white; color: #203c37; font: inherit; font-size: 16px; }
  .catalog-records { border: 1px solid #e4ebe5; border-radius: 8px; }
  .catalog-record-table { width: 100%; border-collapse: collapse; font-size: 14px; }
  .catalog-record-table tbody > tr { padding: 12px; }
  .catalog-record-table tbody > tr:first-child { border-top: 0; }
  .catalog-wide-field { grid-column: 1 / -1; }
  .catalog-recipe-details summary { min-height: 44px; padding: 12px 0; color: #25675a; cursor: pointer; }
  .catalog-recipe-lines { white-space: pre-line; line-height: 1.6; }
  .catalog-record-empty { padding: 16px; text-align: center; color: #596f63; }
  .catalog-pagination { overflow-x: auto; justify-content: safe center; padding-top: 12px; }
}
</style>
<style>
.catalog-dialog { max-width: calc(100vw - 28px); }
</style>
