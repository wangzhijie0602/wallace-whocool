<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import { ElAlert, ElButton, ElDrawer, ElPagination } from 'element-plus'
import type { ManyibaoAccount } from '../api/manyibao'
import type { InventoryLedger } from '../types/inventory'
import type { DemandDelivery } from '../types/demand'
import type { ScrapBill } from '../types/scrap'
import { demandApi } from '../api/demand'
import { salesApi, type SalesRecord, type SalesReport } from '../api/sales'
import { scrapApi } from '../api/scrap'
import { useNextPageScroll } from '../composables/useNextPageScroll'
import { errorMessage } from '../api/errors'
import { groupDemand, selectedDemandGroups, type DemandGroup } from '../utils/demand'
import { scrapStatus } from '../utils/scrap'
import { prepareInventoryImport, type ImportSource, type InventoryImportKind, type InventoryImportPayload } from '../utils/inventory-import'
import SimpleOrderQuery from './SimpleOrderQuery.vue'
import OrderDatePicker, { type OrderDateFilter } from './CalendarDatePicker.vue'
import { fetchOrderIds, matchesOrderPage, orderMonthRange, resolveOrderDateRange, OrderPageError, type OrderDateRange as DateRange } from '../utils/order-date-query'

const props = defineProps<{
  kind: InventoryImportKind
  account: ManyibaoAccount
  ledger: InventoryLedger
  inputs: Record<string, Record<string, string>>
}>()
const emit = defineEmits<{ close: []; apply: [value: InventoryImportPayload] }>()
const purchase = computed(() => props.kind === 'purchase')
const scrap = computed(() => props.kind === 'scrap')
const sales = computed(() => props.kind === 'sales')
const reviewResults = computed(() => purchase.value || sales.value)
const advancedMode = ref(false)
const simpleOrders = computed(() => !sales.value && !advancedMode.value)
const listing = computed(() => !sales.value && advancedMode.value)
const targetLabel = computed(() => ({ purchase: '进货', sales: '销售', scrap: '报废' })[props.kind])
const column = computed(() => ({ purchase: 'C', sales: 'E', scrap: 'I' } as const)[props.kind])
const title = computed(() => `导入${targetLabel.value}信息`)
const changedMessage = computed(() => `${purchase.value ? '货单' : '报废单'}列表发生变化或分页不完整，请刷新后重新选择。`)
const rows = ref<(DemandDelivery | ScrapBill)[]>([]), total = ref(0), loadedPage = ref(0), pendingPage = ref(0)
const loading = ref(false), listError = ref(''), needsRefresh = ref(false)
const selected = ref(new Set<string>())
const MAX_DELIVERY_DAYS = 90
const DEMAND_PAGE_SIZE = 30
const orderDate = ref<OrderDateFilter>(orderMonthRange(props.ledger.period) ? props.ledger.period : null)
const advancedDate = ref<OrderDateFilter>(null)
let selectionAnchor: string | null = null
const retained = ref<DemandGroup[]>([])
const retainedBills = ref<ScrapBill[]>([])
const calculating = ref(false), calculationError = ref(''), sources = ref<ImportSource[] | null>(null)
const warnings = ref<string[]>([]), resultDescription = ref('')
const resultTab = ref<'issues' | 'preview'>('issues')
const sourceIssues = ref<{ code: string; name: string; unit: string; reason: string }[]>([])
const content = ref<HTMLElement | null>(null)
const ordersScroll = ref<HTMLElement | null>(null)
const salesRecords = ref<SalesRecord[]>([]), salesRecordTotal = ref(0), salesRecordPage = ref(1)
const salesRecordsLoading = ref(false), salesRecordsError = ref('')
const salesDate = ref<OrderDateFilter>(orderMonthRange(props.ledger.period))
const dates = computed(() => resolveOrderDateRange(salesDate.value))
let alive = true, listGeneration = 0, calculationGeneration = 0
let listController = new AbortController(), calculationController = new AbortController()
const context = [props.account.id, props.ledger.id, props.kind] as const
const current = () => alive && props.account.id === context[0] && props.ledger.id === context[1] && props.kind === context[2]
const groups = computed(() => groupDemand(rows.value.filter((row): row is DemandDelivery => 'upBillNo' in row)))
function compareBills(a: ScrapBill, b: ScrapBill) {
  return b.billDate.localeCompare(a.billDate) || b.id.localeCompare(a.id)
}
const bills = computed(() => rows.value.filter((row): row is ScrapBill => 'billDate' in row)
  .sort(compareBills))
const visible = computed(() => {
  const filter = advancedDate.value
  if (!filter) return groups.value
  if (typeof filter === 'string') return groups.value.filter(({ info }) => info.deliverDate.startsWith(filter + '-'))
  const [start, end] = filter
  return groups.value.filter(({ info }) => info.deliverDate >= start && info.deliverDate <= end)
})
const selectedGroups = computed(() => selectedDemandGroups(groups.value, retained.value, selected.value))
const selectedBills = computed(() => {
  const byId = new Map([...retainedBills.value, ...bills.value].map(bill => [bill.id, bill]))
  return [...byId.values()].filter(bill => selected.value.has(bill.id)).sort(compareBills)
})
const selectedIds = computed(() => purchase.value ? [...new Set(selectedGroups.value.flatMap(group => group.children.map(child => child.id)))] : selectedBills.value.map(bill => bill.id))
const visibleKeys = computed(() => purchase.value ? visible.value.map(group => group.key) : bills.value.map(bill => bill.id))
const allSelected = computed(() => visibleKeys.value.length > 0 && visibleKeys.value.every(key => selected.value.has(key)))
const hasMore = computed(() => rows.value.length < total.value)
const plan = computed(() => sources.value === null ? null : prepareInventoryImport(props.ledger, props.inputs, column.value, sources.value))
const skippedCount = computed(() => plan.value?.entries.filter(entry => entry.status === 'blocked' || entry.status === 'unmatched').length || 0)

const previewEntries = computed(() => reviewResults.value
  ? plan.value?.entries.filter(entry => entry.status === 'ready' || entry.status === 'unchanged') || []
  : plan.value?.entries || [])
const importIssues = computed(() => {
  const entries = (plan.value?.entries || []).filter(entry => entry.status === 'blocked' || entry.status === 'unmatched')
    .map(({ code, name, unit, reason }) => ({ code, name, unit, reason }))
  const unique = new Map<string, { code: string; name: string; unit: string; reason: string }>()
  for (const entry of [...sourceIssues.value, ...entries]) unique.set(JSON.stringify(entry), entry)
  return [...unique.values()]
})


function invalidateCalculation() {
  calculationController.abort(); calculationGeneration++
  calculating.value = false; calculationError.value = ''; sources.value = null
  warnings.value = []; resultDescription.value = ''
  sourceIssues.value = []; resultTab.value = 'issues'
}
watch(() => selectedIds.value.join('\n'), invalidateCalculation, { flush: 'sync' })
watch(dates, invalidateCalculation, { deep: true, flush: 'sync' })
watch(orderDate, invalidateCalculation, { flush: 'sync' })
watch(() => [props.account.id, props.ledger.id, props.kind], () => {
  if (!current()) { stop(); emit('close') }
})
function toggle(key: string, extend = false) {
  let keys = [key]
  if (extend && selectionAnchor !== null) {
    const order = visibleKeys.value
    const start = order.indexOf(selectionAnchor), end = order.indexOf(key)
    if (start >= 0 && end >= 0) keys = order.slice(Math.min(start, end), Math.max(start, end) + 1)
  }
  selectionAnchor = key
  const next = new Set(selected.value)
  const remove = next.has(key)
  for (const item of keys) { if (remove) next.delete(item); else next.add(item) }
  selected.value = next
}
function selectVisible() {
  selectionAnchor = null
  const next = new Set(selected.value), remove = allSelected.value
  for (const key of visibleKeys.value) { if (remove) next.delete(key); else next.add(key) }
  selected.value = next
}
function clearSelection() {
  selectionAnchor = null
  selected.value = new Set()
}
function applyAdvancedDate(value: OrderDateFilter) {
  if (value === advancedDate.value) return
  advancedDate.value = value
  void fetchPage(true, !needsRefresh.value)
}
async function fetchPage(refresh = false, keepSelection = false) {
  if (!current() || !listing.value || (!refresh && (loading.value || calculating.value || needsRefresh.value || !hasMore.value))) return
  listController.abort(); listController = new AbortController()
  const signal = listController.signal, token = ++listGeneration
  const requestFilter = advancedDate.value
  const requestRange = Array.isArray(requestFilter) ? requestFilter : null
  let requestMonth = typeof requestFilter === 'string' ? requestFilter : null
  // 进货的同月日期范围保留月份参数。报废接口只接受两种条件之一。
  if (purchase.value && requestRange) {
    const rangeMonth = requestRange[0].slice(0, 7)
    if (requestRange[1].startsWith(rangeMonth + '-')) requestMonth = rangeMonth
  }
  if (refresh) {
    selectionAnchor = null
    // 重新分页前保留筛选外的选中单据，汇总仍包含用户之前勾选的单据。
    retained.value = keepSelection ? selectedGroups.value : []
    retainedBills.value = keepSelection ? selectedBills.value : []
    invalidateCalculation()
    if (!keepSelection) selected.value = new Set()
    rows.value = []
    total.value = 0; loadedPage.value = 0; needsRefresh.value = false
  }
  loading.value = true; listError.value = ''
  try {
    const pageSize = purchase.value ? DEMAND_PAGE_SIZE : 10
    const page = loadedPage.value + 1
    pendingPage.value = page
    const query = purchase.value ? demandApi.query : scrapApi.query
    const { data } = await query(context[0], page, signal, requestMonth, requestRange)
    if (!current() || token !== listGeneration || signal.aborted) return
    const known = new Set(rows.value.map(row => row.id))
    if (!matchesOrderPage(data, page, pageSize, loadedPage.value ? total.value : undefined, known)) {
      needsRefresh.value = true
      throw new Error(changedMessage.value)
    }
    rows.value = [...rows.value, ...data.items]; total.value = data.total; loadedPage.value = page
  } catch (cause) {
    if (current() && token === listGeneration) listError.value = needsRefresh.value
      ? changedMessage.value : errorMessage(cause)
  } finally {
    if (current() && token === listGeneration) { loading.value = false; pendingPage.value = 0 }
  }
}
useNextPageScroll(() => ordersScroll.value, () => {
  if (!listError.value && !plan.value) void fetchPage()
})
function scrollContentToTop() {
  void nextTick(() => {
    const body = content.value?.closest('.el-drawer__body')
    if (body) body.scrollTop = 0
  })
}
function backToOrders() {
  invalidateCalculation()
  scrollContentToTop()
}
function switchMode() {
  invalidateCalculation()
  advancedMode.value = !advancedMode.value
  if (advancedMode.value) {
    if (!loadedPage.value && !listError.value) void fetchPage(true, true)
  } else {
    listController.abort()
    listGeneration++
    loading.value = false
    pendingPage.value = 0
  }
  scrollContentToTop()
}
async function loadSalesRecords(page = salesRecordPage.value) {
  if (!current() || !sales.value) return
  listController.abort(); listController = new AbortController()
  const token = ++listGeneration, signal = listController.signal
  salesRecordsLoading.value = true; salesRecordsError.value = ''
  try {
    const { data } = await salesApi.list(context[0], page, signal)
    if (!current() || token !== listGeneration || signal.aborted) return
    if (page > 1 && !data.items.length) {
      await loadSalesRecords(Math.max(1, Math.ceil(data.total / 10))); return
    }
    salesRecords.value = data.items; salesRecordTotal.value = data.total; salesRecordPage.value = page
  } catch (cause) {
    if (current() && token === listGeneration) salesRecordsError.value = errorMessage(cause)
  } finally {
    if (current() && token === listGeneration) salesRecordsLoading.value = false
  }
}
function useSalesReport(data: SalesReport) {
  sources.value = data.usage.materials
  sourceIssues.value = data.usage.issues.map(row => ({ code: row.code, name: row.name, unit: '', reason: row.reason }))
}
async function selectSalesRecord(record: SalesRecord) {
  if (!current() || calculating.value || salesRecordsLoading.value) return
  salesDate.value = [record.startDate, record.endDate]
  invalidateCalculation(); calculationController = new AbortController()
  const token = ++calculationGeneration, signal = calculationController.signal
  calculating.value = true; scrollContentToTop()
  try {
    const response = await salesApi.get(context[0], record.id, signal)
    if (!current() || token !== calculationGeneration || signal.aborted) return
    useSalesReport(response.data)
    resultTab.value = 'preview'
    acknowledgeViewed(response, signal, () => resultTab.value === 'preview')
  } catch (cause) {
    if (current() && token === calculationGeneration) calculationError.value = errorMessage(cause)
  } finally {
    if (current() && token === calculationGeneration) calculating.value = false
  }
}
function salesFetchedTime(value: string) {
  return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium' }).format(new Date(value))
}
async function calculate(range?: DateRange) {
  if (!current() || calculating.value || loading.value) return
  if ((simpleOrders.value && !range) || (listing.value && (!selectedIds.value.length || needsRefresh.value))
    || (sales.value && !dates.value)) return
  invalidateCalculation(); calculationController = new AbortController()
  const token = ++calculationGeneration, signal = calculationController.signal
  calculating.value = true
  if (purchase.value) scrollContentToTop()
  try {
    let ids = selectedIds.value
    if (simpleOrders.value && range) {
      ids = await fetchOrderIds(purchase.value ? 'demand' : 'scrap', context[0], range, signal)
      if (!current() || token !== calculationGeneration || signal.aborted) return
      if (!ids.length) {
        calculationError.value = purchase.value ? '所选日期内没有要货单。' : '所选日期内没有报废单。'
        return
      }
    }
    if (purchase.value) {
      const response = await demandApi.summary(context[0], ids, signal)
      if (!current() || token !== calculationGeneration || signal.aborted) return
      const { data } = response
      sources.value = data.stock
      sourceIssues.value = data.goods
        .filter(row => !row.mapping.materialCode || row.mapping.quantity === null || row.missingQuantityLines > 0)
        .map(row => ({ code: row.code, name: row.name, unit: row.unit,
          reason: [!row.mapping.materialCode || row.mapping.quantity === null ? row.mapping.status || '数量或盘点编码未完善' : '',
            row.missingQuantityLines > 0 ? '来源数量不完整' : ''].filter(Boolean).join('；') }))
      resultDescription.value = `已汇总 ${data.orderCount} 张货单、${data.deliveryCount} 张配送单，使用换算后的盘点物料数量。`
      acknowledgeViewed(response, signal)
    } else if (scrap.value) {
      const response = await scrapApi.summary(context[0], ids, signal)
      if (!current() || token !== calculationGeneration || signal.aborted) return
      const { data } = response
      sources.value = data.goods
      resultDescription.value = `已汇总 ${data.billCount} 张报废单，按盘点编码导入报废数量。`
      acknowledgeViewed(response, signal)
    } else if (sales.value) {
      const [start, end] = dates.value!
      const response = await salesApi.query(context[0], start, end, signal)
      if (!current() || token !== calculationGeneration || signal.aborted) return
      useSalesReport(response.data)
      acknowledgeViewed(response, signal)
      void loadSalesRecords(1)
    }
  } catch (cause) {
    if (current() && token === calculationGeneration) {
      calculationError.value = cause instanceof OrderPageError ? cause.message : errorMessage(cause)
      acknowledgeTaskError(cause, signal)
    }
  } finally {
    if (current() && token === calculationGeneration) calculating.value = false
  }
}
function apply() {
  if (!current() || !plan.value?.changes.length || calculating.value || loading.value || (listing.value && needsRefresh.value)) return
  emit('apply', { accountId: context[0], ledgerId: context[1], column: column.value, changes: plan.value.changes.map(change => ({ ...change })) })
}
function stop() {
  alive = false; listGeneration++; calculationGeneration++
  listController.abort(); calculationController.abort()
}
onMounted(() => { if (sales.value) void loadSalesRecords(1) })
onBeforeUnmount(stop)
</script>

<template>
  <ElDrawer class="inventory-import-drawer store-operation-drawer" :model-value="true" :title="title" size="80%" direction="rtl" append-to-body :close-on-click-modal="false" @update:model-value="value => { if (!value) emit('close') }">
    <div ref="content" class="import-content" :aria-busy="calculating">
      <section v-if="purchase && calculating" class="import-calculating" role="status">
        <span class="import-spinner" aria-hidden="true"></span>
        <p>正在计算要货，请稍候…</p>
        <small>可关闭面板取消。</small>
      </section>
      <section v-if="simpleOrders && !calculating && !plan" class="import-source-section"
        :aria-label="purchase ? '按日期计算要货' : '按日期计算报废'">
        <SimpleOrderQuery v-model="orderDate" :label="purchase ? '配送日期' : '报废日期'"
          :max-range-days="purchase ? MAX_DELIVERY_DAYS : undefined" @confirm="calculate">
          <template #secondary-action>
            <ElButton native-type="button" text type="primary" @click="switchMode">高级模式</ElButton>
          </template>
        </SimpleOrderQuery>
      </section>
      <section v-else-if="listing && (scrap || (!calculating && !plan))" class="import-source-section store-order-panel"
        :aria-label="purchase ? '选择要货单' : '选择报废单'">
        <div class="import-filters">
          <OrderDatePicker :label="purchase ? '配送日期' : '报废日期'" :model-value="advancedDate"
            :max-range-days="purchase ? MAX_DELIVERY_DAYS : undefined" @update:model-value="applyAdvancedDate" />
          <ElButton v-if="!calculating && !plan" class="import-mode-action" text type="primary" @click="switchMode">返回简单模式</ElButton>
        </div>
        <ElAlert v-if="listing && listError" :title="listError" type="error" :closable="false" show-icon />
        <div class="demand-selection" aria-live="polite">
          <span v-if="purchase">已选 <strong>{{ selectedGroups.length }}</strong> 张货单</span>
          <span v-else>已选 <strong>{{ selectedIds.length }}</strong> 张报废单</span>
          <ElButton text :disabled="!visibleKeys.length || loading || needsRefresh" @click="selectVisible">{{ allSelected ? '取消选择筛选结果' : '全选筛选结果' }}</ElButton>
          <ElButton text :disabled="!selected.size" @click="clearSelection">清空选择</ElButton>
          <ElButton type="primary" :loading="calculating" :disabled="!selectedIds.length || loading || needsRefresh" @click="calculate()">{{ purchase ? '计算要货' : '计算报废' }}</ElButton>
        </div>
        <div v-if="listing" ref="ordersScroll" class="import-orders-scroll mobile-record-scroll" tabindex="0"
          role="region" :aria-label="purchase ? '货单列表' : '报废单列表'">
          <table role="table" v-if="purchase" class="import-orders mobile-record-list" aria-label="导入要货单">
            <colgroup><col class="import-select-column"><col class="import-date-column"><col></colgroup>
            <thead role="rowgroup">
              <tr role="row">
                <th role="columnheader"><input type="checkbox" aria-label="全选当前筛选结果" :checked="allSelected"
                  :indeterminate="!allSelected && visibleKeys.some(key => selected.has(key))" :disabled="!visibleKeys.length || loading || needsRefresh" @change="selectVisible" /></th>
                <th role="columnheader">配送日期</th>
                <th role="columnheader">货单号</th>
              </tr>
            </thead>
            <tbody role="rowgroup"><tr role="row" v-for="group in visible" :key="group.key" :class="{ selected: selected.has(group.key) }">
              <td role="cell" data-mobile="select"><input type="checkbox" :aria-label="'选择导入货单 ' + group.orderNo + ' ' + group.info.id" :checked="selected.has(group.key)" :disabled="needsRefresh" @click="toggle(group.key, $event.shiftKey)" /></td>
              <td role="cell" class="import-bill-date" data-mobile="title" data-label="配送日期">{{ group.info.deliverDate }}</td>
              <td role="cell" class="import-bill-number" data-mobile="field" data-label="货单号">{{ group.orderNo }}</td>
            </tr></tbody>
          </table>
          <table role="table" v-else-if="scrap" class="import-orders import-scrap-orders mobile-record-list" aria-label="导入报废单">
            <colgroup><col class="import-select-column"><col class="import-date-column"><col><col class="import-status-column"><col></colgroup>
            <thead role="rowgroup">
              <tr role="row">
                <th role="columnheader"><input type="checkbox" aria-label="全选当前筛选结果" :checked="allSelected"
                  :indeterminate="!allSelected && visibleKeys.some(key => selected.has(key))" :disabled="!visibleKeys.length || loading || needsRefresh" @change="selectVisible" /></th>
                <th role="columnheader">报废日期</th>
                <th role="columnheader">报废单号</th>
                <th role="columnheader">单据状态</th>
                <th role="columnheader">报废原因</th>
              </tr>
            </thead>
            <tbody role="rowgroup"><tr role="row" v-for="bill in bills" :key="bill.id" :class="{ selected: selected.has(bill.id) }">
              <td role="cell" data-mobile="select"><input type="checkbox" :aria-label="'选择导入报废单 ' + bill.billNo + ' ' + bill.id" :checked="selected.has(bill.id)" :disabled="needsRefresh" @change="toggle(bill.id)" /></td>
              <td role="cell" class="import-bill-date" data-mobile="title" data-label="报废日期">{{ bill.billDate }}</td>
              <td role="cell" class="import-bill-number" data-mobile="field" data-label="报废单号">{{ bill.billNo }}</td>
              <td role="cell" data-mobile="field" data-label="单据状态">{{ scrapStatus(bill.status) }}</td>
              <td role="cell" data-mobile="field" data-label="报废原因">{{ bill.reason || '未标注' }}</td>
            </tr></tbody>
          </table>
          <p v-if="!visibleKeys.length" class="import-empty">{{ loading ? '正在获取单据…' : '暂无符合条件的单据' }}</p>
        </div>
        <div class="import-pagination import-order-pagination" role="status">
          <span v-if="loading">正在获取第 {{ pendingPage }} 页…</span>
          <ElButton v-else-if="needsRefresh" :disabled="calculating" @click="fetchPage(true)">{{ purchase ? '重新获取货单' : '重新获取报废单' }}</ElButton>
          <ElButton v-else-if="listError" :disabled="calculating" @click="fetchPage(!loadedPage)">重试加载</ElButton>
          <span v-else-if="loadedPage && hasMore">向下滚动加载下一页</span>
          <span v-else-if="loadedPage">已到底部</span>
          <span v-if="purchase && !loading && loadedPage" class="import-order-count">已加载 {{ visible.length }} 张货单</span>
        </div>
      </section>
      <section v-else-if="sales" class="import-source-section" aria-label="选择销售日期">
        <div class="import-sales-filters">
          <OrderDatePicker v-model="salesDate" label="销售日期" range-first required-date manual />
          <ElButton type="primary" :loading="calculating" :disabled="!dates?.[0] || !dates?.[1]" @click="calculate()">计算销售</ElButton>
        </div>
      </section>
      <section v-if="sales && !plan && !calculating" class="import-sales-records" aria-label="我的销售">
        <h3>我的销售</h3>
        <ElAlert v-if="salesRecordsError" :title="salesRecordsError" type="error" :closable="false" show-icon />
        <p v-if="salesRecordsLoading" class="import-help" role="status">正在加载我的销售…</p>
        <div v-if="salesRecords.length" class="import-preview-scroll mobile-record-scroll" :aria-busy="salesRecordsLoading">
          <table role="table" class="import-table import-sales-records mobile-record-list" aria-label="我的销售">
            <thead role="rowgroup">
              <tr role="row">
                <th role="columnheader">销售名称</th>
                <th role="columnheader">销售日期范围</th>
                <th role="columnheader">获取时间</th>
                <th role="columnheader">销售明细</th>
                <th role="columnheader">操作</th>
              </tr>
            </thead>
            <tbody role="rowgroup"><tr role="row" v-for="record in salesRecords" :key="record.id">
              <td role="cell" data-mobile="title">{{ record.name || `${record.startDate} 至 ${record.endDate}` }}</td>
              <td role="cell" data-mobile="field" data-label="销售日期范围">{{ record.startDate }} 至 {{ record.endDate }}</td>
              <td role="cell" data-mobile="field" data-label="获取时间">{{ salesFetchedTime(record.fetchedAt) }}</td>
              <td role="cell" data-mobile="field" data-label="销售明细">{{ record.lineCount }} 条</td>
              <td role="cell" data-mobile="actions"><ElButton text type="primary" :aria-label="`选择销售 ${record.id}`" :disabled="salesRecordsLoading" @click="selectSalesRecord(record)">选择</ElButton></td>
            </tr></tbody>
          </table>
        </div>
        <p v-else-if="!salesRecordsLoading && !salesRecordsError" class="import-empty">暂无销售记录，可选择日期计算销售。</p>
        <div class="import-pagination">
          <ElButton v-if="salesRecordsError" @click="loadSalesRecords()">重试加载我的销售</ElButton>
          <ElPagination v-if="salesRecordTotal > 10" :current-page="salesRecordPage" :total="salesRecordTotal" :page-size="10" :disabled="salesRecordsLoading" layout="prev, pager, next" aria-label="销售记录分页" @current-change="loadSalesRecords" />
        </div>
      </section>
      <ElAlert v-if="calculationError" :title="calculationError" type="error" :closable="false" show-icon />
      <p v-if="calculating && !purchase" role="status" class="import-help">{{ scrap ? '正在汇总报废单…' : '正在获取销售并计算原料耗用…' }} 可关闭面板取消。</p>
      <section v-if="plan && (!purchase || !calculating)" class="import-preview" aria-label="导入预览">
        <div v-if="reviewResults" class="import-result-switch" :aria-label="`${targetLabel}计算结果`">
          <ElButton type="warning" :plain="resultTab !== 'issues'" :aria-pressed="resultTab === 'issues'" @click="resultTab = 'issues'">无法导入</ElButton>
          <ElButton type="primary" :plain="resultTab !== 'preview'" :aria-pressed="resultTab === 'preview'" @click="resultTab = 'preview'">导入预览</ElButton>
        </div>
        <div v-if="reviewResults && resultTab === 'issues'" class="import-preview-scroll mobile-record-scroll">
          <table role="table" class="import-table import-issues mobile-record-list" aria-label="无法导入的项目">
            <thead role="rowgroup">
              <tr role="row">
                <th role="columnheader">编码</th>
                <th role="columnheader">物料</th>
                <th role="columnheader">单位</th>
                <th role="columnheader">错误原因</th>
              </tr>
            </thead>
            <tbody role="rowgroup"><tr role="row" v-for="(entry, index) in importIssues" :key="index">
              <td role="cell" data-mobile="field" data-label="编码">{{ entry.code || '—' }}</td>
              <td role="cell" data-mobile="title">{{ entry.name }}</td>
              <td role="cell" data-mobile="field" data-label="单位">{{ entry.unit || '—' }}</td>
              <td role="cell" data-mobile="field" data-label="错误原因">{{ entry.reason }}</td>
            </tr></tbody>
          </table>
          <p v-if="!importIssues.length" class="import-empty">没有无法导入的项目。</p>
        </div>
        <h3 v-if="!reviewResults || resultTab === 'preview'">导入预览 <span v-if="scrap">{{ plan.changes.length }} 行待更新 · {{ plan.matchedCount - plan.changes.length }} 行已一致 · {{ skippedCount }} 项跳过</span></h3>
        <p v-if="scrap" class="import-help">{{ resultDescription }}</p>
        <ElAlert v-if="!reviewResults && warnings.length" :title="`${warnings.length} 项来源未计入完整数量，请核对后再导入。`" type="warning" :closable="false" show-icon />
        <details v-if="!reviewResults && warnings.length" class="import-warnings"><summary>查看未计入的来源</summary><ul><li v-for="(warning, index) in warnings" :key="index">{{ warning }}</li></ul></details>
        <div v-if="!reviewResults || resultTab === 'preview'" class="import-preview-scroll mobile-record-scroll">
          <table role="table" class="import-table import-preview mobile-record-list" :class="{ 'import-purchase-preview': purchase }" aria-label="物料导入预览">
            <thead role="rowgroup">
              <tr role="row">
                <th role="columnheader">盘点编码</th>
                <th role="columnheader">物料</th>
                <th role="columnheader">单位</th>
                <th role="columnheader" v-if="scrap" class="numeric">原{{ targetLabel }}数量</th>
                <th role="columnheader" class="numeric">{{ purchase ? '数量' : '导入数量' }}</th>
                <th role="columnheader" v-if="scrap">状态</th>
              </tr>
            </thead>
            <tbody role="rowgroup"><tr role="row" v-for="entry in previewEntries" :key="entry.code" :class="{ skipped: entry.status === 'blocked' || entry.status === 'unmatched' }">
              <td role="cell" data-mobile="field" data-label="盘点编码">{{ entry.code || '—' }}</td>
              <td role="cell" data-mobile="title">{{ entry.name }}</td>
              <td role="cell" data-mobile="field" data-label="单位">{{ entry.unit || '—' }}</td>
              <td role="cell" data-mobile="field" data-label="原数量" v-if="scrap" class="numeric">{{ entry.previous || '—' }}</td>
              <td role="cell" data-mobile="field" data-label="导入数量" class="numeric">{{ entry.value ?? '—' }}</td>
              <td role="cell" data-mobile="field" data-label="状态" v-if="scrap">{{ entry.reason }}</td>
            </tr></tbody>
          </table>
          <p v-if="!previewEntries.length" class="import-empty">没有可导入的盘点物料，原有数量将保留。</p>
        </div>
      </section>
    </div>
    <template v-if="sales || advancedMode || plan || calculating" #footer>
      <div class="import-footer">
        <span v-if="scrap && plan">将覆盖{{ targetLabel }}列的 {{ plan.changes.length }} 行数量</span>
        <ElButton v-if="plan && !calculating && (!advancedMode || !scrap)" @click="backToOrders">
          {{ sales ? '返回我的销售' : advancedMode ? '返回选择货单' : '返回选择日期' }}
        </ElButton>
        <ElButton @click="emit('close')">取消</ElButton>
        <ElButton v-if="sales || advancedMode || plan" type="primary" :disabled="!plan?.changes.length || calculating || loading || (listing && needsRefresh)" @click="apply">导入{{ targetLabel }}列</ElButton>
      </div>
    </template>
  </ElDrawer>
</template>

<style>
.inventory-import-drawer .el-drawer__header { margin-bottom:0; padding-bottom:16px; border-bottom:1px solid #e4ece6; }
.inventory-import-drawer .el-drawer__body { padding:20px 24px; }
.inventory-import-drawer .el-drawer__footer { border-top:1px solid #e4ece6; padding:16px 24px; }
@media(max-width:760px) {
  .inventory-import-drawer .el-drawer__body { padding:16px; }
  .inventory-import-drawer .el-drawer__footer { padding:12px 16px; }
}
</style>
<style scoped>
.import-calculating { min-height:45vh; display:flex; flex-direction:column; align-items:center; justify-content:center; color:#617a69; }
.import-calculating small { color:#788e7e; }
.import-spinner { width:32px; height:32px; border:3px solid #e4ece6; border-top-color:#2f7357; border-radius:50%; animation:import-spin .8s linear infinite; }
@keyframes import-spin { to { transform:rotate(360deg); } }
@media(prefers-reduced-motion:reduce) { .import-spinner { animation:none; } }
.import-source-section { margin:22px 0; }
.import-filters { display:flex; align-items:flex-end; gap:12px; flex-wrap:wrap; padding-block-end:20px; }
.import-filters > .order-date-filter,
.import-source-section :deep(.simple-order-query > .order-date-filter) { flex:none; width:min(320px, 60%); }
.import-filters > .el-button, .import-sales-filters > .el-button { min-height:42px; }
.import-pagination,.import-sales-filters { display:flex; align-items:center; gap:12px; flex-wrap:wrap; margin:16px 0; font-size:13px; color:#617a69; }
.import-sales-filters { align-items:flex-end; }
.import-filters > .el-button.import-mode-action { margin-inline-start:auto; }
.import-order-pagination { justify-content:center; }
.import-order-count { margin-left:auto; }
.import-orders-scroll { overflow:auto; overscroll-behavior-y:contain; max-height:38vh; }
.import-orders { width:100%; min-width:390px; border-collapse:collapse; table-layout:fixed; }
.import-scrap-orders { min-width:540px; }
.import-select-column { width:52px; }
.import-date-column { width:128px; }
.import-status-column { width:120px; }
.import-orders :is(th, td) { padding:16px 14px; text-align:start; border-bottom:1px solid #e7ede8; }
.import-orders th { position:sticky; top:0; z-index:1; background:#fafbf9; color:#687d70; font-size:13px; font-weight:500; white-space:nowrap; }
.import-orders td { font-size:14px; overflow-wrap:anywhere; }
.import-orders :is(th, td):first-child { text-align:center; }
.import-orders input[type='checkbox'] { width:17px; height:17px; accent-color:#2f7357; cursor:pointer; }
.import-orders tr.selected { background:#edf6ef; }
.import-bill-date { font-variant-numeric:tabular-nums; }
.import-bill-number { font-weight:600; }
.import-orders:not(.import-scrap-orders) .import-bill-number { font-family:ui-monospace, 'Cascadia Mono', Consolas, monospace; font-weight:500; }
.import-preview-scroll { overflow:auto; border:1px solid #dce6df; border-radius:7px; max-height:40vh; }
.import-table { width:100%; min-width:730px; border-collapse:collapse; font-size:13px; color:#3e5c49; }
.import-table.import-purchase-preview { min-width:420px; }
.import-table th { position:sticky; top:0; z-index:1; background:#f1f6f2; font-weight:500; white-space:nowrap; }
.import-table th,.import-table td { padding:12px 14px; border-bottom:1px solid #e6ede8; text-align:left; }
.import-sales-records :is(th, td):is(:nth-child(2), :nth-child(3)),
:is(.import-preview, .import-issues) :is(th, td):nth-child(3),
.import-preview :is(th, td):nth-child(6) { text-align:center; }
.import-sales-records :is(th, td):nth-child(4) { text-align:right; font-variant-numeric:tabular-nums; }
.import-sales-records :is(th, td):last-child { text-align:right; }
.import-table .numeric { text-align:right; font-variant-numeric:tabular-nums; white-space:nowrap; }
.import-table tr.skipped { color:#9a7350; }
.import-warnings summary { cursor:pointer; }
.import-result-switch { display:flex; gap:10px; margin:18px 0; }
.import-result-switch .el-button + .el-button { margin-left:0; }
.import-preview h3 { display:flex; flex-wrap:wrap; align-items:center; gap:12px; color:#2c5a40; font-size:16px; }
.import-preview h3 span { font-size:12px; font-weight:400; color:#718878; }
.import-help { font-size:13px; color:#75897c; line-height:1.7; }
.import-warnings { margin:12px 0; font-size:13px; color:#98713c; }
.import-warnings li { margin:6px 0; }
.import-empty { text-align:center; padding:22px; font-size:13px; color:#7d9083; }
.import-footer { display:flex; align-items:center; justify-content:flex-end; gap:10px; flex-wrap:wrap; }
.import-footer span { margin-right:auto; font-size:12px; color:#788e7e; }
.import-footer .el-button + .el-button { margin-left:0; }
.import-sales-filters .order-date-filter { flex:0 1 350px; }
@media(max-width:760px) {
  .import-footer span { flex-basis:100%; text-align:left; }
  .import-filters > .order-date-filter,
  .import-source-section :deep(.simple-order-query > .order-date-filter) { width:100%; }
  .import-filters > .el-button { min-height:44px; }
  .import-orders .import-bill-number { grid-column:1 / -1; }
  .import-sales-filters .order-date-filter, .import-sales-filters > .el-button { flex:none; width:100%; min-height:44px; }
}
</style>
