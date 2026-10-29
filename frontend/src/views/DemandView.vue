<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElDatePicker, ElTag } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import DemandSummaryDialog from '../components/DemandSummaryDialog.vue'
import ManyibaoAccountDialog from '../components/ManyibaoAccountDialog.vue'
import type { DemandSummary } from '../types/demand'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'
import { demandApi, type DemandDelivery } from '../api/demand'
import { errorMessage } from '../api/errors'
import { groupDemand, type DemandFormat } from '../utils/demand'

const route = useRoute(), router = useRouter()
const accountManagerOpen = ref(false)
const accounts = ref<ManyibaoAccount[]>([]), accountId = ref<number>()
const accountLoading = ref(true), loading = ref(false), error = ref('')
const rows = ref<DemandDelivery[]>([]), total = ref(0), loadedPage = ref(0)
const fetchedAt = ref(''), needsRefresh = ref(false)
const loadTrigger = ref<HTMLElement | null>(null), pendingPage = ref(0)
const initialReady = ref(false)
const initialPages = 3
let lastScrollY = 0, lastTouchY = 0
const month = ref<string | null>(null), search = ref('')
const selected = ref(new Set<string>())
const summaryVisible = ref(false), summaryLoading = ref(false), summaryError = ref(''), summaryTitle = ref('货物汇总')
const summary = ref<DemandSummary | null>(null)
let summaryController = new AbortController(), summaryGeneration = 0, summaryIds: string[] = []
function closeSummary() {
  summaryVisible.value = false; summaryController.abort(); summaryGeneration++
  summaryLoading.value = false; summaryError.value = ''; summary.value = null
}
async function summarize(ids: string[], title = '货物汇总') {
  const id = accountId.value
  if (!id || !ids.length) return
  closeSummary()
  summaryController = new AbortController()
  const token = ++summaryGeneration
  summaryIds = [...new Set(ids)]; summaryTitle.value = title
  summaryVisible.value = true; summaryLoading.value = true
  try {
    const { data } = await demandApi.summary(id, summaryIds, summaryController.signal)
    if (alive && token === summaryGeneration && accountId.value === id) summary.value = data
  } catch (cause) {
    if (alive && token === summaryGeneration) summaryError.value = errorMessage(cause)
  } finally {
    if (alive && token === summaryGeneration) summaryLoading.value = false
  }
}
function summarizeSelected() { void summarize(selectedGroups.value.flatMap(group => group.children.map(child => child.id))) }
function retrySummary() { void summarize(summaryIds, summaryTitle.value) }

let generation = 0, alive = true, controller = new AbortController()
const groups = computed(() => groupDemand(rows.value))
const visible = computed(() => {
  const query = search.value.trim().toLocaleLowerCase()
  return groups.value.filter(group => (!month.value || group.info.deliverDate.startsWith(month.value + '-'))
    && (!query || [group.orderNo, group.info.storeName, group.info.supplierName,
      ...group.children.map(child => child.billNo)].join(' ').toLocaleLowerCase().includes(query)))
})
const hasFilters = computed(() => Boolean(month.value || search.value.trim()))
const selectedGroups = computed(() => groups.value.filter(group => selected.value.has(group.key)))
const selectedDeliveries = computed(() => selectedGroups.value.reduce((count, group) => count + group.children.length, 0))
const visibleSelected = computed(() => visible.value.filter(group => selected.value.has(group.key)).length)
const allSelected = computed(() => visible.value.length > 0 && visibleSelected.value === visible.value.length)
const hasMore = computed(() => rows.value.length < total.value)
const formatLabel = (value: DemandFormat) => value === 'merged' ? '合并要货' : '逐条配送'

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
async function fetchPage(refresh = false) {
  const id = accountId.value
  if (!id || (!refresh && (loading.value || needsRefresh.value || !hasMore.value))) return
  controller.abort()
  controller = new AbortController()
  const signal = controller.signal, token = ++generation
  if (refresh) {
    rows.value = []; total.value = 0; loadedPage.value = 0
    selected.value = new Set(); fetchedAt.value = ''; needsRefresh.value = false
    initialReady.value = false
  }
  loading.value = true; error.value = ''
  try {
    // 初次及刷新最多取三页；分页请求严格串行，由后端统一随机间隔后发往满意堡。
    for (let index = 0; index < (refresh ? initialPages : 1); index++) {
      if (!alive || token !== generation || signal.aborted || accountId.value !== id) return
      const page = loadedPage.value + 1
      pendingPage.value = page
      const { data } = await demandApi.query(id, page, signal)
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
      if (!hasMore.value) break
    }
  } catch (cause) {
    if (alive && token === generation) error.value = needsRefresh.value
      ? '货单列表发生变化或分页不完整，请刷新后重新选择。' : errorMessage(cause)
  } finally {
    if (alive && token === generation) {
      await nextTick()
      if (alive && token === generation) {
        lastScrollY = window.scrollY
        pendingPage.value = 0; initialReady.value = true; loading.value = false
      }
    }
  }
}
function loadAtBottom() {
  if (accountManagerOpen.value || hasFilters.value || summaryVisible.value || !initialReady.value || loading.value || error.value || needsRefresh.value || !hasMore.value
    || document.visibilityState !== 'visible') return
  const target = loadTrigger.value
  if (target && target.getBoundingClientRect().top <= window.innerHeight + 24) void fetchPage()
}
function onScroll() {
  const position = window.scrollY
  if (position > lastScrollY) loadAtBottom()
  lastScrollY = position
}
function onWheel(event: WheelEvent) {
  // 已到最底部时继续滚轮也能触发；不会因筛选或表格重排自动遍历全部页。
  if (event.deltaY > 0) loadAtBottom()
}
function onTouchStart(event: TouchEvent) { lastTouchY = event.touches[0]?.clientY ?? 0 }
function onTouchMove(event: TouchEvent) {
  const position = event.touches[0]?.clientY ?? lastTouchY
  if (position < lastTouchY) loadAtBottom()
  lastTouchY = position
}
function changeAccount(id?: number) {
  if (accountId.value === id) return
  closeSummary()
  controller.abort(); generation++
  accountId.value = id
  rows.value = []; total.value = 0; loadedPage.value = 0; fetchedAt.value = ''
  selected.value = new Set(); loading.value = false; error.value = ''; needsRefresh.value = false
  initialReady.value = false; pendingPage.value = 0
  clearFilters()
  if (id) void fetchPage(true)
}
async function choose(event: Event) {
  const id = Number((event.target as HTMLSelectElement).value) || undefined
  changeAccount(id)
  await router.replace({ query: id ? { accountId: id } : {} })
}
watch(() => route.query.accountId, value => {
  if (accountLoading.value) return
  const id = Number(value)
  changeAccount(accounts.value.some(account => account.id === id) ? id : undefined)
})
let accountRequest = 0
async function loadAccounts() {
  const request = ++accountRequest
  accountLoading.value = true
  try {
    const all: ManyibaoAccount[] = []
    let page = 1, count = 0
    do {
      const { data } = await manyibaoApi.list(page++, '')
      if (!alive || request !== accountRequest) return
      all.push(...data.items); count = data.total
      if (!data.items.length) break
    } while (all.length < count)
    accounts.value = all
    const previous = accountId.value
    const requested = previous ?? Number(route.query.accountId)
    const first = all.find(account => account.id === requested) || (previous || !route.query.accountId ? all[0] : undefined)
    accountLoading.value = false
    if (first) {
      changeAccount(first.id)
      if (Number(route.query.accountId) !== first.id) await router.replace({ query: { accountId: first.id } })
    } else {
      changeAccount(undefined)
      if (previous) await router.replace({ query: {} })
      else if (route.query.accountId) error.value = '该满意堡账号不存在或无权访问，请重新选择。'
    }
  } catch (cause) {
    if (alive && request === accountRequest) error.value = errorMessage(cause)
  } finally {
    if (alive && request === accountRequest) accountLoading.value = false
  }
}
onMounted(() => {
  lastScrollY = window.scrollY
  window.addEventListener('scroll', onScroll, { passive: true })
  window.addEventListener('wheel', onWheel, { passive: true })
  window.addEventListener('touchstart', onTouchStart, { passive: true })
  window.addEventListener('touchmove', onTouchMove, { passive: true })
  void loadAccounts()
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
  window.removeEventListener('scroll', onScroll)
  window.removeEventListener('wheel', onWheel)
  window.removeEventListener('touchstart', onTouchStart)
  window.removeEventListener('touchmove', onTouchMove)
})
</script>

<template>
  <AppShell wide>
    <ManyibaoAccountDialog v-model="accountManagerOpen" @changed="loadAccounts" />
    <section class="surface inventory-store-bar demand-account-bar">
      <label for="demand-account" class="inventory-account-label">门店
      <select id="demand-account" aria-label="门店" :value="accountId || ''" :disabled="accountLoading" @change="choose">
        <option value="">{{ accountLoading ? '正在加载门店…' : '请选择门店' }}</option>
        <option v-for="account in accounts" :key="account.id" :value="account.id">
          {{ account.storeName || account.remark || account.username }} · {{ account.username }}
        </option>
      </select>
      </label>
      <ElButton class="inventory-manage-accounts" @click="accountManagerOpen = true">管理账号</ElButton>
    </section>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon class="page-alert" />
    <section v-if="!accountLoading && !accounts.length && !error" class="surface demand-empty">
      请先添加满意堡账号，再获取货单。
      <ElButton link type="primary" @click="accountManagerOpen = true">添加账号 →</ElButton>
    </section>
    <template v-if="accountId">
      <section class="surface demand-panel" :aria-busy="loading">
        <div class="demand-filters">
          <div class="demand-filter-month">
            <label for="demand-month">配送月份</label>
            <ElDatePicker id="demand-month" v-model="month" type="month" value-format="YYYY-MM" format="YYYY年MM月" placeholder="选择配送月份" aria-label="配送月份" clearable />
          </div>
          <label class="demand-search">搜索<input v-model="search" type="search" placeholder="单号、门店或供应商" aria-label="搜索货单" /></label>
          <ElButton class="demand-reset" @click="clearFilters">重置筛选</ElButton>
        </div>
        <div class="demand-selection" aria-live="polite">
          <span>已选 <strong>{{ selectedGroups.length }}</strong> 张货单，包含 <strong>{{ selectedDeliveries }}</strong> 张配送单<span v-if="selectedGroups.length > visibleSelected">（{{ selectedGroups.length - visibleSelected }} 张在当前筛选外）</span></span>
          <ElButton text :disabled="!visible.length || loading || needsRefresh" @click="selectVisible">{{ allSelected ? '取消选择筛选结果' : '全选筛选结果' }}</ElButton>
          <ElButton text :disabled="!selected.size" @click="selected = new Set()">清空选择</ElButton>
          <ElButton type="primary" :disabled="!selected.size || needsRefresh" :loading="summaryLoading" @click="summarizeSelected">汇总所选货单</ElButton>
        </div>
        <div class="table-wrap">
          <table class="data-table demand-table">
            <thead><tr>
              <th><input type="checkbox" aria-label="全选当前筛选结果" :checked="allSelected" :indeterminate="visibleSelected > 0 && !allSelected" :disabled="!visible.length || loading || needsRefresh" @change="selectVisible" /></th>
              <th>要货单号 / 配送单号</th><th>配送日期</th><th>门店</th><th>供应商</th><th>单据类型</th><th>配送单</th><th>货物明细</th>
            </tr></thead>
            <tbody>
              <tr v-for="group in visible" :key="group.key" :class="{ 'demand-selected': selected.has(group.key) }">
                <td><input type="checkbox" :aria-label="'选择货单 ' + group.orderNo + ' ' + group.info.id" :checked="selected.has(group.key)" :disabled="loading || needsRefresh" @change="toggle(group.key)" /></td>
                <td class="demand-order">{{ group.orderNo }}</td><td>{{ group.info.deliverDate }}</td><td>{{ group.info.storeName }}</td><td>{{ group.info.supplierName || '未标注' }}</td>
                <td><ElTag :type="group.format === 'merged' ? 'success' : 'info'" effect="plain">{{ formatLabel(group.format) }}</ElTag></td>
                <td><details><summary>{{ group.children.length }} 张</summary><ul><li v-for="child in group.children" :key="child.id">{{ child.billNo || child.id }}</li></ul></details></td>
                <td><ElButton text :disabled="needsRefresh || summaryLoading" :aria-label="'查看明细 ' + group.orderNo + ' ' + group.info.id" @click="summarize(group.children.map(child => child.id), group.orderNo + ' · 货物明细')">查看明细</ElButton></td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="!visible.length" class="demand-empty">{{ loading ? '正在获取最新货单…' : error && !loadedPage ? '获取失败，请刷新页面重试。' : groups.length ? '没有符合筛选条件的货单。可重置筛选或继续加载。' : '当前账号暂无货单。' }}</p>
        <div ref="loadTrigger" :class="{ 'demand-load-active': loading || error || needsRefresh || (loadedPage && (!hasMore || hasFilters)) }" class="demand-load-state" data-testid="demand-load-state" role="status" aria-live="polite">
          <template v-if="loading">正在获取第 {{ pendingPage || 1 }} 页货单…</template>
          <template v-else-if="needsRefresh">货单列表发生变化，请刷新后继续。</template>
          <template v-else-if="error">加载已暂停，请重试或刷新。</template>

          <template v-else-if="loadedPage && !hasMore">已加载全部货单。</template>
          <ElButton v-if="hasFilters && loadedPage && hasMore && !error && !needsRefresh" :disabled="loading || summaryVisible" :loading="loading" @click="fetchPage()">加载下一页</ElButton>
          <ElButton v-if="error && loadedPage && hasMore && !needsRefresh" :loading="loading" @click="fetchPage()">重试加载</ElButton>
        </div>
        <small class="demand-loaded-count">已获取 {{ rows.length }} / {{ total }} 张配送单，归类为 {{ groups.length }} 张货单；当前显示 {{ visible.length }} 张。</small>
      </section>
    </template>
    <DemandSummaryDialog :account-id="accountId" :open="summaryVisible" :title="summaryTitle" :summary="summary" :loading="summaryLoading" :error="summaryError" @close="closeSummary" @retry="retrySummary" />
  </AppShell>
</template>

<style scoped>
.demand-account-bar { flex-wrap: wrap; margin-bottom: 22px; }
.demand-account-bar > .el-button { margin-left: 0; }
select, input:not([type='checkbox']) { border: 1px solid #cbd9cf; border-radius: 7px; background: white; color: #294538; padding: 10px 12px; min-height: 40px; font: inherit; }
select:focus-visible, input:focus-visible, button:focus-visible { outline: 2px solid #589d7b; outline-offset: 2px; }
#demand-account { width: 100%; min-width: 0; height: 42px; }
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
.demand-table { width: 100%; border-collapse: collapse; min-width: 1030px; }
.demand-table th, .demand-table td { padding: 16px 14px; text-align: left; border-bottom: 1px solid #e7ede8; }
.demand-table th { background: #fafbf9; color: #687d70; font-size: 13px; font-weight: 500; }
.demand-table td { font-size: 14px; }
.demand-table th:first-child { width: 48px; }
.demand-table :is(th, td):is(:nth-child(1), :nth-child(3), :nth-child(4), :nth-child(6), :nth-child(7)) { text-align: center; }
.demand-table :is(th, td):last-child { text-align: right; padding-right: 24px; }
.demand-table th { white-space: nowrap; }
.demand-table :is(th, td):is(:nth-child(3), :nth-child(4), :nth-child(6), :nth-child(8)) { white-space: nowrap; }
.demand-table details { position: relative; display: inline-block; text-align: left; }
.demand-table details[open] ul { min-width: 180px; }
.demand-selection > .el-button { margin-left: 0; }
input[type='checkbox'] { width: 17px; height: 17px; accent-color: #2f7357; cursor: pointer; }
.demand-selected { background: #edf6ef; }
.demand-order { font-weight: 600; overflow-wrap: anywhere; max-width: 260px; }
.demand-table summary { white-space: nowrap; cursor: pointer; color: #2c7457; }
.demand-table ul { padding-left: 18px; font-size: 12px; line-height: 1.9; overflow-wrap: anywhere; }
.demand-table .demand-empty, .demand-empty { text-align: center; padding: 52px 24px; color: #718177; }
.demand-footer { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; padding: 20px 24px; font-size: 13px; }
.demand-load-state { min-height: 1px; text-align: center; color: #617469; font-size: 13px; }
.demand-load-active { padding: 18px 24px; border-top: 1px solid #e7ede8; }
.demand-loaded-count { display: block; padding: 14px 24px 20px; color: #73867a; text-align: right; line-height: 1.6; }
.demand-footer p { margin: 0 0 7px; }
.demand-footer .muted { font-size: 12px; }
@media (max-width: 760px) {
  .demand-filters { grid-template-columns:minmax(0,1fr) auto; gap:16px 12px; }
  .demand-filter-month { grid-column:1 / -1; }
}
</style>
