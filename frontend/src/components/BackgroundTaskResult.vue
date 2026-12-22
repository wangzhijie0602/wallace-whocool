<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElDialog } from 'element-plus'
import { acknowledgeViewed, backgroundTasks, taskLabels, type TaskNotice } from '../api/background-tasks'
import { errorMessage } from '../api/errors'
import type { SavedMarinadeReport } from '../api/marinade'
import type { DemandLedger, DemandSnapshot } from '../types/demand'
import type { InventoryDocument, InventorySnapshot, PageResult } from '../types/inventory'
import type { SalesReport } from '../types/sales'
import type { ScrapSummary } from '../types/scrap'
import { useManyibaoStore } from '../stores/manyibao'

import type { DailyReport } from '../api/daily-report'
import DailyReportContent from './DailyReportContent.vue'
import DemandSummaryDialog from './DemandSummaryDialog.vue'
import DemandLedgerPanel from './DemandLedgerPanel.vue'
import SalesSummaryDialog from './SalesSummaryDialog.vue'
import ScrapSummaryDialog from './ScrapSummaryDialog.vue'
import MarinadeReport from './MarinadeReport.vue'
import InventoryEditor from './InventoryEditor.vue'

const { task } = defineProps<{ task: TaskNotice }>()
const emit = defineEmits<{ close: [] }>()
const stores = useManyibaoStore()
const account = computed(() => stores.accounts.find(item => item.id === task.accountId))
const title = taskLabels[task.kind]
const error = ref('')
const loading = ref(false)
const result = shallowRef<unknown>()
const editor = ref<{ confirmClose: () => Promise<boolean> }>()
const selectedDocument = ref<InventoryDocument>()
const downloadTarget = ref<HTMLElement | null>(null)
const controller = new AbortController()
const detailDocument = computed<InventoryDocument | undefined>(() => {
  if (task.kind !== 'INVENTORY_DETAIL' || task.documentId == null || !result.value) return
  return {
    ...(result.value as InventorySnapshot).info,
    id: task.documentId,
    accountId: task.accountId,
    hasDetails: true,
    fetchedAt: task.finishedAt || task.createdAt,
    ledgers: [],
  }
})
const resultVisible = computed(() => !loading.value && !error.value && Boolean(result.value))
watch(resultVisible, visible => {
  if (visible && task.unread) acknowledgeViewed(task.id, controller.signal, () => resultVisible.value)
}, { flush: 'post' })
const demand = computed(() => result.value as DemandSnapshot | undefined)

const ledger = computed(() => result.value as DemandLedger | undefined)
const ledgerDates = computed(() => [...new Set([...(ledger.value?.frozen ?? []), ...(ledger.value?.dry ?? [])]
  .map(row => row.purchaseDate))].map((deliverDate, index) => ({ id: String(index), deliverDate })))
const documents = computed(() => task.kind === 'INVENTORY_PAGE'
  ? (result.value as PageResult<InventoryDocument> | undefined)?.items ?? []
  : (result.value as InventoryDocument[] | undefined) ?? [])

async function load() {
  if (loading.value || controller.signal.aborted) return
  loading.value = true
  error.value = ''
  try {
    const response = await backgroundTasks.result(task.id, controller.signal)
    if (controller.signal.aborted) return
    if (response.status === 202) {
      error.value = '任务仍在处理，请稍后查看。'
      return
    }
    result.value = response.data
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}

async function close(done?: () => void) {
  if (editor.value && !(await editor.value.confirmClose())) return
  if (done) done()
  else emit('close')
}

async function returnToDocuments() {
  if (!editor.value || await editor.value.confirmClose()) selectedDocument.value = undefined
}

void load()
onBeforeUnmount(() => controller.abort())
</script>

<template>
  <DemandSummaryDialog v-if="task.kind === 'DEMAND_SUMMARY'" open from-history :account-id="task.accountId" :title="title"
    :summary="demand?.summary ?? null" :saved-ledger="demand?.ledger" :loading="loading" :error="error"
    @close="emit('close')" @retry="load" />
  <SalesSummaryDialog v-else-if="task.kind === 'SALES'" open :account-id="task.accountId"
    :report="(result as SalesReport | undefined) ?? null" :loading="loading" :error="error"
    @renamed="record => { if (result) result = { ...(result as SalesReport), record } }" @close="emit('close')" @retry="load" />
  <ScrapSummaryDialog v-else-if="task.kind === 'SCRAP_SUMMARY'" open :title="title"
    :summary="(result as ScrapSummary | undefined) ?? null" :loading="loading" :error="error" @close="emit('close')" @retry="load" />
  <ElDialog v-else :model-value="true" :title="title" :before-close="close" @closed="emit('close')"
    class="responsive-dialog" :class="{ 'store-report-dialog demand-summary-ready': task.kind === 'DEMAND_LEDGER' && ledger && !loading && !error }"
    :width="task.kind === 'AI_DAILY' ? 'min(640px, 94vw)' : 'min(1160px, 96vw)'" top="6vh">
    <p v-if="loading" role="status">正在读取任务结果…</p>
    <ElAlert v-else-if="error" :title="error" type="error" :closable="false" show-icon>
      <ElButton link @click="load">重试</ElButton>
    </ElAlert>
    <template v-else-if="result">
      <template v-if="task.kind === 'AI_DAILY'">
        <p>门店 · {{ task.storeName || account?.storeName || account?.remark || account?.username || task.accountId }}</p>
        <DailyReportContent :report="result as DailyReport" />
      </template>
      <MarinadeReport :account-id="task.accountId" v-else-if="task.kind === 'MARINADE'" :result="result as SavedMarinadeReport" />
      <DemandLedgerPanel v-else-if="task.kind === 'DEMAND_LEDGER'" :account-id="task.accountId"
        :saved-ledger="ledger" :deliveries="ledgerDates" :download-target="downloadTarget" />
      <template v-else-if="selectedDocument && account">
        <ElButton v-if="task.kind !== 'INVENTORY_DETAIL'" link @click="returnToDocuments">返回盘点单</ElButton>
        <InventoryEditor ref="editor" :key="selectedDocument.id" :account="account" :document="selectedDocument" />
      </template>
      <div v-else-if="detailDocument" class="task-inventory-detail">
        <p>{{ detailDocument.storeName }} · {{ detailDocument.busiDate }} · {{ detailDocument.billNo }}</p>
        <ElButton v-if="account" type="primary" @click="selectedDocument = detailDocument">生成台账</ElButton>
      </div>
      <ul v-else-if="documents.length" class="task-inventory-list">
        <li v-for="item in documents" :key="item.id">
          <span>{{ item.busiDate }} · {{ item.billNo }}</span>
          <ElButton v-if="account" link type="primary" @click="selectedDocument = item">生成台账</ElButton>
        </li>
      </ul>
      <p v-else>暂无盘点单。</p>
    </template>
    <template #footer>
      <div class="task-result-actions">
        <div ref="downloadTarget"></div>
        <ElButton @click="close()">关闭</ElButton>
      </div>
    </template>
  </ElDialog>
</template>

<style scoped>
.task-inventory-list { list-style: none; padding: 0; }
.task-inventory-detail { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
.task-inventory-detail p { overflow-wrap: anywhere; }
.task-inventory-list li {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 0;
  border-bottom: 1px solid #e5ece7;
}
.task-result-actions { display: flex; justify-content: flex-end; align-items: center; gap: 10px; }
</style>
