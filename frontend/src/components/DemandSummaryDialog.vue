<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { demandApi } from '../api/demand'
import { errorMessage } from '../api/errors'
import { ElAlert, ElButton, ElDialog } from 'element-plus'
import type { DemandSummary } from '../types/demand'
import { exportDemandExcel, exportDemandPdf } from '../utils/demand-export'
import { formatAmount, formatUnitPrice } from '../utils/demand-price'
const props = defineProps<{ accountId?: number; open: boolean; title: string; summary: DemandSummary | null; loading: boolean; error: string }>()
const emit = defineEmits<{ close: []; retry: [] }>()
const tab = ref<'goods' | 'sources'>('goods'), search = ref('')
const reporting = ref(false), reported = ref(false), reportError = ref(''), reportMessage = ref('')
const exporting = ref<'excel' | 'pdf' | null>(null), exportError = ref('')
async function exportSummary(format: 'excel' | 'pdf') {
  if (!props.summary || exporting.value) return
  // 捕获完整数据，搜索和切换页签不会改变本次导出的内容。
  const summary = JSON.parse(JSON.stringify(props.summary)) as DemandSummary
  exporting.value = format; exportError.value = ''
  try { await (format === 'excel' ? exportDemandExcel(summary) : exportDemandPdf(summary)) }
  catch { exportError.value = '导出失败，请重试。' }
  finally { exporting.value = null }
}
let reportController = new AbortController(), reportGeneration = 0
const unmatchedCount = computed(() => new Set(props.summary?.goods.filter(row => row.mapping.status === '配送编码未匹配' || row.mapping.status.startsWith('配送单位不一致：')).map(row => `${row.code}\u0000${row.unit}`)).size)
function resetReport() {
  reportController.abort(); reportGeneration++
  reporting.value = false; reported.value = false; reportError.value = ''; reportMessage.value = ''
}
async function reportUnmatched() {
  if (!props.accountId || !props.summary || reporting.value || reported.value || !unmatchedCount.value) return
  reportController.abort(); reportController = new AbortController()
  const generation = ++reportGeneration
  const ids = props.summary.sources.map(source => source.info.id)
  reporting.value = true; reportError.value = ''; reportMessage.value = ''
  try {
    const { data } = await demandApi.reportUnmatched(props.accountId, ids, reportController.signal)
    if (generation !== reportGeneration) return
    reported.value = true
    reportMessage.value = `已上报 ${data.reportedCount} 项，${data.existingCount} 项已存在，无需重复上报。请由管理人员在货物资料的待完善页补充资料后新增对应单位的配送规格。`
  } catch (cause) {
    if (generation === reportGeneration) reportError.value = errorMessage(cause)
  } finally { if (generation === reportGeneration) reporting.value = false }
}
watch(() => [props.open, props.accountId, props.summary], resetReport)
onBeforeUnmount(resetReport)
const matching = (values: string[]) => values.join(' ').toLocaleLowerCase().includes(search.value.trim().toLocaleLowerCase())
const goods = computed(() => props.summary?.goods.filter(row => matching([row.code, row.name, row.mapping.materialCode, row.mapping.materialName])) || [])
const lines = computed(() => props.summary?.sources.flatMap(source => source.lines.map(line => ({ source, line })))
  .filter(({ source, line }) => matching([source.info.upBillNo, source.info.billNo, line.code, line.name])) || [])
const correctionLabel = (value: string) => value.split('；').map(part => part.replace(/^按包装规格还原[：:]\s*/, '')).join('；')
const number = (value: string | null) => value === null ? '待核对' : value.replace(/(\.\d*?[1-9])0+$|\.0+$/, '$1')
watch(() => props.open, open => { if (open) { tab.value = 'goods'; search.value = '' } })
</script>

<template>
  <ElDialog class="demand-summary-dialog" :model-value="open" :title="title" :show-close="false" width="min(1260px, 96vw)" top="6vh" :close-on-click-modal="false" destroy-on-close @update:model-value="value => { if (!value) emit('close') }">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <p v-if="loading" class="summary-loading" role="status">正在读取货单并汇总货物…</p>
    <template v-if="summary && !loading">
      <div class="summary-report">
        <div class="summary-actions">
        <ElButton :loading="exporting === 'excel'" :disabled="exporting !== null" @click="exportSummary('excel')">导出 Excel</ElButton>
        <ElButton :loading="exporting === 'pdf'" :disabled="exporting !== null" @click="exportSummary('pdf')">导出 PDF</ElButton>
        <ElButton type="primary" plain :loading="reporting" :disabled="!accountId || !unmatchedCount || reported" @click="reportUnmatched">{{ reported ? '已上报待完善物品' : `上报待完善物品（${unmatchedCount}）` }}</ElButton>
        </div>
        <ElAlert v-if="exportError" :title="exportError" type="error" :closable="false" show-icon />
        <ElAlert v-if="reportMessage" :title="reportMessage" type="success" :closable="false" show-icon />
        <ElAlert v-if="reportError" :title="reportError" type="error" :closable="false" show-icon />
      </div>
      <div class="summary-toolbar">
        <div role="tablist" aria-label="货物汇总类型">
          <button role="tab" :aria-selected="tab === 'goods'" :class="{ active: tab === 'goods' }" @click="tab = 'goods'">货物汇总</button>
          <button role="tab" :aria-selected="tab === 'sources'" :class="{ active: tab === 'sources' }" @click="tab = 'sources'">明细</button>
        </div>
        <input v-model="search" type="search" aria-label="搜索汇总货物" placeholder="搜索物料编码、名称或单号" />
      </div>
      <div class="summary-scroll">
        <table v-if="tab === 'goods'" class="summary-table" aria-label="货物汇总">
          <thead><tr><th>配送编码</th><th class="textual">货物名称</th><th class="textual">规格</th><th class="numeric">配送数量</th><th>配送单位</th><th class="numeric">数量</th><th class="numeric">单价</th><th class="numeric">金额（元）</th></tr></thead>
          <tbody><tr v-for="row in goods" :key="row.code + ':' + row.unit"><td>{{ row.code }}</td><td class="textual">{{ row.name }}</td><td class="textual">{{ row.specification || '—' }}</td><td class="numeric">{{ number(row.quantity) }}</td><td>{{ row.unit || '—' }}</td><td class="numeric">{{ row.mapping.quantity === null ? '-' : `${number(row.mapping.quantity)} ${row.mapping.standardUnit}` }}<small v-if="row.mapping.correction" class="quantity-correction">{{ correctionLabel(row.mapping.correction) }}</small></td><td class="numeric">{{ row.unitPrice == null ? '-' : `${formatUnitPrice(row.unitPrice)} 元/${row.mapping.standardUnit}` }}<small v-if="row.priceVaries && row.unitPrice != null">加权均价</small></td><td class="numeric">{{ row.amount == null ? '-' : formatAmount(row.amount) }}</td></tr></tbody>
        </table>
        <table v-else class="summary-table" aria-label="货物来源明细">
          <thead><tr><th class="textual">货单 / 配送单</th><th>配送日期</th><th>货物编码</th><th class="textual">货物名称</th><th class="numeric">配送数量</th><th>单位</th><th class="numeric">原始配送单价（元）</th><th class="numeric">金额（元）</th></tr></thead>
          <tbody><tr v-for="{ source, line } in lines" :key="source.info.id + ':' + line.id"><td class="textual">{{ source.info.upBillNo || source.info.billNo }}<small>{{ source.info.billNo }}</small></td><td>{{ source.info.deliverDate }}</td><td>{{ line.code }}</td><td class="textual">{{ line.name }}</td><td class="numeric">{{ number(line.quantity) }}</td><td>{{ line.unit }}</td><td class="numeric">{{ line.price === null ? '-' : number(line.price) }}</td><td class="numeric">{{ line.amount === null ? '-' : formatAmount(line.amount) }}</td></tr></tbody>
        </table>
        <p v-if="(tab === 'goods' && !goods.length) || (tab === 'sources' && !lines.length)" class="summary-empty">暂无对应货物。</p>
      </div>
    </template>
    <template #footer><ElButton v-if="error" type="primary" :loading="loading" @click="emit('retry')">重新汇总</ElButton><ElButton @click="emit('close')">关闭</ElButton></template>
  </ElDialog>
</template>

<style scoped>
.summary-report { display:flex; flex-direction:column; gap:12px; margin-bottom:14px; }
.summary-actions { display:flex; justify-content:flex-end; align-items:center; flex-wrap:wrap; gap:10px; }
.summary-actions .el-button + .el-button { margin-left:0; }
.summary-toolbar { display:flex; justify-content:space-between; align-items:center; gap:14px; flex-wrap:wrap; margin-bottom:14px; }
.summary-toolbar button { border:0; background:transparent; color:#6b7f72; padding:10px 12px; font:inherit; cursor:pointer; border-bottom:2px solid transparent; }
.summary-toolbar button.active { color:#25675a; border-color:#25675a; font-weight:600; }
.summary-toolbar input { padding:9px 12px; border:1px solid #cad9cf; border-radius:6px; font:inherit; width:260px; max-width:100%; }
.summary-scroll { overflow:auto; max-height:60vh; border:1px solid #e2e9e4; border-radius:7px; }
.summary-table { border-collapse:collapse; width:100%; min-width:1100px; font-size:13px; }
.summary-table th { position:sticky; top:0; z-index:1; background:#f0f5f1; color:#597363; text-align:center; font-weight:500; white-space:nowrap; }
.summary-table th,.summary-table td { padding:12px 14px; border-bottom:1px solid #e5ece7; vertical-align:middle; text-align:center; }
.summary-table .quantity-correction { white-space:normal; color:#477863; }
.summary-table .textual { text-align:left; }
.summary-table .numeric { text-align:right; white-space:nowrap; font-variant-numeric:tabular-nums; }
.summary-table small { display:block; color:#87978d; margin-top:5px; }
.summary-table th:last-child,.summary-table td:last-child { min-width:130px; }
.summary-loading,.summary-empty { text-align:center; padding:36px; color:#718177; }
@media(max-width:760px) { .summary-toolbar input { width:100%; } }
</style>

<style>
.demand-summary-dialog .el-dialog__header { display:none; }
</style>
