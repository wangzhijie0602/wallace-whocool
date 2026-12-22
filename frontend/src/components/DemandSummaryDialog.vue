<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog, ElPagination } from 'element-plus'
import RecordAnalysis from './RecordAnalysis.vue'
import type { DemandLedger, DemandSavedRecord, DemandSummary } from '../types/demand'
import DemandLedgerPanel from './DemandLedgerPanel.vue'
import { demandReportPageSize } from '../utils/demand'
import { exportDemandExcel, exportDemandPdf } from '../utils/demand-export'
import { formatUnitPrice } from '../utils/demand-price'
import { useAuthStore } from '../stores/auth'
import { viewUnitPricePermission } from '../utils/roles'

const auth = useAuthStore()
const showPrices = computed(() => auth.can(viewUnitPricePermission))
const props = defineProps<{ record?: DemandSavedRecord; accountId?: number; open: boolean; title: string; summary: DemandSummary | null; savedLedger?: DemandLedger | null; ledgerReceipt?: string; fromHistory?: boolean; loading: boolean; error: string }>()
const emit = defineEmits<{ close: []; retry: [] }>()
const tab = ref<'goods' | 'sources' | 'ledger'>('goods'), search = ref('')
watch(() => auth.showDebugInfo, enabled => {
  if (!enabled && tab.value === 'sources') tab.value = 'goods'
})
const ledgerVisited = ref(false)
const ledgerDownloadTarget = ref<HTMLElement | null>(null)
const page = ref(1)
const tableScroll = ref<HTMLElement | null>(null)
const pageStart = computed(() => (page.value - 1) * demandReportPageSize)
const pageEnd = computed(() => pageStart.value + demandReportPageSize)
function showLedger() {
  ledgerVisited.value = true
  tab.value = 'ledger'
}
const exporting = ref<'excel' | 'pdf' | null>(null), exportError = ref('')
async function exportSummary(format: 'excel' | 'pdf') {
  if (!props.summary || exporting.value) return
  // 捕获完整数据，搜索和切换页签不会改变本次导出的内容。
  const summary = JSON.parse(JSON.stringify(props.summary)) as DemandSummary
  exporting.value = format; exportError.value = ''
  try { await (format === 'excel' ? exportDemandExcel(summary, showPrices.value) : exportDemandPdf(summary, showPrices.value)) }
  catch { exportError.value = '导出失败，请重试。' }
  finally { exporting.value = null }
}
const matching = (values: string[]) => values.join(' ').toLocaleLowerCase().includes(search.value.trim().toLocaleLowerCase())
const goods = computed(() => props.summary?.goods.filter(row => matching([row.code, row.name, row.mapping.materialCode, row.mapping.materialName])) || [])
const lines = computed(() => props.summary?.sources.flatMap(source => source.lines.map(line => ({ source, line })))
  .filter(({ source, line }) => matching([source.info.upBillNo, source.info.billNo, line.deliveryBillNo || '', line.code, line.name])) || [])
const rowCount = computed(() => tab.value === 'goods' ? goods.value.length : lines.value.length)
const correctionLabel = (value: string) => value.split('；').map(part => part.replace(/^按包装规格还原[：:]\s*/, '')).join('；')
const number = (value: string | null) => value === null ? '待核对' : value.replace(/(\.\d*?[1-9])0+$|\.0+$/, '$1')
watch([tab, search], () => { page.value = 1 })
watch([page, tab, search], () => {
  if (tableScroll.value) tableScroll.value.scrollTop = 0
})
watch(() => props.open, () => {
  page.value = 1
  tab.value = 'goods'
  search.value = ''
  ledgerVisited.value = false
})
</script>

<template>
  <ElDialog class="demand-summary-dialog store-report-dialog responsive-dialog"
    :class="{ 'demand-history-summary': fromHistory, 'demand-summary-ready': summary && !loading }"
    :model-value="open" :title="title" :show-close="false" width="min(1260px, 96vw)" top="6vh" :close-on-click-modal="false" destroy-on-close @update:model-value="value => { if (!value) emit('close') }">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <p v-if="loading" class="summary-loading" role="status">{{ fromHistory ? '正在读取要货记录…' : '正在读取货单并汇总货物…' }}</p>
    <template v-if="summary && !loading">
      <div class="summary-toolbar">
        <div role="tablist" aria-label="货物汇总类型">
          <button id="demand-goods-tab" type="button" role="tab" aria-controls="demand-goods-panel"
            :aria-selected="tab === 'goods'" :class="{ active: tab === 'goods' }" @click="tab = 'goods'">货物汇总</button>
          <button v-if="accountId" id="demand-ledger-tab" type="button" role="tab" aria-controls="demand-ledger-panel"
            :aria-selected="tab === 'ledger'" :class="{ active: tab === 'ledger' }" @click="showLedger">台账</button>
          <button v-if="auth.showDebugInfo" id="demand-sources-tab" type="button" role="tab" aria-controls="demand-sources-panel"
            :aria-selected="tab === 'sources'" :class="{ active: tab === 'sources' }" @click="tab = 'sources'">明细</button>
        </div>
      </div>
      <div v-if="tab !== 'ledger'" class="summary-report">
        <div class="summary-controls">
          <input v-model="search" type="search" aria-label="搜索汇总货物" placeholder="搜索物料编码、名称或单号" />
          <div class="summary-actions">
            <RecordAnalysis v-if="open && accountId && record" kind="demand" :account-id="accountId"
              :record="{ id: String(record.id), version: record.version, name: record.name }" />
            <ElButton :loading="exporting === 'excel'" :disabled="exporting !== null" @click="exportSummary('excel')">导出 Excel</ElButton>
            <ElButton :loading="exporting === 'pdf'" :disabled="exporting !== null" @click="exportSummary('pdf')">导出 PDF</ElButton>
          </div>
        </div>
        <ElAlert v-if="exportError" :title="exportError" type="error" :closable="false" show-icon />
      </div>
      <div v-if="tab !== 'ledger'" :id="tab === 'goods' ? 'demand-goods-panel' : 'demand-sources-panel'"
        ref="tableScroll" class="summary-scroll mobile-record-scroll" role="tabpanel" :aria-labelledby="tab === 'goods' ? 'demand-goods-tab' : 'demand-sources-tab'">
        <table role="table" v-if="tab === 'goods'" class="summary-table summary-goods-table mobile-record-list" aria-label="货物汇总">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader" class="textual">配送编码</th>
              <th role="columnheader" class="textual">货物名称</th>
              <th role="columnheader" class="textual">规格</th>
              <th role="columnheader" class="numeric">配送数量</th>
              <th role="columnheader">配送单位</th>
              <th role="columnheader" class="numeric">数量</th>
              <th role="columnheader" v-if="showPrices" class="numeric">单价</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="row in goods.slice(pageStart, pageEnd)" :key="row.code + ':' + row.unit">
              <td role="cell" data-mobile="field" data-label="配送编码" class="textual">{{ row.code }}</td>
              <td role="cell" data-mobile="title" class="textual">{{ row.name }}</td>
              <td role="cell" data-mobile="field" data-label="规格" class="textual">{{ row.specification || '—' }}</td>
              <td role="cell" data-mobile="field" data-label="配送数量" class="numeric">{{ number(row.quantity) }}</td>
              <td role="cell" data-mobile="field" data-label="配送单位">{{ row.unit || '—' }}</td>
              <td role="cell" data-mobile="field" data-label="数量" class="numeric">{{ row.mapping.quantity === null ? '-' : `${number(row.mapping.quantity)} ${row.mapping.standardUnit}` }}<small v-if="row.mapping.correction" class="quantity-correction">{{ correctionLabel(row.mapping.correction) }}</small></td>
              <td role="cell" data-mobile="field" data-label="单价" v-if="showPrices" class="numeric">{{ row.unitPrice == null ? '-' : `${formatUnitPrice(row.unitPrice)} 元/${row.mapping.standardUnit}` }}<small v-if="row.priceVaries && row.unitPrice != null">加权均价</small></td>
            </tr>
          </tbody>
        </table>
        <table role="table" v-else-if="auth.showDebugInfo" class="summary-table mobile-record-list" aria-label="货物来源明细">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader" class="textual">货单 / 配送单</th>
              <th role="columnheader">配送日期</th>
              <th role="columnheader" class="textual">货物编码</th>
              <th role="columnheader" class="textual">货物名称</th>
              <th role="columnheader" class="numeric">配送数量</th>
              <th role="columnheader">单位</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="{ source, line } in lines.slice(pageStart, pageEnd)" :key="source.info.id + ':' + line.id">
              <td role="cell" data-mobile="field" data-label="货单 / 配送单" class="textual">{{ source.info.upBillNo || source.info.billNo }}<small>{{ line.deliveryBillNo || source.info.billNo }}</small></td>
              <td role="cell" data-mobile="field" data-label="配送日期">{{ source.info.deliverDate }}</td>
              <td role="cell" data-mobile="field" data-label="货物编码" class="textual">{{ line.code }}</td>
              <td role="cell" data-mobile="title" class="textual">{{ line.name }}</td>
              <td role="cell" data-mobile="field" data-label="配送数量" class="numeric">{{ number(line.quantity) }}</td>
              <td role="cell" data-mobile="field" data-label="单位">{{ line.unit }}</td>
            </tr>
          </tbody>
        </table>
        <p v-if="!rowCount" class="summary-empty">暂无对应货物。</p>
      </div>
      <ElPagination v-if="tab !== 'ledger' && rowCount" v-model:current-page="page" class="summary-pagination"
        :total="rowCount" :page-size="demandReportPageSize" layout="pager" size="small" aria-label="货物页码" />
      <DemandLedgerPanel v-if="open && ledgerVisited && accountId" v-show="tab === 'ledger'"
        id="demand-ledger-panel" role="tabpanel" aria-labelledby="demand-ledger-tab"
        :account-id="accountId" :deliveries="summary.sources.map(source => source.info)" :saved-ledger="savedLedger"
        :visible="tab === 'ledger'" :saved-receipt="ledgerReceipt"
        :download-target="ledgerDownloadTarget" />
    </template>
    <template #footer>
      <div class="summary-footer-actions">
        <ElButton v-if="error" type="primary" :loading="loading" @click="emit('retry')">{{ fromHistory ? '重新读取' : '重新汇总' }}</ElButton>
        <div v-show="tab === 'ledger'" ref="ledgerDownloadTarget"></div>
        <ElButton @click="emit('close')">关闭</ElButton>
      </div>
    </template>
  </ElDialog>
</template>

<style scoped>
.summary-report { display:flex; flex-direction:column; gap:12px; margin-bottom:14px; }
.summary-controls { display:flex; align-items:center; flex-wrap:wrap; gap:12px; }
.summary-actions { display:flex; justify-content:flex-end; align-items:center; flex-wrap:wrap; gap:10px; margin-left:auto; }
.summary-actions .el-button + .el-button { margin-left:0; }
.summary-footer-actions { display:flex; justify-content:flex-end; align-items:center; gap:10px; }
.summary-toolbar { margin-bottom:14px; }
.summary-toolbar button { border:0; background:transparent; color:#6b7f72; padding:10px 12px; font:inherit; cursor:pointer; border-bottom:2px solid transparent; }
.summary-toolbar button.active { color:#25675a; border-color:#25675a; font-weight:600; }
.summary-controls input { padding:9px 12px; border:1px solid #cad9cf; border-radius:6px; font:inherit; width:260px; max-width:100%; }
.summary-pagination { margin-top:12px; }
.summary-scroll { overflow:auto; max-height:60vh; border:1px solid #e2e9e4; border-radius:7px; }
.summary-table { border-collapse:collapse; width:100%; min-width:760px; font-size:13px; }
.summary-goods-table { min-width:1100px; }
.summary-table th { position:sticky; top:0; z-index:1; background:#f0f5f1; color:#597363; text-align:center; font-weight:500; white-space:nowrap; }
.summary-table th,.summary-table td { padding:12px 14px; border-bottom:1px solid #e5ece7; vertical-align:middle; text-align:center; }
.summary-table .quantity-correction { white-space:normal; color:#477863; }
.summary-table .textual { text-align:left; }
.summary-table .numeric { text-align:right; white-space:nowrap; font-variant-numeric:tabular-nums; }
.summary-table small { display:block; color:#87978d; margin-top:5px; }
.summary-goods-table th:last-child,.summary-goods-table td:last-child { min-width:130px; }
.summary-loading,.summary-empty { text-align:center; padding:36px; color:#718177; }
</style>

<style>
.demand-summary-dialog:not(.demand-history-summary) .el-dialog__header { display:none; }
.demand-history-summary .el-dialog__title { overflow-wrap:anywhere; }
</style>
