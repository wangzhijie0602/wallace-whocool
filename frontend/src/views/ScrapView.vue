<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { storeToRefs } from 'pinia'
import { ElAlert, ElButton, ElDatePicker } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import ScrapSummaryDialog from '../components/ScrapSummaryDialog.vue'
import type { ScrapSummary } from '../types/scrap'
import { useManyibaoStore } from '../stores/manyibao'
import { scrapApi } from '../api/scrap'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import type { ScrapBill } from '../types/scrap'
import { formatAmount } from '../utils/demand-price'
import { useAuthStore } from '../stores/auth'
import { viewUnitPricePermission } from '../utils/roles'
import { scrapAwaitingAmounts, scrapStatus } from '../utils/scrap'
import { errorMessage } from '../api/errors'

const route = useRoute(), router = useRouter()
const { accounts, selectedId: accountId, loading: accountLoading, error: accountError, managerOpen: accountManagerOpen } = storeToRefs(useManyibaoStore())
const loading = ref(false), error = ref('')
const auth = useAuthStore()
const showPrices = computed(() => auth.can(viewUnitPricePermission))
const rows = ref<ScrapBill[]>([]), total = ref(0), loadedPage = ref(0)
const needsRefresh = ref(false)
const pendingPage = ref(0)
const initialReady = ref(false)
const monthStart = ref('')
let lastTouchY = 0, touchStartedAtBottom = false, lastWheelAt = -Infinity
const month = ref<string | null>(null), search = ref('')
const selected = ref(new Set<string>())
const summaryVisible = ref(false), summaryLoading = ref(false), summaryError = ref(''), summaryTitle = ref('报废汇总')
const summary = ref<ScrapSummary | null>(null)
let summaryController = new AbortController(), summaryGeneration = 0, summaryIds: string[] = []
function closeSummary() {
  summaryVisible.value = false; summaryController.abort(); summaryGeneration++
  summaryLoading.value = false; summaryError.value = ''; summary.value = null
}
async function summarize(ids: string[], title = '报废汇总') {
  const id = accountId.value
  if (!id || !ids.length) return
  closeSummary()
  summaryController = new AbortController()
  const token = ++summaryGeneration
  summaryIds = [...new Set(ids)]; summaryTitle.value = title
  summaryVisible.value = true; summaryLoading.value = true
  const signal = summaryController.signal
  try {
    const response = await scrapApi.summary(id, summaryIds, signal)
    if (alive && token === summaryGeneration && accountId.value === id) {
      summary.value = response.data
      acknowledgeViewed(response, signal)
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
function summarizeSelected() { void summarize(selectedBills.value.map(bill => bill.id)) }
function retrySummary() { void summarize(summaryIds, summaryTitle.value) }

let generation = 0, alive = true, controller = new AbortController()
const bills = computed(() => [...rows.value].sort((a, b) => b.billDate.localeCompare(a.billDate) || b.id.localeCompare(a.id)))
const visible = computed(() => {
  const query = search.value.trim().toLocaleLowerCase()
  return bills.value.filter(bill => (!month.value || bill.billDate.startsWith(month.value + '-'))
    && (!query || [bill.billNo, bill.storeName, bill.reason].join(' ').toLocaleLowerCase().includes(query)))
})
const hasFilters = computed(() => Boolean(month.value || search.value.trim()))
const selectedBills = computed(() => bills.value.filter(bill => selected.value.has(bill.id)))
const visibleSelected = computed(() => visible.value.filter(bill => selected.value.has(bill.id)).length)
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
  for (const bill of visible.value) {
    if (remove) next.delete(bill.id)
    else next.add(bill.id)
  }
  selected.value = next
}
function clearFilters() {
  month.value = null; search.value = ''
}
async function fetchPage(refresh = false) {
  const id = accountId.value
  if (!id || (!refresh && (loading.value || needsRefresh.value || !hasMore.value))) return
  controller.abort()
  controller = new AbortController()
  const signal = controller.signal, token = ++generation
  if (refresh) {
    closeSummary()
    rows.value = []; total.value = 0; loadedPage.value = 0
    selected.value = new Set(); needsRefresh.value = false
    initialReady.value = false
    const parts = new Intl.DateTimeFormat('en-CA', {
      timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit',
    }).formatToParts(new Date())
    monthStart.value = `${parts.find(part => part.type === 'year')!.value}-${parts.find(part => part.type === 'month')!.value}-01`
  }
  loading.value = true; error.value = ''
  try {
    // 初次最多连续加载5页，跨月或末页提前停止；后续由用户逐页加载。
    do {
      if (!alive || token !== generation || signal.aborted || accountId.value !== id) return
      const page = loadedPage.value + 1
      pendingPage.value = page
      const { data } = await scrapApi.query(id, page, signal)
      if (!alive || token !== generation || signal.aborted || accountId.value !== id) return
      const known = new Set(rows.value.map(row => row.id))
      if (data.page !== page || data.size !== 10 || data.total < 0
        || data.items.length !== Math.min(10, Math.max(0, data.total - (page - 1) * 10))
        || (loadedPage.value > 0 && total.value !== data.total)
        || data.items.some(row => { if (known.has(row.id)) return true; known.add(row.id); return false })) {
        needsRefresh.value = true
        throw new Error('报废单列表发生变化或分页不完整，请刷新后重新选择。')
      }
      rows.value = [...rows.value, ...data.items]
      total.value = data.total; loadedPage.value = page
      if (!hasMore.value) break
    } while (refresh && loadedPage.value < 5 && !rows.value.some(row => row.billDate.slice(0, 10) < monthStart.value))
  } catch (cause) {
    if (alive && token === generation) error.value = needsRefresh.value
      ? '报废单列表发生变化或分页不完整，请刷新后重新选择。' : errorMessage(cause)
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
  if (accountManagerOpen.value || hasFilters.value || summaryVisible.value || !initialReady.value || loading.value || error.value || needsRefresh.value || !hasMore.value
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
  rows.value = []; total.value = 0; loadedPage.value = 0
  selected.value = new Set(); loading.value = false; error.value = ''; needsRefresh.value = false
  initialReady.value = false; pendingPage.value = 0
  clearFilters()
  if (id) {
    void router.replace({ query: { ...route.query, accountId: id } })
    void fetchPage(true)
  }
}
watch(accountId, changeAccount, { immediate: true })
onMounted(() => {
  window.addEventListener('wheel', onWheel, { passive: true })
  window.addEventListener('touchstart', onTouchStart, { passive: true })
  window.addEventListener('touchmove', onTouchMove, { passive: true })
})
onBeforeRouteLeave(() => {
  closeSummary()
  // 在下一页组件尚未加载完成前就取消，防止旧页面继续预取第二页。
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
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon class="page-alert" />
    <section v-if="!accountLoading && !accounts.length && !error && !accountError" class="surface demand-empty">
      请先添加满意堡账号，再获取报废单。
      <ElButton link type="primary" @click="accountManagerOpen = true">添加账号 →</ElButton>
    </section>
    <section v-if="accountId" class="surface demand-panel store-order-panel" :aria-busy="loading">
      <div class="demand-filters">
        <div class="demand-filter-month">
          <label for="scrap-month">报废月份</label>
          <ElDatePicker id="scrap-month" v-model="month" type="month" popper-class="store-month-popper" value-format="YYYY-MM" format="YYYY年MM月" placeholder="选择报废月份" aria-label="报废月份" clearable />
        </div>
        <label class="demand-search">搜索<input v-model="search" type="search" placeholder="单号、门店或报废原因" aria-label="搜索报废单" /></label>
        <ElButton class="demand-reset" @click="clearFilters">重置筛选</ElButton>
      </div>
      <div class="demand-selection" aria-live="polite">
        <span>已选 <strong>{{ selectedBills.length }}</strong> 张报废单<span v-if="selectedBills.length > visibleSelected">（{{ selectedBills.length - visibleSelected }} 张在当前筛选外）</span></span>
        <ElButton text :disabled="!visible.length || loading || needsRefresh" @click="selectVisible">{{ allSelected ? '取消选择筛选结果' : '全选筛选结果' }}</ElButton>
        <ElButton text :disabled="!selected.size" @click="selected = new Set()">清空选择</ElButton>
        <ElButton type="primary" :disabled="!selected.size || needsRefresh" :loading="summaryLoading" @click="summarizeSelected">汇总所选报废单</ElButton>
      </div>
      <div class="table-wrap mobile-record-scroll">
        <table class="data-table demand-table mobile-record-list" role="table" aria-label="报废单据">
          <thead role="rowgroup"><tr role="row">
            <th role="columnheader"><input type="checkbox" aria-label="全选当前筛选结果" :checked="allSelected" :indeterminate="visibleSelected > 0 && !allSelected" :disabled="!visible.length || loading || needsRefresh" @change="selectVisible" /></th>
            <th role="columnheader">报废单号</th><th role="columnheader">报废日期</th><th role="columnheader">门店</th><th role="columnheader">单据状态</th><th role="columnheader">报废原因</th><th role="columnheader" v-if="showPrices" class="amount-column">报废金额（元）</th><th role="columnheader">物料明细</th>
          </tr></thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="bill in visible" :key="bill.id" :class="{ 'demand-selected': selected.has(bill.id) }">
              <td role="cell" data-mobile="select"><input type="checkbox" :aria-label="'选择报废单 ' + bill.billNo + ' ' + bill.id" :checked="selected.has(bill.id)" :disabled="loading || needsRefresh" @change="toggle(bill.id)" /></td>
              <td role="cell" class="demand-order" data-mobile="title">{{ bill.billNo }}</td>
              <td role="cell" data-mobile="field" data-label="报废日期">{{ bill.billDate }}</td>
              <td role="cell" data-mobile="field" data-label="门店">{{ bill.storeName }}</td>
              <td role="cell" data-mobile="field" data-label="单据状态">{{ scrapStatus(bill.status) }}</td>
              <td role="cell" data-mobile="field" data-label="报废原因">{{ bill.reason || '未标注' }}</td>
              <td role="cell" v-if="showPrices" class="amount-column" data-mobile="field" data-label="报废金额（元）">{{ scrapAwaitingAmounts(bill.status) || bill.amount === null ? '-' : formatAmount(bill.amount) }}</td>
              <td role="cell" data-mobile="actions"><ElButton text :disabled="needsRefresh || summaryLoading" :aria-label="'查看明细 ' + bill.billNo + ' ' + bill.id" @click="summarize([bill.id], bill.billNo + ' · 报废明细')">查看明细</ElButton></td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="!visible.length" class="demand-empty">{{ loading ? '正在获取最新报废单…' : error && !loadedPage ? '获取失败，请重试。' : bills.length ? '没有符合筛选条件的报废单。可重置筛选或继续加载。' : '当前账号暂无报废单。' }}</p>
      <div :class="{ 'demand-load-active': loading || error || needsRefresh || loadedPage }" class="demand-load-state" data-testid="scrap-load-state" role="status" aria-live="polite">
        <template v-if="loading">正在获取第 {{ pendingPage || 1 }} 页报废单…</template>
        <template v-else-if="needsRefresh">报废单列表发生变化，请重新获取后继续。</template>
        <template v-else-if="error">加载已暂停，请重试。</template>
        <template v-else-if="loadedPage && !hasMore">已加载全部报废单。</template>
          <template v-else-if="loadedPage && !hasFilters">向下滚动加载下一页</template>
        <ElButton v-if="hasFilters && loadedPage && hasMore && !error && !needsRefresh" :disabled="loading || summaryVisible" @click="fetchPage()">加载下一页</ElButton>
        <ElButton v-if="!loading && (error || needsRefresh) && (!loadedPage || needsRefresh)" @click="fetchPage(true)">重新获取报废单</ElButton>
        <ElButton v-if="error && loadedPage && hasMore && !needsRefresh" :loading="loading" @click="fetchPage()">重试加载</ElButton>
      </div>
      <small class="demand-loaded-count">已获取 {{ rows.length }} / {{ total }} 张报废单；当前显示 {{ visible.length }} 张。</small>
    </section>
    <ScrapSummaryDialog :open="summaryVisible" :title="summaryTitle" :summary="summary" :loading="summaryLoading" :error="summaryError" @close="closeSummary" @retry="retrySummary" />
  </AppShell>
</template>

<style scoped>
input:not([type='checkbox']) { border: 1px solid #cbd9cf; border-radius: 7px; background: white; color: #294538; padding: 10px 12px; min-height: 40px; font: inherit; }
input:focus-visible, button:focus-visible { outline: 2px solid #589d7b; outline-offset: 2px; }
.demand-panel { margin-top: 24px; overflow: hidden; padding: 0; }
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
.demand-table { width: 100%; border-collapse: collapse; min-width: 1030px; }
.demand-table th, .demand-table td { padding: 16px 14px; text-align: left; border-bottom: 1px solid #e7ede8; }
.demand-table th { background: #fafbf9; color: #687d70; font-size: 13px; font-weight: 500; }
.demand-table td { font-size: 14px; }
.demand-table th:first-child { width: 48px; }
.demand-table :is(th, td):is(:nth-child(1), :nth-child(3), :nth-child(5)) { text-align: center; }
.demand-table .amount-column { text-align: right; font-variant-numeric: tabular-nums; }
.demand-table :is(th, td):last-child { text-align: right; padding-right: 24px; }
.demand-table th { white-space: nowrap; }
.demand-table :is(th, td):is(:nth-child(3), :nth-child(4), :nth-child(6), :nth-child(8)) { white-space: nowrap; }
.demand-selection > .el-button { margin-left: 0; }
input[type='checkbox'] { width: 17px; height: 17px; accent-color: #2f7357; cursor: pointer; }
.demand-selected { background: #edf6ef; }
.demand-order { font-weight: 600; overflow-wrap: anywhere; max-width: 260px; }
.demand-table .demand-empty, .demand-empty { text-align: center; padding: 52px 24px; color: #718177; }
.demand-load-state { min-height: 1px; text-align: center; color: #617469; font-size: 13px; }
.demand-load-active { padding: 18px 24px; border-top: 1px solid #e7ede8; }
.demand-loaded-count { display: block; padding: 14px 24px 20px; color: #73867a; text-align: right; line-height: 1.6; }
</style>
