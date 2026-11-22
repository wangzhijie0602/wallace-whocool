<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { RouterLink } from 'vue-router'
import { ElAlert, ElButton, ElDatePicker, ElDialog, ElMessage, ElMessageBox, ElPagination } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import MarinadeReport from '../components/MarinadeReport.vue'
import NewTabIcon from '../components/NewTabIcon.vue'
import SavedRecordName from '../components/SavedRecordName.vue'
import { errorMessage } from '../api/errors'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import {
  deleteMarinadeRecord, listMarinadeRecords, queryMarinade, renameMarinadeRecord,
  type MarinadeRecord, type SavedMarinadeReport,
} from '../api/marinade'
import { useManyibaoStore } from '../stores/manyibao'

const { accounts, selectedId: accountId, loading: accountLoading, error: accountError, managerOpen } = storeToRefs(useManyibaoStore())
const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date())
const range = ref<[string, string] | null>([today, today])
const loading = ref(false), error = ref(''), result = ref<SavedMarinadeReport | null>(null)
const dialogOpen = ref(false)
let controller: AbortController | undefined
const history = ref<MarinadeRecord[]>([]), historyPage = ref(1), historyTotal = ref(0), historySize = ref(10)
const historyLoading = ref(false), historyError = ref('')
let historyController: AbortController | undefined
const deletingId = ref('')
let deleteGeneration = 0
const savedAt = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium' })

function clearResult() {
  controller?.abort()
  dialogOpen.value = false
  loading.value = false
  error.value = ''
  result.value = null
}
watch([accountId, range], clearResult, { deep: true, flush: 'sync' })
watch(accountId, () => {
  deleteGeneration++
  deletingId.value = ''
  history.value = []
  historyTotal.value = 0
  historyPage.value = 1
  void loadHistory(1)
}, { flush: 'sync', immediate: true })
onBeforeUnmount(() => { clearResult(); historyController?.abort(); deleteGeneration++ })

async function loadHistory(page = historyPage.value) {
  historyController?.abort()
  historyError.value = ''
  const id = accountId.value
  if (!id) { historyLoading.value = false; return }
  const request = new AbortController()
  historyController = request
  historyLoading.value = true
  try {
    const { data } = await listMarinadeRecords(id, page, request.signal)
    if (!request.signal.aborted) {
      const lastPage = Math.max(1, Math.ceil(data.total / data.size))
      if (page > lastPage && !data.items.length) {
        await loadHistory(lastPage)
        return
      }
      history.value = data.items
      historyTotal.value = data.total
      historySize.value = data.size
      historyPage.value = page
    }
  } catch (cause) {
    if (!request.signal.aborted) historyError.value = errorMessage(cause)
  } finally {
    if (!request.signal.aborted) historyLoading.value = false
  }
}

function renamed(record: MarinadeRecord) {
  history.value = history.value.map(item => item.id === record.id ? record : item)
  if (result.value?.record.id === record.id) result.value = { ...result.value, record }
}

async function deleteRecord(record: MarinadeRecord) {
  const account = accountId.value, token = deleteGeneration
  if (!account || deletingId.value || loading.value || historyLoading.value) return
  deletingId.value = record.id
  try {
    await ElMessageBox.confirm(`确定删除腌制消耗记录“${record.name}”吗？删除后无法恢复。每日缓存会保留。`, '删除腌制消耗记录', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消',
    })
    if (token !== deleteGeneration) return
    await deleteMarinadeRecord(account, record.id)
    if (token !== deleteGeneration) return
    if (result.value?.record.id === record.id) clearResult()
    history.value = history.value.filter(item => item.id !== record.id)
    historyTotal.value = Math.max(0, historyTotal.value - 1)
    ElMessage.success('腌制消耗记录已删除')
    await loadHistory()
  } catch (cause) {
    if (token === deleteGeneration && cause !== 'cancel' && cause !== 'close') historyError.value = errorMessage(cause)
  } finally {
    if (token === deleteGeneration) deletingId.value = ''
  }
}

async function fetchConsumption() {
  const id = accountId.value
  const dates = range.value
  if (!id || !dates || loading.value || deletingId.value) return
  clearResult()
  const request = new AbortController()
  controller = request
  loading.value = true
  try {
    const response = await queryMarinade(id, dates[0], dates[1], request.signal)
    if (!request.signal.aborted) {
      result.value = response.data
      dialogOpen.value = true
      acknowledgeViewed(response, request.signal, () => dialogOpen.value)
      void loadHistory(1)
    }
  } catch (cause) {
    if (!request.signal.aborted) {
      error.value = errorMessage(cause)
      acknowledgeTaskError(cause, request.signal)
    }
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}
</script>

<template>
  <AppShell>
    <section class="surface demand-panel marinade-panel" :aria-busy="loading" aria-label="腌制消耗">
      <div class="sales-controls">
        <div class="sales-range"><span id="marinade-range-label">销售日期</span>
          <ElDatePicker v-model="range" type="daterange" value-format="YYYY-MM-DD" format="YYYY年MM月DD日" range-separator="至"
            start-placeholder="开始日期" end-placeholder="结束日期" aria-labelledby="marinade-range-label" popper-class="responsive-date-range-popper"
            :disabled-date="(date: Date) => date.getFullYear() < 2000 || date.getFullYear() > 2099" />
        </div>
        <ElButton type="primary" :loading="loading" :disabled="!accountId || accountLoading || !range || loading || !!deletingId" @click="fetchConsumption">获取腌制消耗</ElButton>
      </div>
      <ElAlert v-if="error && !dialogOpen" :title="error" type="error" :closable="false" show-icon />
      <p v-if="accountLoading" class="description" role="status">正在加载门店…</p>
      <p v-else-if="!accounts.length && !accountError" class="description">请先添加满意堡账号。<ElButton link type="primary" @click="managerOpen = true">添加账号 →</ElButton></p>
      <p v-else-if="loading" class="description" role="status">正在逐日获取销售并计算腌制消耗，请稍候…</p>
      <section v-if="accountId" class="marinade-history" aria-labelledby="marinade-history-title">
        <h2 id="marinade-history-title">我的腌制消耗</h2>
        <ElAlert v-if="historyError" :title="historyError" type="error" :closable="false" show-icon>
          <ElButton link @click="loadHistory()">重试加载</ElButton>
        </ElAlert>
        <div v-if="history.length" class="marinade-table-wrap mobile-record-scroll" :aria-busy="historyLoading">
          <table class="marinade-table marinade-history-table mobile-record-list" role="table" aria-label="我的腌制消耗">
            <thead role="rowgroup"><tr role="row"><th role="columnheader">查询名称</th><th role="columnheader">销售日期范围</th><th role="columnheader">保存时间</th><th role="columnheader">销售明细</th><th role="columnheader">操作</th></tr></thead>
            <tbody role="rowgroup">
              <tr role="row" v-for="saved in history" :key="saved.id">
                <td role="cell" class="marinade-history-name" data-mobile="title">
                  <SavedRecordName :record="saved" label="腌制消耗" :disabled="!!deletingId || historyLoading"
                    :rename="(id, version, name) => renameMarinadeRecord(accountId!, id, version, name)" @renamed="renamed" />
                </td>
                <td role="cell" data-mobile="field" data-label="销售日期范围"><time :datetime="saved.startDate">{{ saved.startDate }}</time> 至 <time :datetime="saved.endDate">{{ saved.endDate }}</time></td>
                <td role="cell" data-mobile="field" data-label="保存时间">{{ savedAt.format(new Date(saved.savedAt)) }}</td>
                <td role="cell" data-mobile="field" data-label="销售明细">{{ saved.lineCount }} 条</td>
                <td role="cell" data-mobile="actions">
                  <RouterLink class="text-link marinade-view-link mobile-record-action" target="_blank" rel="noopener"
                    :to="{ name: 'marinade-detail', params: { accountId, recordId: saved.id } }"
                    :aria-label="`查看 ${saved.name}`" title="在新标签页查看">查看<NewTabIcon /></RouterLink>
                  <ElButton text type="danger" :aria-label="`删除腌制消耗 ${saved.name}`" :loading="deletingId === saved.id"
                    :disabled="loading || !!deletingId || historyLoading" @click="deleteRecord(saved)">删除</ElButton>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else-if="!historyError" role="status">{{ historyLoading ? '正在加载腌制消耗记录…' : '暂无腌制消耗记录。' }}</p>
        <ElPagination v-if="historyTotal > historySize" layout="prev, pager, next" :total="historyTotal" :page-size="historySize"
          :current-page="historyPage" :disabled="historyLoading || !!deletingId" @current-change="loadHistory" />
      </section>
      <p v-if="accountId && !loading && !error && !dialogOpen" class="marinade-empty">选择日期后点击「获取腌制消耗」。</p>
    </section>
    <ElDialog class="marinade-report-dialog responsive-dialog" :model-value="dialogOpen" title="每日腌制消耗" width="min(1260px, 96vw)" top="6vh"
      :close-on-click-modal="false" append-to-body destroy-on-close @update:model-value="value => { if (!value) clearResult() }">
      <MarinadeReport v-if="result" class="marinade-dialog-report" :result="result" />
    </ElDialog>
  </AppShell>
</template>

<style scoped src="../styles/marinade-table.css"></style>
<style scoped>
.marinade-history-table :is(th, td):is(:nth-child(2), :nth-child(3)) { text-align: center; }
.marinade-history-table :is(th, td):nth-child(n+4) { text-align: right; }
</style>
<style scoped>
.marinade-panel { margin-top: 24px; display: grid; gap: 24px; min-width: 0; }
.marinade-panel > p { margin: 0; }
.marinade-dialog-report { max-height: 68vh; overflow: auto; }
.marinade-history { display: grid; gap: 16px; min-width: 0; }
.marinade-history h2 { margin: 0; font-size: 20px; }
.marinade-history > p { margin: 0; }
.marinade-history td:first-child { text-align: left; }
.marinade-history-name { min-width: 260px; max-width: 420px; white-space: normal; overflow-wrap: anywhere; }
.marinade-view-link { margin-right: 8px; font-weight: 500; }
.marinade-empty { padding: 32px 0; text-align: center; color: #687d70; font-size: 14px; }
@media (max-width: 760px) {
  .marinade-panel { gap: 16px; padding: 16px; }
  .sales-controls { gap: 12px; }
  .sales-controls > .el-button { width: 100%; min-height: 44px; }
  .sales-range { width: 100%; }
  .sales-range :deep(.el-date-editor) { width: 100%; min-height: 44px; }
  .sales-range :deep(.el-range-input) { min-width: 0; }
  .marinade-dialog-report { max-height: none; overflow: visible; }
}
</style>
