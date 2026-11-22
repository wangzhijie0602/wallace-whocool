<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { ElAlert, ElButton, ElDatePicker, ElPagination, ElMessage, ElMessageBox } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import SavedRecordName from '../components/SavedRecordName.vue'
import SalesSummaryDialog from '../components/SalesSummaryDialog.vue'
import { useManyibaoStore } from '../stores/manyibao'
import { salesApi, type SalesReport, type SalesRecord } from '../api/sales'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import { errorMessage } from '../api/errors'

const { accounts, selectedId: accountId, loading: accountLoading, error: accountError, managerOpen: accountManagerOpen } = storeToRefs(useManyibaoStore())
const loading = ref(false)
const error = ref(''), report = ref<SalesReport | null>(null)
const records = ref<SalesRecord[]>([]), recordTotal = ref(0), recordPage = ref(1), recordsLoading = ref(false), recordsError = ref('')
const deletingId = ref('')
let deleteGeneration = 0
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
    const lastPage = Math.max(1, Math.ceil(data.total / 10))
    if (alive && token === listGeneration && page > lastPage && !data.items.length) {
      await loadRecords(lastPage)
      return
    }
    if (alive && token === listGeneration) { records.value = data.items; recordTotal.value = data.total; recordPage.value = page }
  } catch (cause) { if (alive && token === listGeneration) recordsError.value = errorMessage(cause) }
  finally { if (alive && token === listGeneration) recordsLoading.value = false }
}
function renamed(value: SalesRecord) {
  records.value = records.value.map(item => item.id === value.id ? value : item)
  if (report.value?.record.id === value.id) report.value = { ...report.value, record: value }
}
function renameRecord(id: string, version: number, name: string) {
  return salesApi.rename(accountId.value!, id, version, name)
}
async function deleteRecord(item: SalesRecord) {
  const account = accountId.value, token = deleteGeneration
  if (!account || deletingId.value) return
  deletingId.value = item.id
  try {
    await ElMessageBox.confirm(`确定删除销售记录“${item.name}”吗？删除后无法恢复。`, '删除销售记录', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消',
    })
    if (!alive || token !== deleteGeneration) return
    recordsError.value = ''
    await salesApi.remove(account, item.id)
    if (!alive || token !== deleteGeneration) return
    if (detailId === item.id) closeDialog()
    records.value = records.value.filter(record => record.id !== item.id)
    recordTotal.value = Math.max(0, recordTotal.value - 1)
    ElMessage.success('销售记录已删除')
    await loadRecords()
  } catch (cause) {
    if (alive && token === deleteGeneration && cause !== 'cancel' && cause !== 'close') recordsError.value = errorMessage(cause)
  } finally {
    if (alive && token === deleteGeneration) deletingId.value = ''
  }
}
async function openRecord(id: string) {
  const account = accountId.value
  if (!account) return
  closeDialog(); detailId = id; dialogOpen.value = true; detailLoading.value = true
  detailController = new AbortController(); const token = detailGeneration
  try {
    const signal = detailController.signal
    const response = await salesApi.get(account, id, signal)
    if (alive && token === detailGeneration) {
      report.value = response.data
      acknowledgeViewed(response, signal)
    }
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
  deleteGeneration++; deletingId.value = ''
  clearResult(); records.value = []; recordTotal.value = 0; recordPage.value = 1
  void loadRecords(1)
}, { flush: 'sync', immediate: true })
async function fetchSales() {
  if (!accountId.value || loading.value) return
  clearResult()
  if (!range.value || range.value.length !== 2 || range.value[0] > range.value[1]) {
    error.value = '请选择有效的开始日期和结束日期。'; return
  }
  const id = accountId.value, [start, end] = range.value, token = generation
  controller = new AbortController(); loading.value = true
  const signal = controller.signal
  try {
    const response = await salesApi.query(id, start, end, signal)
    const { data } = response
    if (alive && token === generation) {
      report.value = data; detailId = data.record.id; dialogOpen.value = true
      acknowledgeViewed(response, signal, () => dialogOpen.value && detailId === data.record.id)
      void loadRecords(1)
    }
  } catch (cause) {
    if (alive && token === generation) {
      error.value = errorMessage(cause)
      acknowledgeTaskError(cause, signal, () => Boolean(error.value))
    }
  }
  finally { if (alive && token === generation) loading.value = false }
}
function fetchedTime(value: string) {
  return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium' }).format(new Date(value))
}
onBeforeUnmount(() => { alive = false; deleteGeneration++; clearResult(); listGeneration++; listController?.abort() })
</script>

<template>
  <AppShell>
    <section class="surface demand-panel sales-panel" :aria-busy="loading">
      <div class="sales-controls">
        <div class="sales-range"><span id="sales-range-label">销售日期</span>
          <ElDatePicker v-model="range" type="daterange" value-format="YYYY-MM-DD" format="YYYY年MM月DD日" range-separator="至"
            start-placeholder="开始日期" end-placeholder="结束日期"
            popper-class="responsive-date-range-popper" aria-labelledby="sales-range-label" :disabled-date="(date: Date) => date.getFullYear() < 2000 || date.getFullYear() > 2099" />
        </div>
        <ElButton type="primary" :loading="loading" :disabled="!accountId || accountLoading || !range" @click="fetchSales">获取销售</ElButton>
      </div>
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon class="page-alert" />
      <p v-if="accountLoading" class="description" role="status">正在加载门店…</p>
      <p v-else-if="!accounts.length && !accountError" class="description">请先添加满意堡账号，再获取销售。<ElButton link type="primary" @click="accountManagerOpen = true">添加账号 →</ElButton></p>
      <p v-else-if="loading" class="description" role="status">正在获取销售，请稍候…</p>
      <div class="sales-record-header"><h2>我的销售</h2></div>
      <ElAlert v-if="recordsError" :title="recordsError" type="error" :closable="false" show-icon />
      <div v-if="records.length" class="table-wrap mobile-record-scroll" :aria-busy="recordsLoading">
        <table class="data-table mobile-record-list" role="table" aria-label="我的销售">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader">销售名称</th>
              <th role="columnheader">销售日期范围</th>
              <th role="columnheader">获取时间</th>
              <th role="columnheader">销售明细</th>
              <th role="columnheader">操作</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="item in records" :key="item.id">
              <td role="cell" class="sales-record-name" data-mobile="title"><SavedRecordName :key="`${accountId}-${item.id}`" :record="item" :rename="renameRecord" :disabled="!!deletingId" @renamed="renamed" /></td>
              <td role="cell" data-mobile="field" data-label="销售日期范围">{{ item.startDate }} 至 {{ item.endDate }}</td>
              <td role="cell" data-mobile="field" data-label="获取时间">{{ fetchedTime(item.fetchedAt) }}</td>
              <td role="cell" data-mobile="field" data-label="销售明细">{{ item.lineCount }} 条</td>
              <td role="cell" data-mobile="actions"><ElButton text :aria-label="`查看销售 ${item.id}`" @click="openRecord(item.id)">查看</ElButton><ElButton text type="danger" :aria-label="`删除销售 ${item.id}`" :loading="deletingId === item.id" :disabled="!!deletingId || recordsLoading" @click="deleteRecord(item)">删除</ElButton></td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else-if="accountId && !recordsLoading && !recordsError" class="sales-empty">暂无销售记录，选择日期后点击“获取销售”。</p>
      <p v-if="recordsLoading && !records.length" role="status">正在读取销售记录…</p>
      <ElPagination v-if="recordTotal > 10" layout="prev, pager, next" :total="recordTotal" :page-size="10" :current-page="recordPage" :disabled="recordsLoading" @current-change="page => loadRecords(page)" />
    </section>
    <SalesSummaryDialog :account-id="accountId" @renamed="renamed" :open="dialogOpen" :report="report" :loading="detailLoading" :error="detailError" @close="closeDialog" @retry="openRecord(detailId)" />
  </AppShell>
</template>

<style scoped>
.sales-panel { margin-top: 24px; display: grid; gap: 24px; min-width: 0; }
.sales-panel > p { margin: 0; }
.table-wrap { overflow-x: auto; min-width: 0; border: 1px solid #e7ede8; border-radius: 8px; }
.data-table { width: 100%; min-width: 680px; border-collapse: collapse; }
.data-table th, .data-table td { padding: 16px 18px; text-align: left; border-bottom: 1px solid #e7ede8; font-size: 14px; white-space: nowrap; }
.data-table th { background: #fafbf9; color: #687d70; font-size: 13px; font-weight: 500; }
.data-table tr:last-child td { border-bottom: 0; }
.data-table :is(th, td):first-child { width: 24%; }
.data-table :is(th, td):is(:nth-child(2), :nth-child(3)) { text-align: center; }
.data-table :is(th, td):nth-child(4) { text-align: right; font-variant-numeric: tabular-nums; }
.data-table :is(th, td):last-child { text-align: right; }
.data-table td.sales-record-name { min-width: 300px; max-width: 480px; white-space: normal; overflow-wrap: anywhere; }
.data-table td:nth-child(3) { overflow-wrap: anywhere; }
.data-table tbody tr:hover { background: #f5f8f5; }
.sales-record-header { display:flex; justify-content:space-between; align-items:center; gap:12px; }
.sales-record-header h2 { margin:0; font-size:20px; }
.sales-empty { padding: 32px 0; text-align: center; color: var(--text-secondary, #64748b); }

@media (max-width: 760px) {
  .sales-panel { gap: 16px; padding: 16px; }
  .sales-controls { gap: 12px; }
  .sales-controls > .el-button { width: 100%; }
  .sales-range :deep(.el-date-editor) { width: 100%; min-height: 44px; }
  .sales-range :deep(.el-range-input) { min-width: 0; }
}
</style>
