<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import { ElAlert, ElButton, ElDatePicker, ElDatePickerPanel, ElDrawer, ElPagination, ElPopover } from 'element-plus'
import type { ManyibaoAccount } from '../api/manyibao'
import type { InventoryLedger } from '../types/inventory'
import type { DemandDelivery } from '../types/demand'
import type { ScrapBill } from '../types/scrap'
import { demandApi } from '../api/demand'
import { salesApi, type SalesRecord, type SalesReport } from '../api/sales'
import { scrapApi } from '../api/scrap'
import { errorMessage } from '../api/errors'
import { groupDemand, selectedDemandGroups, type DemandGroup } from '../utils/demand'
import { scrapStatus } from '../utils/scrap'
import { prepareInventoryImport, type ImportSource, type InventoryImportKind, type InventoryImportPayload } from '../utils/inventory-import'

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
const advancedPurchase = ref(false)
const simplePurchase = computed(() => purchase.value && !advancedPurchase.value)
const listing = computed(() => (purchase.value && advancedPurchase.value) || scrap.value)
const targetLabel = computed(() => ({ purchase: '进货', sales: '销售', scrap: '报废' })[props.kind])
const column = computed(() => ({ purchase: 'C', sales: 'E', scrap: 'I' } as const)[props.kind])
const title = computed(() => `导入${targetLabel.value}信息`)
const changedMessage = computed(() => `${purchase.value ? '货单' : '报废单'}列表发生变化或分页不完整，请刷新后重新选择。`)
const rows = ref<(DemandDelivery | ScrapBill)[]>([]), total = ref(0), loadedPage = ref(0), pendingPage = ref(0)
const loading = ref(false), listError = ref(''), needsRefresh = ref(false)
const month = ref<string | null>(null), search = ref(''), selected = ref(new Set<string>())
type DateRange = [string, string]
const MAX_DELIVERY_DAYS = 90
const DAY_MS = 86_400_000
const DEMAND_PAGE_SIZE = 30
const MAX_DEMAND_PAGES = 500
const simpleDates = reactive({ byDay: false, month: defaultDates(props.ledger.period) ? props.ledger.period : null, range: null as DateRange | null })
const advancedDates = reactive({ byDay: false, month: null as string | null, range: null as DateRange | null })
const pickerDates = computed(() => advancedPurchase.value ? advancedDates : simpleDates)
// 选择起始日会使面板重新渲染，复用同一个默认日期，避免将日历跳回初始月份。
const deliveryDefaultDate = computed(() => pickerDates.value.month
  ? new Date(pickerDates.value.month + '-01T00:00:00')
  : undefined)
const deliveryPickerOpen = ref(false), rangeAnchor = ref<Date | null>(null)
const deliveryFilter = computed(() => advancedDates.byDay ? advancedDates.range : advancedDates.month)
const automaticRange = computed(() => simpleDates.byDay ? simpleDates.range : defaultDates(simpleDates.month ?? ''))
const deliveryPickerText = computed(() => {
  const { byDay, month, range } = pickerDates.value
  if (byDay) return range?.join(' 至 ') || '选择日期范围'
  return month ? month.replace('-', '年') + '月' : advancedPurchase.value ? '全部月份' : '选择月份'
})
let selectionAnchor: string | null = null
const retained = ref<DemandGroup[]>([])
let requestedDeliveryFilter: typeof deliveryFilter.value = null
const calculating = ref(false), calculationError = ref(''), sources = ref<ImportSource[] | null>(null)
const warnings = ref<string[]>([]), resultDescription = ref('')
const resultTab = ref<'issues' | 'preview'>('issues')
const sourceIssues = ref<{ code: string; name: string; unit: string; reason: string }[]>([])
const content = ref<HTMLElement | null>(null)
const salesRecords = ref<SalesRecord[]>([]), salesRecordTotal = ref(0), salesRecordPage = ref(1)
const salesRecordsLoading = ref(false), salesRecordsError = ref('')
let lastWheelAt = -Infinity, lastTouchY = 0, touchStartedAtBottom = false
const dates = ref<[string, string] | null>(defaultDates(props.ledger.period))
let alive = true, listGeneration = 0, calculationGeneration = 0
let listController = new AbortController(), calculationController = new AbortController()
const context = [props.account.id, props.ledger.id, props.kind] as const
const current = () => alive && props.account.id === context[0] && props.ledger.id === context[1] && props.kind === context[2]
const groups = computed(() => groupDemand(rows.value.filter((row): row is DemandDelivery => 'upBillNo' in row)))
const bills = computed(() => rows.value.filter((row): row is ScrapBill => 'billDate' in row)
  .sort((a, b) => b.billDate.localeCompare(a.billDate) || b.id.localeCompare(a.id)))
const visible = computed(() => {
  const filter = deliveryFilter.value
  if (!filter) return groups.value
  if (typeof filter === 'string') return groups.value.filter(({ info }) => info.deliverDate.startsWith(filter + '-'))
  const [start, end] = filter
  return groups.value.filter(({ info }) => info.deliverDate >= start && info.deliverDate <= end)
})
const visibleBills = computed(() => {
  const query = search.value.trim().toLocaleLowerCase()
  return bills.value.filter(bill => (!month.value || bill.billDate.startsWith(month.value + '-'))
    && (!query || [bill.billNo, bill.storeName, bill.reason, scrapStatus(bill.status)].join(' ').toLocaleLowerCase().includes(query)))
})
const selectedGroups = computed(() => selectedDemandGroups(groups.value, retained.value, selected.value))
const selectedBills = computed(() => bills.value.filter(bill => selected.value.has(bill.id)))
const selectedIds = computed(() => purchase.value ? [...new Set(selectedGroups.value.flatMap(group => group.children.map(child => child.id)))] : selectedBills.value.map(bill => bill.id))
const visibleKeys = computed(() => purchase.value ? visible.value.map(group => group.key) : visibleBills.value.map(bill => bill.id))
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

function defaultDates(period: string): DateRange | null {
  const match = /^(\d{4})-(\d{2})$/.exec(period)
  if (!match || Number(match[2]) < 1 || Number(match[2]) > 12) return null
  const last = new Date(Number(match[1]), Number(match[2]), 0).getDate()
  return [period + '-01', period + '-' + String(last).padStart(2, '0')]
}
function dayTimestamp(date: Date) {
  return Date.UTC(date.getFullYear(), date.getMonth(), date.getDate())
}
function disabledDeliveryDate(date: Date) {
  // 含起止日共 90 天，两个日历日期最多相差 89 天，避免本地夏令时影响天数。
  return rangeAnchor.value !== null
    && Math.abs(dayTimestamp(date) - dayTimestamp(rangeAnchor.value)) >= MAX_DELIVERY_DAYS * DAY_MS
}
function setDeliveryRange(range: DateRange | null) {
  if (!range) return
  const days = (Date.parse(range[1] + 'T00:00:00Z') - Date.parse(range[0] + 'T00:00:00Z')) / DAY_MS
  if (!(days >= 0 && days < MAX_DELIVERY_DAYS)) return
  pickerDates.value.range = range
  deliveryPickerOpen.value = false
}
function updateRangeAnchor([start, end]: [Date, Date | null]) {
  rangeAnchor.value = end ? null : start
}
watch([deliveryPickerOpen, () => pickerDates.value.byDay], () => { rangeAnchor.value = null }, { flush: 'sync' })

function invalidateCalculation() {
  calculationController.abort(); calculationGeneration++
  calculating.value = false; calculationError.value = ''; sources.value = null
  warnings.value = []; resultDescription.value = ''
  sourceIssues.value = []; resultTab.value = 'issues'
}
watch(() => selectedIds.value.join('\n'), invalidateCalculation, { flush: 'sync' })
watch(dates, invalidateCalculation, { deep: true, flush: 'sync' })
watch(automaticRange, () => {
  if (simplePurchase.value) invalidateCalculation()
}, { flush: 'sync' })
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
function resetFilters() {
  month.value = null
  advancedDates.month = null
  advancedDates.range = null
  deliveryPickerOpen.value = false
  search.value = ''
}
function matchesImportPage(
  data: { page: number; size: number; total: number; items: { id: string }[] },
  page: number, pageSize: number, previousTotal: number | undefined, known: Set<string>,
) {
  return data.page === page && data.size === pageSize && Number.isSafeInteger(data.total) && data.total >= 0
    && data.items.length === Math.min(pageSize, Math.max(0, data.total - (page - 1) * pageSize))
    && (previousTotal === undefined || previousTotal === data.total)
    && data.items.every(({ id }) => {
      if (known.has(id)) return false
      known.add(id)
      return true
    })
}
async function fetchPage(refresh = false, keepSelection = false) {
  if (!current() || (!refresh && (loading.value || calculating.value || needsRefresh.value || !hasMore.value))) return
  listController.abort(); listController = new AbortController()
  const signal = listController.signal, token = ++listGeneration
  const requestFilter = deliveryFilter.value
  const requestRange = Array.isArray(requestFilter) ? requestFilter : null
  let requestMonth = typeof requestFilter === 'string' ? requestFilter : null
  // 兼容仅支持按月查询的后端。
  if (requestRange) {
    const rangeMonth = requestRange[0].slice(0, 7)
    if (requestRange[1].startsWith(rangeMonth + '-')) requestMonth = rangeMonth
  }
  requestedDeliveryFilter = requestFilter
  if (refresh) {
    selectionAnchor = null
    retained.value = keepSelection ? selectedGroups.value : []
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
    const { data } = await (purchase.value ? demandApi.query(context[0], page, signal, requestMonth, requestRange) : scrapApi.query(context[0], page, signal))
    if (!current() || token !== listGeneration || signal.aborted) return
    const known = new Set(rows.value.map(row => row.id))
    if (!matchesImportPage(data, page, pageSize, loadedPage.value ? total.value : undefined, known)) {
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
async function fetchAllDemandIds(range: DateRange, signal: AbortSignal) {
  const ids = new Set<string>()
  let expectedTotal: number | undefined
  for (let page = 1; expectedTotal === undefined || ids.size < expectedTotal; page++) {
    const { data } = await demandApi.query(context[0], page, signal, null, range)
    signal.throwIfAborted()
    // 所有页必须属于同一完整结果集，发现重复、漏页或越界单据时禁止提交部分结果。
    if (data.total > MAX_DEMAND_PAGES * DEMAND_PAGE_SIZE
      || !matchesImportPage(data, page, DEMAND_PAGE_SIZE, expectedTotal, ids)
      || data.items.some(row => row.deliverDate < range[0] || row.deliverDate > range[1])) return null
    expectedTotal = data.total
  }
  return [...ids]
}
function loadAtBottom(event: Event) {
  if (purchase.value) return
  const target = event.target as HTMLElement
  if (!month.value && !search.value.trim() && !listError.value && target.scrollTop > 0
    && target.scrollHeight - target.scrollTop - target.clientHeight < 40) void fetchPage()
}
function isOrdersBottom(target: HTMLElement) {
  return target.scrollTop + target.clientHeight >= target.scrollHeight - 2
}
function loadPurchaseAtBottom(target: HTMLElement) {
  if (purchase.value && !deliveryFilter.value && !listError.value
    && !plan.value && document.visibilityState === 'visible' && isOrdersBottom(target)) void fetchPage()
}
function onOrdersWheel(event: WheelEvent) {
  const now = performance.now(), newGesture = now - lastWheelAt > 200
  lastWheelAt = now
  if (newGesture && event.deltaY > 0) loadPurchaseAtBottom(event.currentTarget as HTMLElement)
}
function onOrdersTouchStart(event: TouchEvent) {
  lastTouchY = event.touches[0]?.clientY ?? 0
  touchStartedAtBottom = isOrdersBottom(event.currentTarget as HTMLElement)
}
function onOrdersTouchMove(event: TouchEvent) {
  const position = event.touches[0]?.clientY ?? lastTouchY
  if (position < lastTouchY && touchStartedAtBottom) {
    touchStartedAtBottom = false
    loadPurchaseAtBottom(event.currentTarget as HTMLElement)
  }
  lastTouchY = position
}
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
function switchPurchaseMode() {
  deliveryPickerOpen.value = false
  invalidateCalculation()
  advancedPurchase.value = !advancedPurchase.value
  if (advancedPurchase.value) {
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
  dates.value = [record.startDate, record.endDate]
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
async function calculate() {
  if (!current() || calculating.value || loading.value) return
  const range = automaticRange.value
  if ((simplePurchase.value && !range) || (listing.value && (!selectedIds.value.length || needsRefresh.value))
    || (sales.value && !dates.value)) return
  invalidateCalculation(); calculationController = new AbortController()
  const token = ++calculationGeneration, signal = calculationController.signal
  calculating.value = true
  if (purchase.value) scrollContentToTop()
  try {
    if (purchase.value) {
      const ids = simplePurchase.value && range ? await fetchAllDemandIds(range, signal) : selectedIds.value
      if (!current() || token !== calculationGeneration || signal.aborted) return
      if (!ids?.length) {
        calculationError.value = ids ? '所选日期内没有要货单。' : '货单列表发生变化或分页不完整，请重新计算。'
        return
      }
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
      const response = await scrapApi.summary(context[0], [...selectedIds.value], signal)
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
      calculationError.value = errorMessage(cause)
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
watch(deliveryFilter, value => {
  if (purchase.value && advancedPurchase.value && value !== requestedDeliveryFilter) void fetchPage(true, true)
})
onMounted(() => {
  if (listing.value) void fetchPage(true)
  else if (sales.value) void loadSalesRecords(1)
})
onBeforeUnmount(stop)
</script>

<template>
  <ElDrawer class="inventory-import-drawer store-operation-drawer" :model-value="true" :title="title" size="80%" direction="rtl" append-to-body :close-on-click-modal="false" @update:model-value="value => { if (!value) emit('close') }">
    <div ref="content" class="import-content" :aria-busy="reviewResults && calculating">
      <p v-if="scrap" class="import-context">{{ account.storeName || ledger.info.storeName }} · {{ account.username }} · {{ ledger.name }}</p>
      <ElAlert v-if="scrap" title="按盘点编码匹配完整台账，覆盖匹配行的数量，其他行保留原值。" type="info" :closable="false" show-icon />
      <div v-if="purchase && !calculating && !plan" class="import-mode">
        <ElButton text type="primary" @click="switchPurchaseMode">{{ advancedPurchase ? '返回简洁模式' : '高级' }}</ElButton>
      </div>
      <section v-if="purchase && calculating" class="import-calculating" role="status">
        <span class="import-spinner" aria-hidden="true"></span>
        <p>正在计算要货，请稍候…</p>
        <small>可关闭面板取消。</small>
      </section>
      <section v-if="scrap || (purchase && !calculating && !plan)" class="import-source-section"
        :aria-label="simplePurchase ? '按日期计算要货' : purchase ? '选择要货单' : '选择报废单'">
        <div class="import-filters">
          <div v-if="purchase" class="import-delivery-filter">
            <span>{{ pickerDates.byDay ? '配送日期范围' : '配送月份' }}</span>
            <ElPopover v-model:visible="deliveryPickerOpen" placement="bottom-start" trigger="click" role="group" width="auto"
              popper-class="responsive-date-range-popper" :popper-style="{ padding: '0' }" :persistent="false">
              <template #reference>
                <ElButton class="import-delivery-trigger" :aria-label="`选择配送日期，${deliveryPickerText}`" aria-haspopup="dialog" :aria-expanded="deliveryPickerOpen">{{ deliveryPickerText }}</ElButton>
              </template>
              <div role="dialog" aria-label="配送日期选择器" @keydown.esc.stop="deliveryPickerOpen = false">
                <div class="import-delivery-modes" role="group" aria-label="配送日期筛选方式">
                  <ElButton text :type="pickerDates.byDay ? 'default' : 'primary'" :aria-pressed="!pickerDates.byDay" @click="pickerDates.byDay = false">按月</ElButton>
                  <ElButton text :type="pickerDates.byDay ? 'primary' : 'default'" :aria-pressed="pickerDates.byDay" @click="pickerDates.byDay = true">按日</ElButton>
                </div>
                <p v-if="pickerDates.byDay" class="import-range-limit">最多选择 {{ MAX_DELIVERY_DAYS }} 天（含起止日）</p>
                <ElDatePickerPanel v-if="pickerDates.byDay" :model-value="pickerDates.range ?? undefined" type="daterange" value-format="YYYY-MM-DD" :border="false"
                  :default-value="deliveryDefaultDate"
                  :disabled-date="disabledDeliveryDate" @calendar-change="updateRangeAnchor" @update:model-value="setDeliveryRange" />
                <ElDatePickerPanel v-else :model-value="pickerDates.month ?? undefined" type="month" value-format="YYYY-MM" :border="false"
                  @update:model-value="value => { pickerDates.month = value; deliveryPickerOpen = false }" />
              </div>
            </ElPopover>
          </div>
          <label v-else>报废月份<ElDatePicker v-model="month" type="month" value-format="YYYY-MM" format="YYYY年MM月" placeholder="全部月份" aria-label="导入报废月份" clearable /></label>
          <label v-if="scrap" class="import-search">搜索<input v-model="search" type="search" placeholder="单号、门店、状态或原因" aria-label="搜索导入报废单" /></label>
          <ElButton v-if="simplePurchase" type="primary" :disabled="!automaticRange" @click="calculate">计算要货</ElButton>
          <ElButton v-else @click="resetFilters">{{ purchase ? '重置' : '重置筛选' }}</ElButton>
          <ElButton v-if="!purchase" :disabled="loading || calculating" @click="fetchPage(true)">刷新报废单</ElButton>
        </div>
        <ElAlert v-if="listing && listError" :title="listError" type="error" :closable="false" show-icon />
        <div v-if="listing" class="import-selection" aria-live="polite">
          <span v-if="purchase">已选 <strong>{{ selectedGroups.length }}</strong> 张货单</span>
          <span v-else>已选 <strong>{{ selectedIds.length }}</strong> 张报废单</span>
          <ElButton text :disabled="!visibleKeys.length || loading || needsRefresh" @click="selectVisible">{{ purchase ? (allSelected ? '取消全选' : '全选') : (allSelected ? '取消选择筛选结果' : '全选筛选结果') }}</ElButton>
          <ElButton text :disabled="!selected.size" @click="clearSelection">{{ purchase ? '清空' : '清空选择' }}</ElButton>
          <ElButton type="primary" :loading="calculating" :disabled="!selectedIds.length || loading || needsRefresh" @click="calculate">{{ purchase ? '计算要货' : '计算报废' }}</ElButton>
        </div>
        <div v-if="listing" class="import-orders-scroll mobile-record-scroll" @scroll.passive="loadAtBottom" @wheel.passive="onOrdersWheel" @touchstart.passive="onOrdersTouchStart" @touchmove.passive="onOrdersTouchMove">
          <table role="table" v-if="purchase" class="import-table import-orders mobile-record-list" aria-label="导入要货单">
            <thead role="rowgroup">
              <tr role="row">
                <th role="columnheader">选择</th>
                <th role="columnheader">货单号</th>
                <th role="columnheader">配送日期</th>
                <th role="columnheader">门店</th>
              </tr>
            </thead>
            <tbody role="rowgroup"><tr role="row" v-for="group in visible" :key="group.key" :class="{ selected: selected.has(group.key) }">
              <td role="cell" data-mobile="select"><input type="checkbox" :aria-label="'选择导入货单 ' + group.orderNo + ' ' + group.info.id" :checked="selected.has(group.key)" :disabled="needsRefresh" @click="toggle(group.key, $event.shiftKey)" /></td>
              <td role="cell" data-mobile="title">{{ group.orderNo }}</td>
              <td role="cell" data-mobile="field" data-label="配送日期">{{ group.info.deliverDate }}</td>
              <td role="cell" data-mobile="field" data-label="门店">{{ group.info.storeName }}</td>
            </tr></tbody>
          </table>
          <table role="table" v-else-if="scrap" class="import-table import-orders import-scrap-orders mobile-record-list" aria-label="导入报废单">
            <thead role="rowgroup">
              <tr role="row">
                <th role="columnheader">选择</th>
                <th role="columnheader">报废单号</th>
                <th role="columnheader">报废日期</th>
                <th role="columnheader">门店</th>
                <th role="columnheader">状态</th>
                <th role="columnheader">报废原因</th>
              </tr>
            </thead>
            <tbody role="rowgroup"><tr role="row" v-for="bill in visibleBills" :key="bill.id" :class="{ selected: selected.has(bill.id) }">
              <td role="cell" data-mobile="select"><input type="checkbox" :aria-label="'选择导入报废单 ' + bill.billNo + ' ' + bill.id" :checked="selected.has(bill.id)" :disabled="needsRefresh" @change="toggle(bill.id)" /></td>
              <td role="cell" data-mobile="title">{{ bill.billNo }}</td>
              <td role="cell" data-mobile="field" data-label="报废日期">{{ bill.billDate }}</td>
              <td role="cell" data-mobile="field" data-label="门店">{{ bill.storeName }}</td>
              <td role="cell" data-mobile="field" data-label="状态">{{ scrapStatus(bill.status) }}</td>
              <td role="cell" data-mobile="field" data-label="报废原因">{{ bill.reason || '未标注' }}</td>
            </tr></tbody>
          </table>
          <p v-if="!visibleKeys.length" class="import-empty">{{ loading ? '正在获取单据…' : '暂无符合条件的单据' }}</p>
        </div>
        <div v-if="listing" class="import-pagination" role="status">
          <span v-if="!purchase">{{ loading ? `正在获取第 ${pendingPage} 页…` : `已加载 ${rows.length} / ${total} 张报废单` }}</span>
          <span v-if="purchase && hasMore && !loading && !listError && !needsRefresh && !deliveryFilter">向下滚动加载下一页</span>
          <ElButton v-if="!needsRefresh && (hasMore || (listError && !loadedPage))" :loading="loading" :disabled="calculating" @click="fetchPage(!loadedPage)">{{ listError ? '重试加载' : '加载下一页' }}</ElButton>
          <ElButton v-if="purchase && needsRefresh" :disabled="loading || calculating" @click="fetchPage(true)">重新获取货单</ElButton>
          <span v-if="purchase" class="import-order-count">{{ loading ? `正在获取第 ${pendingPage} 页…` : `已加载 ${visible.length} 张货单` }}</span>
        </div>
      </section>
      <section v-else-if="sales" class="import-source-section" aria-label="选择销售日期">
        <div class="import-sales-filters">
          <ElDatePicker v-model="dates" type="daterange" value-format="YYYY-MM-DD" format="YYYY-MM-DD" range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期" aria-label="销售日期范围" popper-class="responsive-date-range-popper" />
          <ElButton type="primary" :loading="calculating" :disabled="!dates?.[0] || !dates?.[1]" @click="calculate">计算销售</ElButton>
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
      <p v-if="calculating && !purchase" role="status" class="import-help">{{ listing ? `正在汇总所选${purchase ? '要货' : '报废'}单…` : '正在获取销售并计算原料耗用…' }} 可关闭面板取消。</p>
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
    <template v-if="!simplePurchase || plan || calculating" #footer>
      <div class="import-footer">
        <span v-if="scrap">{{ plan ? `将覆盖${targetLabel}列的 ${plan.changes.length} 行数量` : '计算后预览，再导入台账' }}</span>
        <ElButton v-if="purchase && plan && !calculating" @click="backToOrders">{{ simplePurchase ? '返回选择日期' : '返回选择货单' }}</ElButton>
        <ElButton v-if="sales && plan && !calculating" @click="backToOrders">返回我的销售</ElButton>
        <ElButton @click="emit('close')">取消</ElButton>
        <ElButton v-if="!simplePurchase || plan" type="primary" :disabled="!plan?.changes.length || calculating || loading || (listing && needsRefresh)" @click="apply">导入{{ targetLabel }}列</ElButton>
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
.import-context { color:#677e6e; margin:0 0 16px; font-size:13px; overflow-wrap:anywhere; }
.import-source-section { margin:22px 0; }
.import-mode { display:flex; justify-content:flex-end; }
.import-filters { display:flex; align-items:flex-end; gap:12px; flex-wrap:wrap; }
.import-filters label,.import-delivery-filter { display:flex; flex-direction:column; gap:7px; font-size:13px; color:#647c6c; }
.import-delivery-trigger { min-width:190px; justify-content:flex-start; }
.import-delivery-modes { display:flex; padding:4px 12px; border-bottom:1px solid #e4ece6; }
.import-delivery-modes .el-button + .el-button { margin-left:0; }
.import-range-limit { padding:0 12px; color:#647c6c; font-size:13px; }
.import-filters label :deep(.el-date-editor) { width:190px; }
.import-search { flex:1; min-width:180px; }
.import-search input { box-sizing:border-box; width:100%; height:32px; padding:6px 10px; border:1px solid #cbd9cf; border-radius:5px; font:inherit; }
.import-selection,.import-pagination,.import-sales-filters { display:flex; align-items:center; gap:12px; flex-wrap:wrap; margin:16px 0; font-size:13px; color:#617a69; }
.import-selection .el-button + .el-button,.import-filters .el-button + .el-button { margin-left:0; }
.import-selection > .el-button:last-child { margin-left:auto; }
.import-order-count { margin-left:auto; }
.import-orders-scroll,.import-preview-scroll { overflow:auto; border:1px solid #dce6df; border-radius:7px; }
.import-orders-scroll { max-height:38vh; }
.import-preview-scroll { max-height:40vh; }
.import-table { width:100%; min-width:730px; border-collapse:collapse; font-size:13px; color:#3e5c49; }
.import-table.import-purchase-preview { min-width:420px; }
.import-table th { position:sticky; top:0; z-index:1; background:#f1f6f2; font-weight:500; white-space:nowrap; }
.import-table th,.import-table td { padding:12px 14px; border-bottom:1px solid #e6ede8; text-align:left; }
.import-orders :is(th, td):is(:first-child, :nth-child(3)),
.import-scrap-orders :is(th, td):nth-child(5),
.import-sales-records :is(th, td):is(:nth-child(2), :nth-child(3)),
:is(.import-preview, .import-issues) :is(th, td):nth-child(3),
.import-preview :is(th, td):nth-child(6) { text-align:center; }
.import-sales-records :is(th, td):nth-child(4) { text-align:right; font-variant-numeric:tabular-nums; }
.import-sales-records :is(th, td):last-child { text-align:right; }
.import-table .numeric { text-align:right; font-variant-numeric:tabular-nums; white-space:nowrap; }
.import-table input[type=checkbox] { width:17px; height:17px; accent-color:#2f7357; }
.import-table tr.selected { background:#f0f7f2; }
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
.import-sales-filters :deep(.el-date-editor) { max-width:100%; width:350px; flex-grow:0; }
@media(max-width:760px) { .import-footer span { flex-basis:100%; text-align:left; } .import-selection > .el-button:last-child { margin-left:0; } }
</style>
