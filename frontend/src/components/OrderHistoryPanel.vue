<script setup lang="ts" generic="RecordType extends { id: number; name: string; version: number; savedAt: string; startDate: string; endDate: string; orderCount: number; deliveryDates?: string[]; billDates?: string[] }">
import { onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { ElAlert, ElButton, ElMessage, ElMessageBox, ElPagination, ElTooltip } from 'element-plus'
import { errorMessage } from '../api/errors'
import { useMediaQuery } from '../composables/useMediaQuery'
import SavedRecordName from './SavedRecordName.vue'

const tapTooltips = useMediaQuery('(max-width: 760px), (hover: none)')
type HistoryApi = {
  records: (account: number, page: number, signal: AbortSignal) => Promise<{ data: { items: RecordType[]; page: number; total: number; size: number } }>
  renameRecord: (account: number, id: number, version: number, name: string, signal: AbortSignal) => Promise<{ data: RecordType }>
  deleteRecord: (account: number, id: number, signal: AbortSignal) => Promise<unknown>
}
const props = defineProps<{ accountId: number; kind: '要货' | '报废'; api: HistoryApi }>()
const emit = defineEmits<{ openRecord: [record: RecordType]; fetchOrders: [] }>()
const records = shallowRef<RecordType[]>([])
const isScrap = props.kind === '报废'
const dateLabel = isScrap ? '报废日期' : '配送日期'
const orderLabel = isScrap ? '报废单' : '货单'
const emptyDescription = isScrap
  ? '查看或汇总报废单后会自动保存。含审核中单据的结果仅供实时查看。'
  : '查看货单明细或汇总货单后会自动保存。'
const page = ref(1)
const total = ref(0)
const size = ref(10)
const loading = ref(false)
const deletingId = ref<number>()
const error = ref('')
const controller = new AbortController()
const timeFormat = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: 'numeric', day: 'numeric',
  hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false,
})

async function load(target = 1) {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    const { data } = await props.api.records(props.accountId, target, controller.signal)
    if (controller.signal.aborted) return
    records.value = data.items
    page.value = data.page
    total.value = data.total
    size.value = data.size
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

function dateRange(record: RecordType) {
  return record.startDate === record.endDate ? record.startDate : `${record.startDate} 至 ${record.endDate}`
}

function recordDates(record: RecordType) {
  return record.billDates ?? record.deliveryDates ?? []
}

function renameRecord(id: number, version: number, name: string) {
  return props.api.renameRecord(props.accountId, id, version, name, controller.signal)
}

function recordRenamed(record: RecordType) {
  records.value = records.value.map(item => item.id === record.id ? record : item)
}

async function removeRecord(record: RecordType) {
  if (loading.value || deletingId.value !== undefined) return
  const accountId = props.accountId
  deletingId.value = record.id
  try {
    try {
      await ElMessageBox.confirm(`确定删除${props.kind}记录“${record.name}”吗？删除后无法恢复。`, `删除${props.kind}记录`, {
        confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning', closeOnClickModal: false,
      })
    } catch { return }
    if (controller.signal.aborted) return

    await props.api.deleteRecord(accountId, record.id, controller.signal)
    if (controller.signal.aborted) return
    records.value = records.value.filter(item => item.id !== record.id)
    total.value = Math.max(0, total.value - 1)
    const lastPage = Math.max(1, Math.ceil(total.value / size.value))
    ElMessage.success(`${props.kind}记录已删除`)
    await load(Math.min(page.value, lastPage))
  } catch (cause) {
    if (!controller.signal.aborted) ElMessage.error(errorMessage(cause))
  } finally {
    deletingId.value = undefined
  }
}

onMounted(() => void load())
onBeforeUnmount(() => controller.abort())
</script>

<template>
  <section class="surface table-surface inventory-list-panel" :aria-busy="loading">
    <div class="table-toolbar">
      <h2>我的{{ kind }}</h2>
    </div>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <div v-if="error" class="inventory-list-state">
      <ElButton :disabled="deletingId !== undefined" @click="load()">重新加载</ElButton>
    </div>
    <p v-if="loading && !records.length" class="inventory-list-state" role="status">正在读取{{ kind }}记录…</p>
    <div v-else-if="!records.length && !error" class="inventory-list-state">
      <h2>当前门店暂无{{ kind }}记录</h2>
      <p class="description">{{ emptyDescription }}</p>
      <ElButton type="primary" @click="emit('fetchOrders')">前往{{ kind }}</ElButton>
    </div>
    <div v-if="records.length" class="table-scroll mobile-record-scroll">
      <table class="users-table demand-history-table mobile-record-list" role="table" :aria-label="kind + '记录'">
        <colgroup>
          <col class="record-name">
          <col class="delivery-date">
          <col class="saved-time">
          <col class="record-count">
          <col class="record-actions">
        </colgroup>
        <thead role="rowgroup">
          <tr role="row">
            <th role="columnheader" scope="col">{{ kind }}名称</th>
            <th role="columnheader" scope="col">{{ dateLabel }}</th>
            <th role="columnheader" scope="col">保存时间</th>
            <th role="columnheader" scope="col">{{ orderLabel }}</th>
            <th role="columnheader" scope="col">功能</th>
          </tr>
        </thead>
        <tbody role="rowgroup">
          <tr role="row" v-for="record in records" :key="record.id">
            <td role="cell" class="inventory-ledger-name" data-mobile="title">
              <SavedRecordName :record="record" :rename="renameRecord" :label="kind"
                :disabled="loading || deletingId !== undefined" @renamed="recordRenamed" />
            </td>
            <td role="cell" data-mobile="field" :data-label="dateLabel">{{ dateRange(record) }}</td>
            <td role="cell" data-mobile="field" data-label="保存时间">{{ timeFormat.format(new Date(record.savedAt)) }}</td>
            <td role="cell" data-mobile="field" :data-label="orderLabel">
              <ElTooltip v-if="recordDates(record).length" placement="top" effect="light" :trigger="tapTooltips ? 'click' : ['hover', 'focus']">
                <template #content>
                  <ul class="demand-delivery-dates" :aria-label="orderLabel + dateLabel">
                    <li v-for="date in recordDates(record)" :key="date">{{ date }}</li>
                  </ul>
                </template>
                <button type="button" class="demand-count-tooltip" :aria-label="`查看 ${record.orderCount} 张${orderLabel}的${dateLabel}`">{{ record.orderCount }} 张</button>
              </ElTooltip>
              <span v-else>{{ record.orderCount }} 张</span>
            </td>
            <td role="cell" data-mobile="actions">
              <div class="inventory-row-actions">
                <ElButton text type="primary" :disabled="deletingId !== undefined" @click="emit('openRecord', record)">查看记录</ElButton>
                <ElButton text type="danger" :loading="deletingId === record.id"
                  :disabled="loading || deletingId !== undefined" @click="removeRecord(record)">删除</ElButton>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="total > size" class="table-pagination">
      <ElPagination layout="prev, pager, next" :total="total" :page-size="size"
        :current-page="page" :disabled="loading || deletingId !== undefined" @current-change="load" />
    </div>
  </section>
</template>

<style scoped>
.demand-history-table { table-layout: fixed; min-width: 980px; }
.record-name { width: 33%; }
.delivery-date { width: 18%; }
.saved-time { width: 20%; }
.record-count { width: 10%; }
.record-actions { width: 19%; }
.demand-history-table :is(th, td) { text-align: center; vertical-align: middle; }
.demand-history-table :is(th, td):first-child { text-align: left; }
.demand-history-table :is(th, td):nth-child(4), .demand-history-table :is(th, td):last-child { text-align: right; }
.demand-history-table td { white-space: nowrap; font-variant-numeric: tabular-nums; }
.demand-history-table td:first-child, .demand-history-table td:nth-child(2) { white-space: normal; }
.demand-history-table .inventory-row-actions .el-button { padding-inline: 8px; }
.demand-count-tooltip { border: 0; padding: 0; background: transparent; color: inherit; font: inherit; cursor: help; text-decoration: underline dotted; text-underline-offset: 4px; }
.demand-delivery-dates {
  max-height: 40vh;
  overflow-y: auto;
  margin: 0;
  padding: 0;
  list-style: none;
  font-variant-numeric: tabular-nums;
  line-height: 1.8;
}
</style>
