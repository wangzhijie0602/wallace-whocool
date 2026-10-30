<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElDatePicker, ElPagination } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import ManyibaoAccountDialog from '../components/ManyibaoAccountDialog.vue'
import SalesSummaryDialog from '../components/SalesSummaryDialog.vue'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'
import { salesApi, type SalesReport, type SalesRecord } from '../api/sales'
import { errorMessage } from '../api/errors'

const route = useRoute(), router = useRouter()
const accounts = ref<ManyibaoAccount[]>([]), accountId = ref<number>()
const accountLoading = ref(true), loading = ref(false), accountManagerOpen = ref(false)
const error = ref(''), report = ref<SalesReport | null>(null)
const records = ref<SalesRecord[]>([]), recordTotal = ref(0), recordPage = ref(1), recordsLoading = ref(false), recordsError = ref('')
const dialogOpen = ref(false), detailLoading = ref(false), detailError = ref('')
let listController: AbortController | undefined, listGeneration = 0
let detailController: AbortController | undefined, detailGeneration = 0, detailId = ''
function closeDialog() {
  detailGeneration++; detailController?.abort(); dialogOpen.value = false; detailLoading.value = false; detailError.value = ''; report.value = null
}
async function loadRecords(page = recordPage.value) {
  const id = accountId.value
  listController?.abort(); const token = ++listGeneration
  if (!id) { recordsLoading.value = false; return }
  listController = new AbortController(); recordsLoading.value = true; recordsError.value = ''
  try {
    const { data } = await salesApi.list(id, page, listController.signal)
    if (alive && token === listGeneration) { records.value = data.items; recordTotal.value = data.total; recordPage.value = page }
  } catch (cause) { if (alive && token === listGeneration) recordsError.value = errorMessage(cause) }
  finally { if (alive && token === listGeneration) recordsLoading.value = false }
}
async function openRecord(id: string) {
  const account = accountId.value
  if (!account) return
  closeDialog(); detailId = id; dialogOpen.value = true; detailLoading.value = true
  detailController = new AbortController(); const token = detailGeneration
  try {
    const { data } = await salesApi.get(account, id, detailController.signal)
    if (alive && token === detailGeneration) report.value = data
  } catch (cause) { if (alive && token === detailGeneration) detailError.value = errorMessage(cause) }
  finally { if (alive && token === detailGeneration) detailLoading.value = false }
}
const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date())
const range = ref<[string, string] | null>([today.slice(0, 7) + '-01', today])
let controller: AbortController | undefined, generation = 0, alive = true
function clearResult() {
  generation++; controller?.abort(); loading.value = false; error.value = ''; closeDialog()
}
watch(range, clearResult, { deep: true, flush: 'sync' })
watch(accountId, () => {
  clearResult(); records.value = []; recordTotal.value = 0; recordPage.value = 1
  void loadRecords(1)
}, { flush: 'sync' })
watch(() => route.query.accountId, value => {
  const id = Number(value)
  accountId.value = accounts.value.some(account => account.id === id) ? id : undefined
})
async function loadAccounts() {
  clearResult(); accountLoading.value = true
  try {
    const result: ManyibaoAccount[] = []
    for (let page = 1; ; page++) {
      const { data } = await manyibaoApi.list(page, '')
      if (!alive) return
      result.push(...data.items)
      if (result.length >= data.total || !data.items.length) break
    }
    accounts.value = result
    const requested = Number(route.query.accountId)
    accountId.value = result.some(account => account.id === requested) ? requested : result.length === 1 ? result[0]!.id : undefined
    if (route.query.accountId && !accountId.value) error.value = '该满意堡账号不存在或无权访问，请重新选择。'
  } catch (cause) { if (alive) error.value = errorMessage(cause) }
  finally { if (alive) accountLoading.value = false }
}
function choose(event: Event) {
  accountId.value = Number((event.target as HTMLSelectElement).value) || undefined
  void router.replace({ query: { ...route.query, accountId: accountId.value ? String(accountId.value) : undefined } })
}
async function fetchSales() {
  if (!accountId.value || loading.value) return
  clearResult()
  if (!range.value || range.value.length !== 2 || range.value[0] > range.value[1]) {
    error.value = '请选择有效的开始日期和结束日期。'; return
  }
  const id = accountId.value, [start, end] = range.value, token = generation
  controller = new AbortController(); loading.value = true
  try {
    const { data } = await salesApi.query(id, start, end, controller.signal)
    if (alive && token === generation) {
      report.value = data; detailId = data.record.id; dialogOpen.value = true
      void loadRecords(1)
    }
  } catch (cause) { if (alive && token === generation) error.value = errorMessage(cause) }
  finally { if (alive && token === generation) loading.value = false }
}
function fetchedTime(value: string) {
  return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium' }).format(new Date(value))
}
onMounted(loadAccounts)
onBeforeUnmount(() => { alive = false; clearResult(); listGeneration++; listController?.abort() })
</script>

<template>
  <AppShell wide>
    <ManyibaoAccountDialog v-model="accountManagerOpen" @changed="loadAccounts" />
    <section class="surface inventory-store-bar demand-account-bar">
      <label for="sales-account" class="inventory-account-label">门店
        <select id="sales-account" aria-label="门店" :value="accountId || ''" :disabled="accountLoading" @change="choose">
          <option value="">{{ accountLoading ? '正在加载门店…' : '请选择门店' }}</option>
          <option v-for="account in accounts" :key="account.id" :value="account.id">{{ account.storeName || account.remark || account.username }} · {{ account.username }}</option>
        </select>
      </label>
      <ElButton class="inventory-manage-accounts" @click="accountManagerOpen = true">管理账号</ElButton>
    </section>
    <section class="surface demand-panel sales-panel" :aria-busy="loading">
      <div><p class="eyebrow">门店经营</p><h1>销售</h1><p class="description">选择日期范围，获取该时段的菜品销量。</p></div>
      <div class="sales-controls">
        <div class="sales-range"><span id="sales-range-label">销售日期</span>
          <ElDatePicker v-model="range" type="daterange" value-format="YYYY-MM-DD" format="YYYY年MM月DD日" range-separator="至"
            start-placeholder="开始日期" end-placeholder="结束日期"
            aria-labelledby="sales-range-label" :disabled-date="(date: Date) => date.getFullYear() < 2000 || date.getFullYear() > 2099" />
        </div>
        <ElButton type="primary" :loading="loading" :disabled="!accountId || accountLoading || !range" @click="fetchSales">获取销售</ElButton>
      </div>
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon class="page-alert" />
      <p v-if="accountLoading" class="description" role="status">正在加载门店…</p>
      <p v-else-if="!accounts.length" class="description">请先添加满意堡账号，再获取销售。<ElButton link type="primary" @click="accountManagerOpen = true">添加账号 →</ElButton></p>
      <p v-else-if="!accountId" class="description">请选择要查询的门店。</p>
      <p v-else-if="loading" class="description" role="status">正在获取销售，请稍候…</p>
      <div class="sales-record-header"><h2>我的销售</h2><ElButton :disabled="!accountId" :loading="recordsLoading" @click="loadRecords()">刷新记录</ElButton></div>
      <ElAlert v-if="recordsError" :title="recordsError" type="error" :closable="false" show-icon />
      <div v-if="records.length" class="table-wrap" :aria-busy="recordsLoading">
        <table class="data-table" aria-label="我的销售">
          <thead><tr><th>销售日期范围</th><th>获取时间</th><th>销售明细</th><th>操作</th></tr></thead>
          <tbody><tr v-for="item in records" :key="item.id"><td>{{ item.startDate }} 至 {{ item.endDate }}</td><td>{{ fetchedTime(item.fetchedAt) }}</td><td>{{ item.lineCount }} 条</td><td><ElButton text :aria-label="`查看销售 ${item.id}`" @click="openRecord(item.id)">查看明细</ElButton></td></tr></tbody>
        </table>
      </div>
      <p v-else-if="accountId && !recordsLoading && !recordsError" class="sales-empty">暂无销售记录，选择日期后点击“获取销售”。</p>
      <p v-if="recordsLoading && !records.length" role="status">正在读取销售记录…</p>
      <ElPagination v-if="recordTotal > 10" layout="prev, pager, next" :total="recordTotal" :page-size="10" :current-page="recordPage" :disabled="recordsLoading" @current-change="page => loadRecords(page)" />
    </section>
    <SalesSummaryDialog :open="dialogOpen" :report="report" :loading="detailLoading" :error="detailError" @close="closeDialog" @retry="openRecord(detailId)" />
  </AppShell>
</template>

<style scoped>
.demand-account-bar { margin-bottom: 22px; flex-wrap: wrap; }
.sales-panel { display: grid; gap: 24px; min-width: 0; }
.sales-panel > p { margin: 0; }
.table-wrap { overflow-x: auto; min-width: 0; border: 1px solid #e7ede8; border-radius: 8px; }
.data-table { width: 100%; min-width: 680px; border-collapse: collapse; }
.data-table th, .data-table td { padding: 16px 18px; text-align: left; border-bottom: 1px solid #e7ede8; font-size: 14px; white-space: nowrap; }
.data-table th { background: #fafbf9; color: #687d70; font-size: 13px; font-weight: 500; }
.data-table tr:last-child td { border-bottom: 0; }
.data-table :is(th, td):first-child { width: 24%; }
.data-table :is(th, td):last-child { text-align: right; font-variant-numeric: tabular-nums; }
.data-table td:nth-child(2) { overflow-wrap: anywhere; }
.data-table tbody tr:hover { background: #f5f8f5; }
.sales-record-header { display:flex; justify-content:space-between; align-items:center; gap:12px; }
.sales-record-header h2 { margin:0; font-size:20px; }
.sales-panel h1 { margin: 0 0 8px; }
.sales-controls { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 16px; }
.sales-range { display: grid; gap: 8px; min-width: 0; max-width: 100%; }
.sales-range > span { font-size: 14px; }
.sales-empty { padding: 32px 0; text-align: center; color: var(--text-secondary, #64748b); }
@media (max-width: 600px) {
  .sales-range { width: 100%; }
  .sales-range :deep(.el-date-editor) { width: 100%; box-sizing: border-box; }
}
</style>
