<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { storeToRefs } from 'pinia'
import { ElAlert, ElButton, ElMessage } from 'element-plus'
import OrderDateFilter, { type OrderDateFilter as DateFilter } from '../components/OrderDateFilter.vue'
import AppShell from '../layouts/AppShell.vue'
import OrderHistoryPanel from '../components/OrderHistoryPanel.vue'
import DemandSummaryDialog from '../components/DemandSummaryDialog.vue'
import type { DemandLedger, DemandSavedRecord, DemandSummary } from '../types/demand'
import { useManyibaoStore } from '../stores/manyibao'
import { demandApi, type DemandDelivery } from '../api/demand'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import { errorMessage } from '../api/errors'
import { download } from '../utils/demand-export'
import { groupDemand, selectedDemandGroups, type DemandGroup } from '../utils/demand'

const route = useRoute(), router = useRouter()
const showOrders = computed(() => route.query.view === 'fetch')
function selectPanel(orders: boolean) {
  if (showOrders.value !== orders) {
    if (!orders) cancelPdfDownload()
    void router.replace({ query: { ...route.query, view: orders ? 'fetch' : undefined } })
  }
}
const { accounts, selectedId: accountId, loading: accountLoading, error: accountError, managerOpen: accountManagerOpen } = storeToRefs(useManyibaoStore())
const loading = ref(false), error = ref('')
const downloadingOrder = ref<string>()
let downloadController: AbortController | undefined

function cancelPdfDownload() {
  downloadController?.abort()
  downloadController = undefined
  downloadingOrder.value = undefined
}
async function downloadOrder(group: DemandGroup) {
  const account = accountId.value
  if (!account || downloadingOrder.value) return
  const request = new AbortController()
  downloadController = request
  downloadingOrder.value = group.key
  try {
    const { data, headers } = await demandApi.downloadDriverPdf(account, group.info.id, request.signal)
    if (request.signal.aborted || accountId.value !== account) return
    const encodedName = /filename\*=UTF-8''([^;]+)/i.exec(headers['content-disposition'] ?? '')?.[1]
    const filename = encodedName ? decodeURIComponent(encodedName) : `门店送货单_${group.orderNo}.pdf`
    download(data, filename)
  } catch (cause) {
    if (!request.signal.aborted) ElMessage.error(errorMessage(cause))
  } finally {
    if (downloadController === request) cancelPdfDownload()
  }
}
const rows = ref<DemandDelivery[]>([]), total = ref(0), loadedPage = ref(0)
const fetchedAt = ref(''), needsRefresh = ref(false)
const pendingPage = ref(0)
const initialReady = ref(false)
let lastTouchY = 0, touchStartedAtBottom = false, lastWheelAt = -Infinity
const dateFilter = ref<DateFilter>(null)
const selected = ref(new Set<string>())
const retained = ref<DemandGroup[]>([])
const summaryVisible = ref(false), summaryLoading = ref(false), summaryError = ref(''), summaryTitle = ref('货物汇总')
const summary = ref<DemandSummary | null>(null)
const savedLedger = ref<DemandLedger | null>(null)
const ledgerReceipt = ref<string>()
const activeRecord = ref<DemandSavedRecord>()
let summaryController = new AbortController(), summaryGeneration = 0, summaryIds: string[] = []
function closeSummary() {
  summaryVisible.value = false; summaryController.abort(); summaryGeneration++
  summaryLoading.value = false; summaryError.value = ''; summary.value = null
  savedLedger.value = null; ledgerReceipt.value = undefined; activeRecord.value = undefined
}
async function summarize(ids: string[], title = '货物汇总', record?: DemandSavedRecord) {
  const id = accountId.value
  if (!id || (!ids.length && !record)) return
  closeSummary()
  summaryController = new AbortController()
  const token = ++summaryGeneration
  activeRecord.value = record
  summaryIds = [...new Set(ids)]; summaryTitle.value = title
  summaryVisible.value = true; summaryLoading.value = true
  const signal = summaryController.signal
  try {
    if (record) {
      const response = await demandApi.record(id, record.id, signal)
      const { data } = response
      if (alive && token === summaryGeneration && accountId.value === id) {
        savedLedger.value = data.ledger
        ledgerReceipt.value = response.headers['x-background-ledger-task'] || undefined
        summary.value = data.summary
        acknowledgeViewed(response, signal)
      }
    } else {
      const response = await demandApi.summary(id, summaryIds, signal)
      const { data, ledger } = response
      if (alive && token === summaryGeneration && accountId.value === id) {
        summary.value = data
        savedLedger.value = ledger
        acknowledgeViewed(response, signal)
      }
    }
  } catch (cause) {
    if (alive && token === summaryGeneration) {
      summaryError.value = errorMessage(cause)
      acknowledgeTaskError(cause, signal)
    }
  } finally {
    if (alive && token === summaryGeneration) summaryLoading.value = false
  }
}
function summarizeSelected() { void summarize(selectedGroups.value.flatMap(group => group.children.map(child => child.id))) }
function openRecord(record: DemandSavedRecord) {
  void summarize([], record.name, record)
}
function retrySummary() { void summarize(summaryIds, summaryTitle.value, activeRecord.value) }

let generation = 0, alive = true, controller = new AbortController()
const groups = computed(() => groupDemand(rows.value))
const hasDateFilter = computed(() => Boolean(dateFilter.value))
const selectedGroups = computed(() => selectedDemandGroups(groups.value, retained.value, selected.value))
const visibleSelected = computed(() => groups.value.filter(group => selected.value.has(group.key)).length)
const allSelected = computed(() => groups.value.length > 0 && visibleSelected.value === groups.value.length)
const hasMore = computed(() => rows.value.length < total.value)

function toggle(key: string) {
  const next = new Set(selected.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  selected.value = next
}
function selectVisible() {
  const next = new Set(selected.value), remove = allSelected.value
  for (const group of groups.value) {
    if (remove) next.delete(group.key)
    else next.add(group.key)
  }
  selected.value = next
}
function applyDateFilter(value: DateFilter) {
  if (value === dateFilter.value) return
  dateFilter.value = value
  void fetchPage(true, true)
}
async function fetchPage(refresh = false, keepSelection = false) {
  const id = accountId.value
  if (!id || (!refresh && (loading.value || needsRefresh.value || !hasMore.value))) return
  controller.abort()
  controller = new AbortController()
  const signal = controller.signal, token = ++generation
  const filter = dateFilter.value
  const requestMonth = typeof filter === 'string' ? filter : null
  const requestRange = Array.isArray(filter) ? filter : null
  if (refresh) {
    // 日期条件重新分页时，保留已选主单及其已加载的子单供汇总使用。
    retained.value = keepSelection ? selectedGroups.value : []
    if (!keepSelection) selected.value = new Set()
    rows.value = []; total.value = 0; loadedPage.value = 0
    fetchedAt.value = ''; needsRefresh.value = false
    initialReady.value = false
  }
  loading.value = true; error.value = ''
  try {
    if (!alive || token !== generation || signal.aborted || accountId.value !== id) return
    const page = loadedPage.value + 1
    pendingPage.value = page
    const { data } = await demandApi.query(id, page, signal, requestMonth, requestRange)
    if (!alive || token !== generation || signal.aborted || accountId.value !== id) return
    const known = new Set(rows.value.map(row => row.id))
    if (data.page !== page || data.size !== 30 || data.total < 0
      || data.items.length !== Math.min(30, Math.max(0, data.total - (page - 1) * 30))
      || (loadedPage.value > 0 && total.value !== data.total)
      || data.items.some(row => { if (known.has(row.id)) return true; known.add(row.id); return false })) {
      needsRefresh.value = true
      throw new Error('货单列表发生变化或分页不完整，请刷新后重新选择。')
    }
    rows.value = [...rows.value, ...data.items]
    total.value = data.total; loadedPage.value = page
    fetchedAt.value = new Intl.DateTimeFormat('zh-CN', {
      timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false,
    }).format(new Date())
  } catch (cause) {
    if (alive && token === generation) error.value = needsRefresh.value
      ? '货单列表发生变化或分页不完整，请刷新后重新选择。' : errorMessage(cause)
  } finally {
    if (alive && token === generation) {
      await nextTick()
      if (alive && token === generation) {
        pendingPage.value = 0; initialReady.value = true; loading.value = false
      }
    }
  }
}
function isAtBottom() {
  return window.scrollY + window.innerHeight >= document.documentElement.scrollHeight - 2
}
function loadAtBottom() {
  if (!showOrders.value || accountManagerOpen.value || hasDateFilter.value || summaryVisible.value || !initialReady.value || loading.value || error.value || needsRefresh.value || !hasMore.value
    || document.visibilityState !== 'visible') return
  if (isAtBottom()) void fetchPage()
}
function onWheel(event: WheelEvent) {
  const now = performance.now(), newGesture = now - lastWheelAt > 200
  lastWheelAt = now
  // 一次滚动及其惯性只算一个手势；必须在底部开始新的向下滚动。
  if (newGesture && event.deltaY > 0) loadAtBottom()
}
function onTouchStart(event: TouchEvent) {
  lastTouchY = event.touches[0]?.clientY ?? 0
  touchStartedAtBottom = isAtBottom()
}
function onTouchMove(event: TouchEvent) {
  const position = event.touches[0]?.clientY ?? lastTouchY
  if (position < lastTouchY && touchStartedAtBottom) {
    touchStartedAtBottom = false
    loadAtBottom()
  }
  lastTouchY = position
}
function changeAccount(id?: number) {
  cancelPdfDownload()
  closeSummary()
  controller.abort(); generation++
  rows.value = []; total.value = 0; loadedPage.value = 0; fetchedAt.value = ''
  selected.value = new Set(); retained.value = []; loading.value = false; error.value = ''; needsRefresh.value = false
  initialReady.value = false; pendingPage.value = 0
  dateFilter.value = null
  if (id) {
    void router.replace({ query: { ...route.query, accountId: id } })
    if (showOrders.value) void fetchPage(true)
  }
}
watch(accountId, changeAccount, { immediate: true })
watch(showOrders, orders => {
  if (orders && accountId.value && !loading.value && !loadedPage.value && !error.value) void fetchPage(true)
})
onMounted(() => {
  window.addEventListener('wheel', onWheel, { passive: true })
  window.addEventListener('touchstart', onTouchStart, { passive: true })
  window.addEventListener('touchmove', onTouchMove, { passive: true })
})
onBeforeRouteLeave(() => {
  cancelPdfDownload()
  closeSummary()
  // 离开页面时取消仍在进行的列表请求。
  generation++; controller.abort()
  initialReady.value = false; pendingPage.value = 0; loading.value = false
})
onBeforeUnmount(() => {
  cancelPdfDownload()
  closeSummary()
  alive = false; generation++; controller.abort()
  window.removeEventListener('wheel', onWheel)
  window.removeEventListener('touchstart', onTouchStart)
  window.removeEventListener('touchmove', onTouchMove)
})
</script>

<template>
  <AppShell>
    <div class="inventory-subnav" role="tablist" aria-label="要货子页面">
      <ElButton id="my-demand-tab" role="tab" aria-controls="my-demand-panel" :aria-selected="!showOrders"
        :type="!showOrders ? 'primary' : 'default'" @click="selectPanel(false)">我的要货</ElButton>
      <ElButton id="fetch-demand-tab" role="tab" aria-controls="fetch-demand-panel" :aria-selected="showOrders"
        :type="showOrders ? 'primary' : 'default'" @click="selectPanel(true)">要货</ElButton>
    </div>
    <ElAlert v-if="showOrders && error" :title="error" type="error" :closable="false" show-icon class="page-alert" />
    <section v-if="!accountLoading && !accounts.length && !error && !accountError" class="surface demand-empty">
      请先添加满意堡账号，再获取货单。
      <ElButton link type="primary" @click="accountManagerOpen = true">添加账号 →</ElButton>
    </section>
    <template v-if="accountId">
      <OrderHistoryPanel kind="要货" :api="demandApi" v-if="!showOrders" :key="accountId" id="my-demand-panel" role="tabpanel" aria-labelledby="my-demand-tab"
        :account-id="accountId" @fetch-orders="selectPanel(true)" @open-record="openRecord" />
      <section v-else id="fetch-demand-panel" role="tabpanel" aria-labelledby="fetch-demand-tab"
        class="surface demand-panel store-order-panel" :aria-busy="loading">
        <div class="demand-filters">
          <OrderDateFilter :key="accountId" label="配送日期" :model-value="dateFilter" @update:model-value="applyDateFilter" />
        </div>
        <div class="demand-selection" aria-live="polite">
          <span>已选 <strong>{{ selectedGroups.length }}</strong> 张货单<span v-if="selectedGroups.length > visibleSelected">（{{ selectedGroups.length - visibleSelected }} 张在当前筛选外）</span></span>
          <ElButton text :disabled="!groups.length || loading || needsRefresh" @click="selectVisible">{{ allSelected ? '取消选择筛选结果' : '全选筛选结果' }}</ElButton>
          <ElButton text :disabled="!selected.size" @click="selected = new Set()">清空选择</ElButton>
          <ElButton type="primary" :disabled="!selected.size || needsRefresh" :loading="summaryLoading" @click="summarizeSelected">汇总所选货单</ElButton>
        </div>
        <div class="table-wrap mobile-record-scroll">
          <table class="data-table demand-table mobile-record-list" role="table" aria-label="要货货单">
            <colgroup>
              <col class="demand-select-column">
              <col class="demand-date-column">
              <col>
              <col class="demand-detail-column">
            </colgroup>
            <thead role="rowgroup"><tr role="row">
              <th role="columnheader"><input type="checkbox" aria-label="全选当前筛选结果" :checked="allSelected" :indeterminate="visibleSelected > 0 && !allSelected" :disabled="!groups.length || loading || needsRefresh" @change="selectVisible" /></th>
              <th role="columnheader">配送日期</th><th role="columnheader" class="demand-order">货单号</th><th role="columnheader">功能</th>
            </tr></thead>
            <tbody role="rowgroup">
              <tr role="row" v-for="group in groups" :key="group.key" :class="{ 'demand-selected': selected.has(group.key) }">
                <td role="cell" data-mobile="select"><input type="checkbox" :aria-label="'选择货单 ' + group.orderNo + ' ' + group.info.id" :checked="selected.has(group.key)" :disabled="loading || needsRefresh" @change="toggle(group.key)" /></td>
                <td role="cell" data-mobile="title" data-label="配送日期">{{ group.info.deliverDate }}</td>
                <td role="cell" class="demand-order" data-mobile="field" data-label="货单号">{{ group.orderNo }}</td>
                <td role="cell" data-mobile="actions">
                  <div class="demand-row-actions">
                    <ElButton text :disabled="needsRefresh || summaryLoading" :aria-label="'查看明细 ' + group.orderNo + ' ' + group.info.id"
                      @click="summarize(group.children.map(child => child.id), group.orderNo + ' · 货物明细')">查看明细</ElButton>
                    <ElButton v-if="group.info.id.startsWith('driver:')" text :disabled="needsRefresh || Boolean(downloadingOrder)"
                      :loading="downloadingOrder === group.key" :aria-label="'下载货单 ' + group.orderNo" @click="downloadOrder(group)">下载货单</ElButton>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="!groups.length" class="demand-empty">{{ loading ? '正在获取最新货单…' : error && !loadedPage ? '获取失败，请刷新页面重试。' : hasDateFilter ? '没有符合筛选条件的货单。' : '当前账号暂无货单。' }}</p>
        <div :class="{ 'demand-load-active': loading || error || needsRefresh || loadedPage }" class="demand-load-state" data-testid="demand-load-state" role="status" aria-live="polite">
          <template v-if="loading">正在获取第 {{ pendingPage || 1 }} 页货单…</template>
          <template v-else-if="needsRefresh">货单列表发生变化，请刷新后继续。</template>
          <template v-else-if="error">加载已暂停，请重试或刷新。</template>

          <template v-else-if="loadedPage && !hasMore">已到底部</template>
          <template v-else-if="loadedPage && !hasDateFilter">向下滚动加载下一页</template>
          <ElButton v-if="hasDateFilter && loadedPage && hasMore && !error && !needsRefresh" :disabled="loading || summaryVisible" :loading="loading" @click="fetchPage()">加载下一页</ElButton>
          <ElButton v-if="error && loadedPage && hasMore && !needsRefresh" :loading="loading" @click="fetchPage()">重试加载</ElButton>
        </div>
      </section>
    </template>
    <DemandSummaryDialog :account-id="accountId" :open="summaryVisible" :title="summaryTitle" :summary="summary"
      :saved-ledger="savedLedger" :ledger-receipt="ledgerReceipt" :from-history="Boolean(activeRecord)"
      :loading="summaryLoading" :error="summaryError" @close="closeSummary" @retry="retrySummary" />
  </AppShell>
</template>

<style scoped>
input:focus-visible, button:focus-visible { outline: 2px solid #589d7b; outline-offset: 2px; }
.demand-panel { overflow: hidden; padding: 0; }
.demand-filters { display:grid; grid-template-columns:minmax(0, 280px); padding:24px; }
.demand-selection { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; padding: 12px 24px; border-top: 1px solid #e2e9e4; background: #f5f8f5; font-size: 14px; }
.demand-selection > span { margin-right: auto; }
.table-wrap { overflow: auto; }
.demand-table { width: 100%; border-collapse: collapse; table-layout: fixed; }
.demand-select-column { width: 52px; }
.demand-date-column { width: 128px; }
.demand-detail-column { width: 208px; }
.demand-row-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 4px; }
.demand-row-actions .el-button + .el-button { margin-left: 0; }
.demand-table th, .demand-table td { padding: 16px 14px; text-align: left; border-bottom: 1px solid #e7ede8; }
.demand-table th { background: #fafbf9; color: #687d70; font-size: 13px; font-weight: 500; }
.demand-table td { font-size: 14px; }
.demand-table :is(th, td):first-child { text-align: center; }
.demand-table td:nth-child(2) { font-variant-numeric: tabular-nums; }
.demand-table :is(th, td):last-child { text-align: right; padding-right: 24px; }
.demand-table th { white-space: nowrap; }
.demand-table :is(th, td):is(:nth-child(2), :last-child) { white-space: nowrap; }
.demand-selection > .el-button { margin-left: 0; }
input[type='checkbox'] { width: 17px; height: 17px; accent-color: #2f7357; cursor: pointer; }
.demand-selected { background: #edf6ef; }
.demand-table .demand-order {
  text-align: start;
  vertical-align: middle;
  line-height: 20px;
}
.demand-table td.demand-order {
  font-family: ui-monospace, 'Cascadia Mono', Consolas, monospace;
  font-weight: 500;
  overflow-wrap: anywhere;
}
@media (max-width: 760px) {
  td.demand-order { grid-column: 1 / -1; }
}
.demand-table .demand-empty, .demand-empty { text-align: center; padding: 52px 24px; color: #718177; }
.demand-footer { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; padding: 20px 24px; font-size: 13px; }
.demand-load-state { min-height: 1px; text-align: center; color: #617469; font-size: 13px; }
.demand-load-active { padding: 18px 24px; border-top: 1px solid #e7ede8; }
.demand-footer p { margin: 0 0 7px; }
.demand-footer .muted { font-size: 12px; }
</style>
