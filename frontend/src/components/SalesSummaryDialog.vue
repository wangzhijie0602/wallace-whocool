<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog } from 'element-plus'
import type { SalesReport } from '../api/sales'
const props = defineProps<{ open: boolean; report: SalesReport | null; loading: boolean; error: string }>()
const emit = defineEmits<{ close: []; retry: [] }>()
const tab = ref('materials'), search = ref('')
const tabs = [{ id: 'materials', name: '原材料耗用' }, { id: 'details', name: '耗用明细' }, { id: 'rows', name: '原始数据' }, { id: 'issues', name: '待完善 / 特殊分类' }, { id: 'json', name: '原始 JSON' }]
const matches = (values: string[]) => values.join(' ').toLocaleLowerCase().includes(search.value.trim().toLocaleLowerCase())
const materials = computed(() => props.report?.usage.materials.filter(row => matches([row.code, row.name])) || [])
const details = computed(() => props.report?.usage.details.filter(row => matches([row.productCode, row.productName, row.materialCode, row.materialName])) || [])
const rows = computed(() => props.report?.rows.filter(row => matches([row.code, row.name])) || [])
const issues = computed(() => props.report?.usage.issues.filter(row => matches([row.code, row.name, row.reason])) || [])
watch(() => props.open, value => { if (value) { tab.value = 'materials'; search.value = '' } })
function downloadJson() {
  if (!props.report) return
  const url = URL.createObjectURL(new Blob([props.report.rawResponseJson], { type: 'application/json;charset=utf-8' }))
  const link = document.createElement('a'); link.href = url
  link.download = `销售_${props.report.record.startDate}_${props.report.record.endDate}_${props.report.record.id}.json`
  link.click(); setTimeout(() => URL.revokeObjectURL(url), 1000)
}
</script>
<template>
  <ElDialog class="sales-summary-dialog" :model-value="open" title="销售与原材料耗用" width="min(1260px, 96vw)" top="6vh" :close-on-click-modal="false" destroy-on-close @update:model-value="value => { if (!value) emit('close') }">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <p v-if="loading" role="status">正在读取销售记录并计算原材料耗用…</p>
    <template v-if="report && !loading">
      <p class="description">{{ report.record.startDate }} 至 {{ report.record.endDate }} · {{ report.rows.length }} 条销售明细</p>
      <p class="description">原材料耗用按当前数据库配方计算；原始销售数据保持获取时的内容。</p>
      <ElAlert v-if="report.usage.issues.length" :title="`${report.usage.issues.length} 条销售明细未参与耗用计算，请查看待完善 / 特殊分类。`" type="warning" :closable="false" show-icon />
      <div class="summary-toolbar">
        <div role="tablist" aria-label="销售明细类型"><button v-for="item in tabs" :key="item.id" role="tab" :aria-selected="tab === item.id" :class="{ active: tab === item.id }" @click="tab = item.id">{{ item.name }}</button></div>
        <input v-if="tab !== 'json'" v-model="search" type="search" aria-label="搜索销售与原材料" placeholder="搜索编码、菜品或原材料" />
      </div>
      <div class="summary-scroll">
        <table v-if="tab === 'materials'" class="summary-table" aria-label="原材料耗用">
          <thead><tr><th>物料编码</th><th>原材料名称</th><th>单位</th><th class="numeric">耗用数量</th></tr></thead>
          <tbody><tr v-for="(row, index) in materials" :key="index"><td>{{ row.code }}</td><td>{{ row.name }}</td><td>{{ row.unit }}</td><td class="numeric">{{ row.quantity }}</td></tr></tbody>
        </table>
        <table v-else-if="tab === 'details'" class="summary-table details-table" aria-label="耗用明细">
          <thead><tr><th>菜品编码</th><th>菜品名称</th><th class="numeric">销量</th><th>物料编码</th><th>原材料名称</th><th class="numeric">单份用量</th><th>单位</th><th class="numeric">耗用数量</th></tr></thead>
          <tbody><tr v-for="(row, index) in details" :key="index"><td>{{ row.productCode }}</td><td>{{ row.productName }}</td><td class="numeric">{{ row.salesQuantity }}</td><td>{{ row.materialCode }}</td><td>{{ row.materialName }}</td><td class="numeric">{{ row.recipeQuantity }}</td><td>{{ row.unit }}</td><td class="numeric">{{ row.quantity }}</td></tr></tbody>
        </table>
        <table v-else-if="tab === 'rows'" class="summary-table" aria-label="原始销售数据">
          <thead><tr><th>菜品编码</th><th>菜品名称</th><th class="numeric">销量</th></tr></thead>
          <tbody><tr v-for="(row, index) in rows" :key="index"><td>{{ row.code }}</td><td>{{ row.name }}</td><td class="numeric">{{ row.quantity }}</td></tr></tbody>
        </table>
        <table v-else-if="tab === 'issues'" class="summary-table" aria-label="未参与耗用的销售">
          <thead><tr><th>菜品编码</th><th>菜品名称</th><th class="numeric">销量</th><th>原因</th></tr></thead>
          <tbody><tr v-for="(row, index) in issues" :key="index"><td>{{ row.code }}</td><td>{{ row.name }}</td><td class="numeric">{{ row.quantity }}</td><td>{{ row.reason }}</td></tr></tbody>
        </table>
        <pre v-else class="original-json" aria-label="原始销售JSON">{{ report.rawResponseJson }}</pre>
        <p v-if="tab !== 'json' && !(tab === 'materials' ? materials.length : tab === 'details' ? details.length : tab === 'rows' ? rows.length : issues.length)" class="summary-empty">{{ !report.rows.length ? '所选日期范围内暂无销售数据。' : '暂无对应记录。' }}</p>
      </div>
    </template>
    <template #footer><ElButton v-if="error" :loading="loading" @click="emit('retry')">重试读取</ElButton><ElButton v-if="report" @click="downloadJson">下载原始 JSON</ElButton><ElButton @click="emit('close')">关闭</ElButton></template>
  </ElDialog>
</template>
<style scoped>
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
.original-json { padding:16px; white-space:pre-wrap; overflow-wrap:anywhere; font-size:12px; }
@media(max-width:760px) { .summary-toolbar input { width:100%; } }
</style>
