<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog } from 'element-plus'
import RecordAnalysis from './RecordAnalysis.vue'
import type { ScrapSavedRecord, ScrapSummary } from '../types/scrap'
import { formatAmount, formatUnitPrice } from '../utils/demand-price'
import { scrapPricedTotal, scrapQuantity, scrapStatus } from '../utils/scrap'
import { useAuthStore } from '../stores/auth'
import { viewUnitPricePermission } from '../utils/roles'

const auth = useAuthStore()
const showPrices = computed(() => auth.can(viewUnitPricePermission))
const props = defineProps<{ record?: ScrapSavedRecord; accountId?: number | null; open: boolean; title: string; summary: ScrapSummary | null; loading: boolean; error: string }>()
const emit = defineEmits<{ close: []; retry: [] }>()
const tab = ref<'goods' | 'sources'>('goods'), search = ref('')
watch(() => auth.showDebugInfo, enabled => {
  if (!enabled && tab.value === 'sources') tab.value = 'goods'
})
const matching = (values: string[]) => values.join(' ').toLocaleLowerCase().includes(search.value.trim().toLocaleLowerCase())
const goods = computed(() => props.summary?.goods.filter(row => matching([row.materialId, row.code, row.name])) || [])
const lines = computed(() => props.summary?.sources.flatMap(source => source.lines.map(line => ({ source, line })))
  .filter(({ source, line }) => matching([source.info.billNo, line.materialId, line.code, line.name])) || [])
const pricedTotal = computed(() => scrapPricedTotal(props.summary?.sources.flatMap(source => source.lines) || []))
watch(() => props.open, open => { if (open) { tab.value = 'goods'; search.value = '' } })
</script>

<template>
  <ElDialog class="store-report-dialog responsive-dialog" :model-value="open" :title="title" width="min(1260px, 96vw)" top="6vh" :close-on-click-modal="false" destroy-on-close @update:model-value="value => { if (!value) emit('close') }">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <p v-if="loading" role="status">正在读取报废明细并汇总…</p>
    <template v-if="summary && !loading">
      <div class="summary-toolbar">
        <div role="tablist" aria-label="报废汇总类型">
          <ElButton role="tab" :aria-selected="tab === 'goods'" :type="tab === 'goods' ? 'primary' : 'default'" @click="tab = 'goods'">品类汇总</ElButton>
          <ElButton v-if="auth.showDebugInfo" role="tab" :aria-selected="tab === 'sources'" :type="tab === 'sources' ? 'primary' : 'default'" @click="tab = 'sources'">报废明细</ElButton>
        </div>
        <RecordAnalysis v-if="open && record && accountId" kind="scrap" :account-id="accountId"
          :record="{ id: String(record.id), name: record.name, version: record.version }" />
        <input v-model="search" type="search" aria-label="搜索报废物料" placeholder="搜索品类编号、编码、名称或单号" />
      </div>
      <div class="summary-scroll mobile-record-scroll">
        <table role="table" v-if="tab === 'goods'" class="data-table scrap-goods-table mobile-record-list" aria-label="报废品类汇总">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader">品类编号</th>
              <th role="columnheader">物料编码</th>
              <th role="columnheader">物料名称</th>
              <th role="columnheader">单位</th>
              <th role="columnheader">报废数量</th>
              <th role="columnheader" v-if="showPrices">报废金额（元）</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="row in goods" :key="row.materialId + ':' + row.unit">
              <td role="cell" data-mobile="field" data-label="品类编号">{{ row.materialId }}</td>
              <td role="cell" data-mobile="field" data-label="物料编码">{{ row.code || '—' }}</td>
              <td role="cell" data-mobile="title">{{ row.name || '未匹配品类' }}</td>
              <td role="cell" data-mobile="field" data-label="单位">{{ row.unit || '未标注' }}</td>
              <td role="cell" data-mobile="field" data-label="报废数量">{{ scrapQuantity(row.quantity) }}</td>
              <td role="cell" data-mobile="field" data-label="报废金额（元）" v-if="showPrices">{{ row.amount === null ? '-' : formatAmount(row.amount) }}</td>
            </tr>
          </tbody>
        </table>
        <table role="table" v-else-if="auth.showDebugInfo" class="data-table scrap-lines-table mobile-record-list" aria-label="报废来源明细">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader">报废单号</th>
              <th role="columnheader">日期</th>
              <th role="columnheader">状态</th>
              <th role="columnheader">物料编码</th>
              <th role="columnheader">物料名称</th>
              <th role="columnheader">单位</th>
              <th role="columnheader">数量</th>
              <th role="columnheader" v-if="showPrices">单价（元）</th>
              <th role="columnheader" v-if="showPrices">金额（元）</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="{ source, line } in lines" :key="source.info.id + ':' + line.id">
              <td role="cell" data-mobile="field" data-label="报废单号">{{ source.info.billNo }}</td>
              <td role="cell" data-mobile="field" data-label="日期">{{ source.info.billDate }}</td>
              <td role="cell" data-mobile="field" data-label="状态">{{ scrapStatus(source.info.status) }}</td>
              <td role="cell" data-mobile="field" data-label="物料编码">{{ line.code || '—' }}</td>
              <td role="cell" data-mobile="title">{{ line.name || line.materialId }}</td>
              <td role="cell" data-mobile="field" data-label="单位">{{ line.unit || '未标注' }}</td>
              <td role="cell" data-mobile="field" data-label="数量">{{ scrapQuantity(line.quantity) }}</td>
              <td role="cell" data-mobile="field" data-label="单价（元）" v-if="showPrices">{{ line.price === null ? '-' : formatUnitPrice(line.price) }}</td>
              <td role="cell" data-mobile="field" data-label="金额（元）" v-if="showPrices">{{ line.amount === null ? '-' : formatAmount(line.amount) }}</td>
            </tr>
          </tbody>
        </table>
        <p v-if="tab === 'goods' ? !goods.length : !lines.length">没有符合搜索条件的物料。</p>
      </div>
    </template>
    <template #footer>
      <div class="summary-footer">
        <output v-if="showPrices && summary && !loading && !error" class="priced-total" aria-label="报废金额合计">
          合计（元）：<strong>{{ pricedTotal === null ? '-' : formatAmount(pricedTotal) }}</strong>
        </output>
        <div class="summary-actions">
          <ElButton v-if="error" type="primary" :loading="loading" @click="emit('retry')">重试获取</ElButton>
          <ElButton @click="emit('close')">关闭</ElButton>
        </div>
      </div>
    </template>
  </ElDialog>
</template>

<style scoped>
.summary-toolbar { display:flex; flex-wrap:wrap; justify-content:space-between; gap:16px; margin:12px 0 20px; }
.summary-toolbar input { width:min(280px, 100%); border:1px solid #cbd9cf; border-radius:7px; padding:10px 12px; font:inherit; }
.summary-scroll { overflow:auto; max-height:58vh; }
.summary-footer { display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:12px; text-align:left; }
.priced-total { color:#526761; }
.priced-total strong { color:#22685b; font-size:20px; font-variant-numeric:tabular-nums; }
.summary-actions { margin-left:auto; }
table { min-width:850px; width:100%; border-collapse:collapse; }
th, td { padding:14px; border-bottom:1px solid #e7ede8; text-align:left; white-space:nowrap; }
th { background:#f5f8f5; color:#617469; position:sticky; top:0; }
.scrap-goods-table :is(th, td):nth-child(4),
.scrap-lines-table :is(th, td):is(:nth-child(2), :nth-child(3), :nth-child(6)) { text-align:center; }
.scrap-goods-table :is(th, td):nth-child(n+5),
.scrap-lines-table :is(th, td):nth-child(n+7) { text-align:right; font-variant-numeric:tabular-nums; }
</style>
