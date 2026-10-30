<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog, ElDropdown, ElDropdownMenu, ElDropdownItem } from 'element-plus'
import type { SalesReport } from '../api/sales'
import { exportSalesExcel, exportSalesPdf } from '../utils/sales-export'
const props = defineProps<{ open: boolean; report: SalesReport | null; loading: boolean; error: string }>()
const emit = defineEmits<{ close: []; retry: [] }>()
const tab = ref('materials'), search = ref(''), categoryView = ref('materials')
const categories = computed(() => props.report?.usage.categories || [])
const tabs = computed(() => [{ id: 'materials', name: '原材料耗用' }, { id: 'details', name: '耗用明细' },
  ...categories.value.map((category, index) => ({ id: `category-${index}`, name: category.label })),
  { id: 'issues', name: '无配方 / 待完善' }, { id: 'rows', name: '原始数据' }])
const selectedCategory = computed(() => tab.value.startsWith('category-') ? categories.value[Number(tab.value.slice(9))] : undefined)
const visibleTab = computed(() => selectedCategory.value ? categoryView.value : tab.value)
watch(tab, () => { categoryView.value = selectedCategory.value && !selectedCategory.value.materials.length ? 'rows' : 'materials'; search.value = '' })
const categoryIssues = computed(() => {
  const codes = new Set(selectedCategory.value?.rows.map(row => row.code) || [])
  return props.report?.usage.issues.filter(row => codes.has(row.code)) || []
})
const matches = (values: string[]) => values.join(' ').toLocaleLowerCase().includes(search.value.trim().toLocaleLowerCase())
const materials = computed(() => (selectedCategory.value?.materials || props.report?.usage.materials)?.filter(row => matches([row.code, row.name])) || [])
const details = computed(() => (selectedCategory.value?.details || props.report?.usage.details)?.filter(row => matches([row.productCode, row.productName, row.materialCode, row.materialName])) || [])
const rows = computed(() => (selectedCategory.value?.rows || props.report?.rows)?.filter(row => matches([row.code, row.name])) || [])
const issues = computed(() => props.report?.usage.issues.filter(row => matches([row.code, row.name, row.reason])) || [])
watch(() => props.open, value => { if (value) { tab.value = 'materials'; search.value = '' } })
const exporting = ref(false), exportError = ref('')
watch(() => props.open, value => { if (value) exportError.value = '' })
async function exportFile(format: 'excel' | 'pdf') {
  if (!props.report || exporting.value) return
  // 始终导出本次完整报表，搜索、页签及随后打开的其他记录不改变导出内容。
  const snapshot = JSON.parse(JSON.stringify(props.report)) as SalesReport
  exporting.value = true; exportError.value = ''
  try { await (format === 'excel' ? exportSalesExcel(snapshot) : exportSalesPdf(snapshot)) }
  catch { exportError.value = '下载失败，请重试。' }
  finally { exporting.value = false }
}
</script>
<template>
  <ElDialog class="sales-summary-dialog" :model-value="open" title="销售与原材料耗用" width="min(1260px, 96vw)" top="6vh" :close-on-click-modal="false" destroy-on-close @update:model-value="value => { if (!value) emit('close') }">
    <template #header="{ titleId, titleClass }">
      <div class="summary-header"><h2 :id="titleId" :class="titleClass">销售与原材料耗用</h2><ElDropdown v-if="report && !loading" trigger="click" :disabled="exporting" @command="exportFile">
      <ElButton :loading="exporting" :disabled="exporting" aria-label="下载">下载 <span aria-hidden="true">▾</span></ElButton>
      <template #dropdown><ElDropdownMenu><ElDropdownItem command="excel">Excel（.xlsx）</ElDropdownItem><ElDropdownItem command="pdf">PDF（.pdf）</ElDropdownItem></ElDropdownMenu></template>
    </ElDropdown></div>
    </template>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <ElAlert v-if="exportError" :title="exportError" type="error" :closable="false" show-icon />
    <p v-if="loading" role="status">正在读取销售记录并计算原材料耗用…</p>
    <template v-if="report && !loading">
      <p class="description">{{ report.record.startDate }} 至 {{ report.record.endDate }} · {{ report.rows.length }} 条销售明细</p>
      <p class="description">原材料耗用按当前数据库配方计算；原始销售数据保持获取时的内容。</p>
      <ElAlert v-if="report.usage.issues.length" :title="`${report.usage.issues.length} 条销售明细未参与耗用计算，请查看无配方 / 待完善。`" type="warning" :closable="false" show-icon />
      <div class="summary-toolbar">
        <div role="tablist" aria-label="销售明细类型"><button v-for="item in tabs" :key="item.id" role="tab" :aria-selected="tab === item.id" :class="{ active: tab === item.id }" @click="tab = item.id">{{ item.name }}</button></div>
        <input v-model="search" type="search" aria-label="搜索销售与原材料" placeholder="搜索编码、菜品或原材料" />
      </div>
      <div v-if="selectedCategory" class="category-toolbar">
        <strong>{{ selectedCategory.label }} · {{ selectedCategory.rows.length }} 条销售明细</strong>
        <div role="tablist" :aria-label="`${selectedCategory.label}分类视图`">
          <button v-for="item in [{ id: 'materials', name: '分类耗用' }, { id: 'details', name: '分类耗用明细' }, { id: 'rows', name: '分类销售' }]" :key="item.id" role="tab" :aria-selected="categoryView === item.id" :class="{ active: categoryView === item.id }" @click="categoryView = item.id">{{ item.name }}</button>
        </div>
      </div>
      <ElAlert v-if="selectedCategory && categoryIssues.length" class="category-warning" :title="`此分类有 ${categoryIssues.length} 条销售明细缺少完整配方：销量已保留，暂无法计算其原材料耗用。请在无配方 / 待完善中查看原因。`" type="warning" :closable="false" show-icon />
      <p v-if="tab === 'materials' || tab === 'details'" class="description">包含所有有完整配方商品的耗用；各标签分类可分别查看，不重复累加。</p>
      <div class="summary-scroll">
        <table v-if="visibleTab === 'materials'" class="summary-table" aria-label="原材料耗用">
          <thead><tr><th>物料编码</th><th>原材料名称</th><th>单位</th><th class="numeric">耗用数量</th></tr></thead>
          <tbody><tr v-for="(row, index) in materials" :key="index"><td>{{ row.code }}</td><td>{{ row.name }}</td><td>{{ row.unit }}</td><td class="numeric">{{ row.quantity }}</td></tr></tbody>
        </table>
        <table v-else-if="visibleTab === 'details'" class="summary-table details-table" aria-label="耗用明细">
          <thead><tr><th>菜品编码</th><th>菜品名称</th><th class="numeric">销量</th><th>物料编码</th><th>原材料名称</th><th class="numeric">单份用量</th><th>单位</th><th class="numeric">耗用数量</th></tr></thead>
          <tbody><tr v-for="(row, index) in details" :key="index"><td>{{ row.productCode }}</td><td>{{ row.productName }}</td><td class="numeric">{{ row.salesQuantity }}</td><td>{{ row.materialCode }}</td><td>{{ row.materialName }}</td><td class="numeric">{{ row.recipeQuantity }}</td><td>{{ row.unit }}</td><td class="numeric">{{ row.quantity }}</td></tr></tbody>
        </table>
        <table v-else-if="visibleTab === 'rows'" class="summary-table" aria-label="原始销售数据">
          <thead><tr><th>菜品编码</th><th>菜品名称</th><th class="numeric">销量</th></tr></thead>
          <tbody><tr v-for="(row, index) in rows" :key="index"><td>{{ row.code }}</td><td>{{ row.name }}</td><td class="numeric">{{ row.quantity }}</td></tr></tbody>
        </table>
        <table v-else-if="tab === 'issues'" class="summary-table" aria-label="未参与耗用的销售">
          <thead><tr><th>菜品编码</th><th>菜品名称</th><th class="numeric">销量</th><th>原因</th></tr></thead>
          <tbody><tr v-for="(row, index) in issues" :key="index"><td>{{ row.code }}</td><td>{{ row.name }}</td><td class="numeric">{{ row.quantity }}</td><td>{{ row.reason }}</td></tr></tbody>
        </table>
        <p v-if="!(visibleTab === 'materials' ? materials.length : visibleTab === 'details' ? details.length : visibleTab === 'rows' ? rows.length : issues.length)" class="summary-empty">{{ !report.rows.length ? '所选日期范围内暂无销售数据。' : '暂无对应记录。' }}</p>
      </div>
    </template>
    <template #footer><ElButton v-if="error" :loading="loading" @click="emit('retry')">重试读取</ElButton><ElButton @click="emit('close')">关闭</ElButton></template>
  </ElDialog>
</template>
<style scoped>
.summary-header { display:flex; justify-content:space-between; align-items:center; gap:12px; padding-right:28px; }
.summary-header h2 { margin:0; }
.category-warning { margin-bottom:14px; }
.category-toolbar { display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:12px; margin-bottom:14px; color:#25675a; }
.category-toolbar button { border:1px solid #cad9cf; background:white; padding:8px 12px; font:inherit; cursor:pointer; }
.category-toolbar button.active { background:#edf5ef; font-weight:600; }
.summary-toolbar { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:14px; margin:18px 0 14px; }
.summary-toolbar [role='tablist'] { display:flex; flex-wrap:wrap; }
.summary-toolbar button { border:0; background:transparent; color:#6b7f72; padding:10px 12px; font:inherit; cursor:pointer; border-bottom:2px solid transparent; }
.summary-toolbar button.active { color:#25675a; border-color:#25675a; font-weight:600; }
.summary-toolbar input { padding:9px 12px; border:1px solid #cad9cf; border-radius:6px; font:inherit; width:260px; max-width:100%; }
.summary-scroll { overflow:auto; max-height:58vh; border:1px solid #e2e9e4; border-radius:7px; }
.summary-table { width:100%; min-width:540px; border-collapse:collapse; font-size:13px; }
.details-table { min-width:1050px; }
.summary-table th, .summary-table td { padding:12px 14px; text-align:left; border-bottom:1px solid #e5ece7; }
.summary-table th { position:sticky; top:0; background:#f0f5f1; color:#597363; font-weight:500; white-space:nowrap; }
.summary-table .numeric { text-align:right; font-variant-numeric:tabular-nums; }
.summary-empty { padding:36px; text-align:center; color:#718177; }

@media(max-width:760px) { .summary-toolbar input { width:100%; } }
</style>
