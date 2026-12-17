<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog } from 'element-plus'
import RecordAnalysis from './RecordAnalysis.vue'
import SavedRecordName from './SavedRecordName.vue'
import { salesApi, type SalesRecord, type SalesReport } from '../api/sales'
import { useAuthStore } from '../stores/auth'
import { exportSalesExcel, exportSalesPdf } from '../utils/sales-export'
const props = defineProps<{ open: boolean; accountId?: number; report: SalesReport | null; loading: boolean; error: string }>()
const emit = defineEmits<{ close: []; retry: []; renamed: [record: SalesRecord] }>()
const auth = useAuthStore()
function renameRecord(id: string, version: number, name: string) {
  return salesApi.rename(props.accountId!, id, version, name)
}
const tab = ref('materials'), search = ref('')
const categories = computed(() => props.report?.usage.categories || [])
const tabs = computed(() => [{ id: 'materials', name: '原材料耗用' }, { id: 'details', name: '耗用明细' },
  ...categories.value.map((category, index) => ({ id: `category-${index}`, name: category.label })),
  { id: 'issues', name: '无配方 / 待完善' },
  ...(auth.showDebugInfo ? [{ id: 'rows', name: '原始数据' }] : [])])
const selectedCategory = computed(() => tab.value.startsWith('category-') ? categories.value[Number(tab.value.slice(9))] : undefined)
const visibleTab = computed(() => selectedCategory.value ? 'rows' : tab.value)
watch(() => auth.showDebugInfo, enabled => {
  if (!enabled && tab.value === 'rows') tab.value = 'materials'
})
watch(tab, () => { search.value = '' })
const matches = (values: string[]) => values.join(' ').toLocaleLowerCase().includes(search.value.trim().toLocaleLowerCase())
const materials = computed(() => props.report?.usage.materials?.filter(row => matches([row.code, row.name])) || [])
const details = computed(() => props.report?.usage.details?.filter(row => matches([row.productCode, row.productName, row.materialCode, row.materialName])) || [])
const rows = computed(() => (selectedCategory.value?.rows || props.report?.rows)?.filter(row => matches([row.code, row.name])) || [])
const issues = computed(() => props.report?.usage.issues.filter(row => matches([row.code, row.name, row.reason])) || [])
watch(() => props.open, value => { if (value) { tab.value = 'materials'; search.value = '' } })
const exporting = ref<'excel' | 'pdf' | null>(null), exportError = ref('')
watch(() => props.open, value => { if (value) exportError.value = '' })
async function exportFile(format: 'excel' | 'pdf') {
  if (!props.report || exporting.value) return
  // 始终导出本次完整报表，搜索、页签及随后打开的其他记录不改变导出内容。
  const snapshot = JSON.parse(JSON.stringify(props.report)) as SalesReport
  exporting.value = format; exportError.value = ''
  try { await (format === 'excel' ? exportSalesExcel(snapshot) : exportSalesPdf(snapshot)) }
  catch { exportError.value = '下载失败，请重试。' }
  finally { exporting.value = null }
}
</script>
<template>
  <ElDialog class="sales-summary-dialog store-report-dialog responsive-dialog" :model-value="open" title="销售与原材料耗用" width="min(1260px, 96vw)" top="6vh" :close-on-click-modal="false" :show-close="false" destroy-on-close @update:model-value="value => { if (!value) emit('close') }">
    <template #header>
      <div class="summary-header">
        <div v-if="report && !loading" class="description sales-summary-name">
          <SavedRecordName v-if="accountId" :key="`${accountId}-${report.record.id}`" :record="report.record" :rename="renameRecord" @renamed="value => emit('renamed', value)" />
          <span v-else>{{ report.record.name }}</span>
        </div>
        <div v-if="report && !loading" class="summary-downloads">
          <RecordAnalysis v-if="open && accountId" kind="sales" :account-id="accountId" :record="report.record" />
          <ElButton :loading="exporting === 'excel'" :disabled="exporting !== null" @click="exportFile('excel')">导出 Excel</ElButton>
          <ElButton :loading="exporting === 'pdf'" :disabled="exporting !== null" @click="exportFile('pdf')">导出 PDF</ElButton>
        </div></div>
    </template>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <ElAlert v-if="exportError" :title="exportError" type="error" :closable="false" show-icon />
    <p v-if="loading" role="status">正在读取销售记录并计算原材料耗用…</p>
    <template v-if="report && !loading">
      <ElAlert v-if="report.usage.issues.length" :title="`${report.usage.issues.length} 条销售明细未参与耗用计算，请查看无配方 / 待完善。`" type="warning" :closable="false" show-icon />
      <div class="summary-toolbar">
        <div role="tablist" aria-label="销售明细类型"><button v-for="item in tabs" :key="item.id" role="tab" :aria-selected="tab === item.id" :class="{ active: tab === item.id }" @click="tab = item.id">{{ item.name }}</button></div>
        <input v-model="search" type="search" aria-label="搜索销售与原材料" placeholder="搜索编码、菜品或原材料" />
      </div>
      <div class="summary-scroll mobile-record-scroll">
        <table role="table" v-if="visibleTab === 'materials'" class="summary-table mobile-record-list" aria-label="原材料耗用">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader">物料编码</th>
              <th role="columnheader">原材料名称</th>
              <th role="columnheader" class="unit-column">单位</th>
              <th role="columnheader" class="numeric">耗用数量</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="(row, index) in materials" :key="index">
              <td role="cell" data-mobile="field" data-label="物料编码">{{ row.code }}</td>
              <td role="cell" data-mobile="title">{{ row.name }}</td>
              <td role="cell" data-mobile="field" data-label="单位" class="unit-column">{{ row.unit }}</td>
              <td role="cell" data-mobile="field" data-label="耗用数量" class="numeric">{{ row.quantity }}</td>
            </tr>
          </tbody>
        </table>
        <table role="table" v-else-if="visibleTab === 'details'" class="summary-table details-table mobile-record-list" aria-label="耗用明细">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader">菜品编码</th>
              <th role="columnheader">菜品名称</th>
              <th role="columnheader" class="numeric">销量</th>
              <th role="columnheader">物料编码</th>
              <th role="columnheader">原材料名称</th>
              <th role="columnheader" class="numeric">单份用量</th>
              <th role="columnheader" class="unit-column">单位</th>
              <th role="columnheader" class="numeric">耗用数量</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="(row, index) in details" :key="index">
              <td role="cell" data-mobile="field" data-label="菜品编码">{{ row.productCode }}</td>
              <td role="cell" data-mobile="title">{{ row.productName }}</td>
              <td role="cell" data-mobile="field" data-label="销量" class="numeric">{{ row.salesQuantity }}</td>
              <td role="cell" data-mobile="field" data-label="物料编码">{{ row.materialCode }}</td>
              <td role="cell" data-mobile="field" data-label="原材料名称">{{ row.materialName }}</td>
              <td role="cell" data-mobile="field" data-label="单份用量" class="numeric">{{ row.recipeQuantity }}</td>
              <td role="cell" data-mobile="field" data-label="单位" class="unit-column">{{ row.unit }}</td>
              <td role="cell" data-mobile="field" data-label="耗用数量" class="numeric">{{ row.quantity }}</td>
            </tr>
          </tbody>
        </table>
        <table role="table" v-else-if="visibleTab === 'rows' && (selectedCategory || auth.showDebugInfo)" class="summary-table mobile-record-list" :aria-label="selectedCategory?.label ?? '原始销售数据'">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader">菜品编码</th>
              <th role="columnheader">菜品名称</th>
              <th role="columnheader" class="numeric">销量</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="(row, index) in rows" :key="index">
              <td role="cell" data-mobile="field" data-label="菜品编码">{{ row.code }}</td>
              <td role="cell" data-mobile="title">{{ row.name }}</td>
              <td role="cell" data-mobile="field" data-label="销量" class="numeric">{{ row.quantity }}</td>
            </tr>
          </tbody>
        </table>
        <table role="table" v-else-if="tab === 'issues'" class="summary-table mobile-record-list" aria-label="未参与耗用的销售">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader">菜品编码</th>
              <th role="columnheader">菜品名称</th>
              <th role="columnheader" class="numeric">销量</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="(row, index) in issues" :key="index">
              <td role="cell" data-mobile="field" data-label="菜品编码">{{ row.code }}</td>
              <td role="cell" data-mobile="title">{{ row.name }}</td>
              <td role="cell" data-mobile="field" data-label="销量" class="numeric">{{ row.quantity }}</td>
            </tr>
          </tbody>
        </table>
        <p v-if="!(visibleTab === 'materials' ? materials.length : visibleTab === 'details' ? details.length : visibleTab === 'rows' ? rows.length : issues.length)" class="summary-empty">{{ !report.rows.length ? '所选日期范围内暂无销售数据。' : '暂无对应记录。' }}</p>
      </div>
    </template>
    <template #footer><ElButton v-if="error" :loading="loading" @click="emit('retry')">重试读取</ElButton><ElButton @click="emit('close')">关闭</ElButton></template>
  </ElDialog>
</template>
<style scoped>
.sales-summary-name { min-width: 0; overflow-wrap: anywhere; }
.summary-header { display:flex; justify-content:space-between; align-items:center; gap:12px; }
.summary-header .description { margin:0; font-size:14px; }
.summary-downloads { display:flex; gap:8px; margin-left:auto; max-width:100%; flex-wrap:wrap; }
.summary-downloads :deep(.el-button + .el-button) { margin-left:0; }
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
.summary-table .unit-column { text-align:center; }
.summary-table .numeric { text-align:right; font-variant-numeric:tabular-nums; }
.summary-empty { padding:36px; text-align:center; color:#718177; }

@media(max-width:760px) { .summary-header { flex-wrap:wrap; } .summary-downloads :deep(.el-button) { min-height:44px; } .summary-toolbar input { width:100%; } }
</style>
