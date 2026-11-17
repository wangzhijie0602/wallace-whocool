<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { storeToRefs } from 'pinia'
import { ElAlert, ElButton, ElDatePicker } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import DemandHistoryPanel from '../components/DemandHistoryPanel.vue'
import DemandSummaryDialog from '../components/DemandSummaryDialog.vue'
import type { DemandLedger, DemandSavedRecord, DemandSummary } from '../types/demand'
import { useManyibaoStore } from '../stores/manyibao'
import { demandApi, type DemandDelivery } from '../api/demand'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import { errorMessage } from '../api/errors'
import { groupDemand, selectedDemandGroups, type DemandGroup } from '../utils/demand'

const route = useRoute(), router = useRouter()
const showOrders = computed(() => route.query.view === 'fetch')
function selectPanel(orders: boolean) {
  if (showOrders.value !== orders) {
    void router.replace({ query: { ...route.query, view: orders ? 'fetch' : undefined } })
  }
}
const { accounts, selectedId: accountId, loading: accountLoading, error: accountError, managerOpen: accountManagerOpen } = storeToRefs(useManyibaoStore())
const loading = ref(false), error = ref('')
const rows = ref<DemandDelivery[]>([]), total = ref(0), loadedPage = ref(0)
const fetchedAt = ref(''), needsRefresh = ref(false)
const pendingPage = ref(0)
const initialReady = ref(false)
let lastTouchY = 0, touchStartedAtBottom = false, lastWheelAt = -Infinity
const month = ref<string | null>(null), search = ref('')
const selected = ref(new Set<string>())
const retained = ref<DemandGroup[]>([])
let requestedMonth: string | null = null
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
const visible = computed(() => {
  const query = search.value.trim().toLocaleLowerCase()
  return groups.value.filter(group => (!month.value || group.info.deliverDate.startsWith(month.value + '-'))
    && (!query || [group.orderNo, group.info.storeName,
      ...group.children.map(child => child.billNo)].join(' ').toLocaleLowerCase().includes(query)))
})
const hasFilters = computed(() => Boolean(month.value || search.value.trim()))
const selectedGroups = computed(() => selectedDemandGroups(groups.value, retained.value, selected.value))
const visibleSelected = computed(() => visible.value.filter(group => selected.value.has(group.key)).length)
const allSelected = computed(() => visible.value.length > 0 && visibleSelected.value === visible.value.length)
const hasMore = computed(() => rows.value.length < total.value)

function toggle(key: string) {
  const next = new Set(selected.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  selected.value = next
}
function selectVisible() {
  const next = new Set(selected.value), remove = allSelected.value
  for (const group of visible.value) {
    if (remove) next.delete(group.key)
    else next.add(group.key)
  }
  selected.value = next
}
function clearFilters() {
  month.value = null; search.value = ''
}
async function fetchPage(refresh = false, keepSelection = false) {
  const id = accountId.value
  if (!id || (!refresh && (loading.value || needsRefresh.value || !hasMore.value))) return
  controller.abort()
  controller = new AbortController()
  const signal = controller.signal, token = ++generation
  const requestMonth = month.value
  requestedMonth = requestMonth
  if (refresh) {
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
    const { data } = await demandApi.query(id, page, signal, requestMonth)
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
  if (!showOrders.value || accountManagerOpen.value || hasFilters.value || summaryVisible.value || !initialReady.value || loading.value || error.value || needsRefresh.value || !hasMore.value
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
  closeSummary()
  controller.abort(); generation++
  rows.value = []; total.value = 0; loadedPage.value = 0; fetchedAt.value = ''
  selected.value = new Set(); retained.value = []; loading.value = false; error.value = ''; needsRefresh.value = false
  initialReady.value = false; pendingPage.value = 0
  clearFilters()
  if (id) {
    void router.replace({ query: { ...route.query, accountId: id } })
    if (showOrders.value) void fetchPage(true)
  }
}
watch(accountId, changeAccount, { immediate: true })
watch(showOrders, orders => {
  if (orders && accountId.value && !loading.value && !loadedPage.value && !error.value) void fetchPage(true)
})
watch(month, value => {
  if (showOrders.value && accountId.value && value !== requestedMonth) void fetchPage(true, true)
})
onMounted(() => {
  window.addEventListener('wheel', onWheel, { passive: true })
  window.addEventListener('touchstart', onTouchStart, { passive: true })
  window.addEventListener('touchmove', onTouchMove, { passive: true })
})
onBeforeRouteLeave(() => {
  closeSummary()
  // 离开页面时取消仍在进行的列表请求。
  generation++; controller.abort()
  initialReady.value = false; pendingPage.value = 0; loading.value = false
})
onBeforeUnmount(() => {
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
      <DemandHistoryPanel v-if="!showOrders" :key="accountId" id="my-demand-panel" role="tabpanel" aria-labelledby="my-demand-tab"
        :account-id="accountId" @fetch-orders="selectPanel(true)" @open-record="openRecord" />
      <section v-else id="fetch-demand-panel" role="tabpanel" aria-labelledby="fetch-demand-tab"
        class="surface demand-panel store-order-panel" :aria-busy="loading">
        <div class="demand-filters">
          <div class="demand-filter-month">
            <label for="demand-month">配送月份</label>
            <ElDatePicker id="demand-month" v-model="month" type="month" popper-class="store-month-popper" value-format="YYYY-MM" format="YYYY年MM月" placeholder="选择配送月份" aria-label="配送月份" clearable />
          </div>
          <label class="demand-search">搜索<input v-model="search" type="search" placeholder="单号或门店" aria-label="搜索货单" /></label>
          <ElButton class="demand-reset" @click="clearFilters">重置筛选</ElButton>
        </div>
        <div class="demand-selection" aria-live="polite">
          <span>已选 <strong>{{ selectedGroups.length }}</strong> 张货单<span v-if="selectedGroups.length > visibleSelected">（{{ selectedGroups.length - visibleSelected }} 张在当前筛选外）</span></span>
          <ElButton text :disabled="!visible.length || loading || needsRefresh" @click="selectVisible">{{ allSelected ? '取消选择筛选结果' : '全选筛选结果' }}</ElButton>
          <ElButton text :disabled="!selected.size" @click="selected = new Set()">清空选择</ElButton>
          <ElButton type="primary" :disabled="!selected.size || needsRefresh" :loading="summaryLoading" @click="summarizeSelected">汇总所选货单</ElButton>
        </div>
        <div class="table-wrap mobile-record-scroll">
          <table class="data-table demand-table mobile-record-list" role="table" aria-label="要货货单">
            <thead role="rowgroup"><tr role="row">
              <th role="columnheader"><input type="checkbox" aria-label="全选当前筛选结果" :checked="allSelected" :indeterminate="visibleSelected > 0 && !allSelected" :disabled="!visible.length || loading || needsRefresh" @change="selectVisible" /></th>
              <th role="columnheader">货单号</th><th role="columnheader">配送日期</th><th role="columnheader">门店</th><th role="columnheader">货物明细</th>
            </tr></thead>
            <tbody role="rowgroup">
              <tr role="row" v-for="group in visible" :key="group.key" :class="{ 'demand-selected': selected.has(group.key) }">
                <td role="cell" data-mobile="select"><input type="checkbox" :aria-label="'选择货单 ' + group.orderNo + ' ' + group.info.id" :checked="selected.has(group.key)" :disabled="loading || needsRefresh" @change="toggle(group.key)" /></td>
                <td role="cell" class="demand-order" data-mobile="title">{{ group.orderNo }}</td>
                <td role="cell" data-mobile="field" data-label="配送日期">{{ group.info.deliverDate }}</td>
                <td role="cell" data-mobile="field" data-label="门店">{{ group.info.storeName }}</td>
                <td role="cell" data-mobile="actions"><ElButton text :disabled="needsRefresh || summaryLoading" :aria-label="'查看明细 ' + group.orderNo + ' ' + group.info.id" @click="summarize(group.children.map(child => child.id), group.orderNo + ' · 货物明细')">查看明细</ElButton></td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="!visible.length" class="demand-empty">{{ loading ? '正在获取最新货单…' : error && !loadedPage ? '获取失败，请刷新页面重试。' : groups.length ? '没有符合筛选条件的货单。可重置筛选或继续加载。' : '当前账号暂无货单。' }}</p>
        <div :class="{ 'demand-load-active': loading || error || needsRefresh || loadedPage }" class="demand-load-state" data-testid="demand-load-state" role="status" aria-live="polite">
          <template v-if="loading">正在获取第 {{ pendingPage || 1 }} 页货单…</template>
          <template v-else-if="needsRefresh">货单列表发生变化，请刷新后继续。</template>
          <template v-else-if="error">加载已暂停，请重试或刷新。</template>

          <template v-else-if="loadedPage && !hasMore">已加载全部货单。</template>
          <template v-else-if="loadedPage && !hasFilters">向下滚动加载下一页</template>
          <ElButton v-if="hasFilters && loadedPage && hasMore && !error && !needsRefresh" :disabled="loading || summaryVisible" :loading="loading" @click="fetchPage()">加载下一页</ElButton>
          <ElButton v-if="error && loadedPage && hasMore && !needsRefresh" :loading="loading" @click="fetchPage()">重试加载</ElButton>
        </div>
        <small class="demand-loaded-count">已获取 {{ rows.length }} / {{ total }} 张货单，当前显示 {{ visible.length }} 张。</small>
      </section>
    </template>
    <DemandSummaryDialog :account-id="accountId" :open="summaryVisible" :title="summaryTitle" :summary="summary"
      :saved-ledger="savedLedger" :ledger-receipt="ledgerReceipt" :from-history="Boolean(activeRecord)"
      :loading="summaryLoading" :error="summaryError" @close="closeSummary" @retry="retrySummary" />
  </AppShell>
</template>

<style scoped>
input:not([type='checkbox']) { border: 1px solid #cbd9cf; border-radius: 7px; background: white; color: #294538; padding: 10px 12px; min-height: 40px; font: inherit; }
input:focus-visible, button:focus-visible { outline: 2px solid #589d7b; outline-offset: 2px; }
.demand-panel { overflow: hidden; padding: 0; }
.demand-filters { display:grid; grid-template-columns:240px minmax(0,1fr) auto; align-items:end; gap:20px; padding:24px; }
.demand-filters label { display: flex; flex-direction: column; gap: 8px; font-size: 13px; color: #617469; }
.demand-filter-month { display:flex; flex-direction:column; gap:8px; min-width:0; }
.demand-filter-month :deep(.el-date-editor.el-input) { width:100%; height:42px; }
.demand-filter-month :deep(.el-input__wrapper) { border-radius:7px; }
.demand-reset { height:42px; }
.demand-search { min-width:0; }
.demand-search input { width:100%; height:42px; }
.demand-selection { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; padding: 12px 24px; border-top: 1px solid #e2e9e4; background: #f5f8f5; font-size: 14px; }
.demand-selection > span { margin-right: auto; }
.table-wrap { overflow: auto; }
.demand-table { width: 100%; border-collapse: collapse; min-width: 620px; }
.demand-table th, .demand-table td { padding: 16px 14px; text-align: left; border-bottom: 1px solid #e7ede8; }
.demand-table th { background: #fafbf9; color: #687d70; font-size: 13px; font-weight: 500; }
.demand-table td { font-size: 14px; }
.demand-table th:first-child { width: 48px; }
.demand-table :is(th, td):is(:nth-child(1), :nth-child(3)) { text-align: center; }
.demand-table :is(th, td):last-child { text-align: right; padding-right: 24px; }
.demand-table th { white-space: nowrap; }
.demand-table :is(th, td):is(:nth-child(3), :nth-child(4), :last-child) { white-space: nowrap; }
.demand-selection > .el-button { margin-left: 0; }
input[type='checkbox'] { width: 17px; height: 17px; accent-color: #2f7357; cursor: pointer; }
.demand-selected { background: #edf6ef; }
.demand-order { font-weight: 600; overflow-wrap: anywhere; max-width: 260px; }
.demand-table .demand-empty, .demand-empty { text-align: center; padding: 52px 24px; color: #718177; }
.demand-footer { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; padding: 20px 24px; font-size: 13px; }
.demand-load-state { min-height: 1px; text-align: center; color: #617469; font-size: 13px; }
.demand-load-active { padding: 18px 24px; border-top: 1px solid #e7ede8; }
.demand-loaded-count { display: block; padding: 14px 24px 20px; color: #73867a; text-align: right; line-height: 1.6; }
.demand-footer p { margin: 0 0 7px; }
.demand-footer .muted { font-size: 12px; }
</style>
