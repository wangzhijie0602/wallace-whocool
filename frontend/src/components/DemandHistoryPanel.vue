<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElMessage, ElMessageBox, ElPagination, ElTooltip } from 'element-plus'
import { demandApi } from '../api/demand'
import { errorMessage } from '../api/errors'
import { useMediaQuery } from '../composables/useMediaQuery'
import type { DemandSavedRecord } from '../types/demand'
import SavedRecordName from './SavedRecordName.vue'

const tapTooltips = useMediaQuery('(max-width: 760px), (hover: none)')
const props = defineProps<{ accountId: number }>()
const emit = defineEmits<{ openRecord: [record: DemandSavedRecord]; fetchOrders: [] }>()
const records = ref<DemandSavedRecord[]>([])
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
    const { data } = await demandApi.records(props.accountId, target, controller.signal)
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

function deliveryRange(record: DemandSavedRecord) {
  return record.startDate === record.endDate ? record.startDate : `${record.startDate} 至 ${record.endDate}`
}

function renameRecord(id: number, version: number, name: string) {
  return demandApi.renameRecord(props.accountId, id, version, name, controller.signal)
}

function recordRenamed(record: DemandSavedRecord) {
  records.value = records.value.map(item => item.id === record.id ? record : item)
}

async function removeRecord(record: DemandSavedRecord) {
  if (loading.value || deletingId.value !== undefined) return
  const accountId = props.accountId
  deletingId.value = record.id
  try {
    try {
      await ElMessageBox.confirm(`确定删除要货记录“${record.name}”吗？删除后无法恢复。`, '删除要货记录', {
        confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning', closeOnClickModal: false,
      })
    } catch { return }
    if (controller.signal.aborted) return

    await demandApi.deleteRecord(accountId, record.id, controller.signal)
    if (controller.signal.aborted) return
    records.value = records.value.filter(item => item.id !== record.id)
    total.value = Math.max(0, total.value - 1)
    const lastPage = Math.max(1, Math.ceil(total.value / size.value))
    ElMessage.success('要货记录已删除')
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
      <h2>我的要货</h2>
    </div>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <div v-if="error" class="inventory-list-state">
      <ElButton :disabled="deletingId !== undefined" @click="load()">重新加载</ElButton>
    </div>
    <p v-if="loading && !records.length" class="inventory-list-state" role="status">正在读取要货记录…</p>
    <div v-else-if="!records.length && !error" class="inventory-list-state">
      <h2>当前门店暂无要货记录</h2>
      <p class="description">查看货单明细或汇总货单后会自动保存。</p>
      <ElButton type="primary" @click="emit('fetchOrders')">前往要货</ElButton>
    </div>
    <div v-if="records.length" class="table-scroll mobile-record-scroll">
      <table class="users-table demand-history-table mobile-record-list" role="table" aria-label="要货记录">
        <colgroup>
          <col class="record-name">
          <col class="delivery-date">
          <col class="saved-time">
          <col class="record-count">
          <col class="record-actions">
        </colgroup>
        <thead role="rowgroup">
          <tr role="row">
            <th role="columnheader" scope="col">要货名称</th>
            <th role="columnheader" scope="col">配送日期</th>
            <th role="columnheader" scope="col">保存时间</th>
            <th role="columnheader" scope="col">货单</th>
            <th role="columnheader" scope="col">功能</th>
          </tr>
        </thead>
        <tbody role="rowgroup">
          <tr role="row" v-for="record in records" :key="record.id">
            <td role="cell" class="inventory-ledger-name" data-mobile="title">
              <SavedRecordName :record="record" :rename="renameRecord" label="要货"
                :disabled="loading || deletingId !== undefined" @renamed="recordRenamed" />
            </td>
            <td role="cell" data-mobile="field" data-label="配送日期">{{ deliveryRange(record) }}</td>
            <td role="cell" data-mobile="field" data-label="保存时间">{{ timeFormat.format(new Date(record.savedAt)) }}</td>
            <td role="cell" data-mobile="field" data-label="货单">
              <ElTooltip v-if="record.deliveryDates?.length" placement="top" effect="light" :trigger="tapTooltips ? 'click' : ['hover', 'focus']">
                <template #content>
                  <ul class="demand-delivery-dates" aria-label="货单配送日期">
                    <li v-for="date in record.deliveryDates" :key="date">{{ date }}</li>
                  </ul>
                </template>
                <button type="button" class="demand-count-tooltip" :aria-label="`查看 ${record.orderCount} 张货单的配送日期`">{{ record.orderCount }} 张</button>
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
