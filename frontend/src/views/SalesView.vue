<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElDatePicker } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import ManyibaoAccountDialog from '../components/ManyibaoAccountDialog.vue'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'
import { salesApi, type SalesReport } from '../api/sales'
import { errorMessage } from '../api/errors'

const route = useRoute(), router = useRouter()
const accounts = ref<ManyibaoAccount[]>([]), accountId = ref<number>()
const accountLoading = ref(true), loading = ref(false), accountManagerOpen = ref(false)
const error = ref(''), report = ref<SalesReport | null>(null)
const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date())
const range = ref<[string, string] | null>([today.slice(0, 7) + '-01', today])
let controller: AbortController | undefined, generation = 0, alive = true
function clearResult() {
  generation++; controller?.abort(); loading.value = false; report.value = null; error.value = ''
}
watch([accountId, range], clearResult, { deep: true, flush: 'sync' })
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
    if (alive && token === generation) report.value = data
  } catch (cause) { if (alive && token === generation) error.value = errorMessage(cause) }
  finally { if (alive && token === generation) loading.value = false }
}
function fetchedTime(value: string) {
  return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium' }).format(new Date(value))
}
onMounted(loadAccounts)
onBeforeUnmount(() => { alive = false; clearResult() })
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
      <template v-if="report">
        <p class="description" role="status">{{ report.startDate }} 至 {{ report.endDate }} · 共 {{ report.rows.length }} 条销售明细 · 获取时间 {{ fetchedTime(report.fetchedAt) }}</p>
        <div v-if="report.rows.length" class="table-wrap">
          <table class="data-table" aria-label="销售明细">
            <thead><tr><th>菜品编码</th><th>菜品名称</th><th>销量</th></tr></thead>
            <tbody><tr v-for="(row, index) in report.rows" :key="index"><td>{{ row.code }}</td><td>{{ row.name }}</td><td>{{ row.quantity }}</td></tr></tbody>
          </table>
        </div>
        <p v-else class="sales-empty">所选日期范围内暂无销售数据。</p>
      </template>
      <p v-else-if="accountId && !loading && !error" class="sales-empty">选择日期后，点击“获取销售”查看明细。</p>
    </section>
  </AppShell>
</template>

<style scoped>
.demand-account-bar { margin-bottom: 22px; flex-wrap: wrap; }
.sales-panel { display: grid; gap: 24px; min-width: 0; }
.sales-panel > p { margin: 0; }
.table-wrap { overflow-x: auto; min-width: 0; border: 1px solid #e7ede8; border-radius: 8px; }
.data-table { width: 100%; min-width: 460px; border-collapse: collapse; }
.data-table th, .data-table td { padding: 16px 18px; text-align: left; border-bottom: 1px solid #e7ede8; font-size: 14px; }
.data-table th { background: #fafbf9; color: #687d70; font-size: 13px; font-weight: 500; }
.data-table tr:last-child td { border-bottom: 0; }
.data-table :is(th, td):first-child { width: 24%; }
.data-table :is(th, td):last-child { text-align: right; font-variant-numeric: tabular-nums; }
.data-table td:nth-child(2) { overflow-wrap: anywhere; }
.data-table tbody tr:hover { background: #f5f8f5; }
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
