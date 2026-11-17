<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDropdown, ElDropdownItem, ElDropdownMenu, ElMessageBox, ElPagination, ElSegmented } from 'element-plus'
import { demandApi } from '../api/demand'
import { acknowledgeViewed, receiptId } from '../api/background-tasks'
import { isAxiosError } from 'axios'
import { errorMessage } from '../api/errors'
import type { DemandDelivery, DemandLedger } from '../types/demand'
import { demandReportPageSize } from '../utils/demand'
import { exportDemandLedger, type LedgerDownload } from '../utils/demand-ledger-export'

const props = defineProps<{
  accountId: number
  deliveries: Pick<DemandDelivery, 'id' | 'deliverDate'>[]
  savedLedger?: DemandLedger | null
  visible?: boolean
  savedReceipt?: string
  downloadTarget: HTMLElement | null
}>()
const ledger = ref<DemandLedger | null>(props.savedLedger ?? null)
const loading = ref(false)
const error = ref('')
const exportError = ref('')
const exporting = ref(false)
const categories = [{ label: '冻货', value: 'frozen' }, { label: '干货', value: 'dry' }]
type Category = Exclude<LedgerDownload, 'zip'>
function initialCategory(data: DemandLedger | null): Category {
  return data && !data.frozen.length && data.dry.length ? 'dry' : 'frozen'
}
const category = ref<Category>(initialCategory(ledger.value))
const categoryName = computed(() => category.value === 'frozen' ? '冻货' : '干货')
const categoryRows = computed(() => ledger.value?.[category.value] ?? [])
const page = ref(1)
const tableScroll = ref<HTMLElement | null>(null)
const pageRows = computed(() => {
  const start = (page.value - 1) * demandReportPageSize
  return categoryRows.value.slice(start, start + demandReportPageSize)
})
const hasRows = computed(() => Boolean(ledger.value?.frozen.length || ledger.value?.dry.length))
watch(category, () => { page.value = 1 })
watch([page, category], () => {
  if (tableScroll.value) tableScroll.value.scrollTop = 0
})
let inspector = ''
const unclassifiedCount = computed(() => ledger.value?.unclassified.reduce((sum, item) => sum + item.count, 0) ?? 0)
const controller = new AbortController()
const fetchedReceipt = ref<string>()
watch([() => props.visible !== false, () => props.savedReceipt || fetchedReceipt.value], ([visible, id]) => {
  if (visible) acknowledgeViewed(id, controller.signal, () => props.visible !== false)
}, { immediate: true, flush: 'post' })

async function load() {
  loading.value = true
  error.value = ''
  try {
    const response = await demandApi.ledger(props.accountId, props.deliveries.map(delivery => delivery.id), controller.signal)
    const { data } = response
    if (controller.signal.aborted) return
    category.value = initialCategory(data)
    ledger.value = data
    fetchedReceipt.value = receiptId(response)
  } catch (cause) {
    if (!controller.signal.aborted) {
      error.value = errorMessage(cause)
      if (isAxiosError(cause) && cause.response) fetchedReceipt.value = receiptId(cause.response)
    }
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

async function save(format: LedgerDownload) {
  const data = ledger.value
  if (!data || exporting.value || (format === 'zip' ? !hasRows.value : !data[format].length)) return
  exporting.value = true
  exportError.value = ''
  try {
    try {
      await ElMessageBox.prompt('验收人将写入下载的台账，可留空。', '填写验收人', {
        inputValue: inspector,
        inputPlaceholder: '验收人（选填）',
        inputValidator: value => value.trim().length <= 80 || '验收人最多填写 80 个字符。',
        confirmButtonText: '下载',
        cancelButtonText: '取消',
        closeOnClickModal: false,
        beforeClose(action, instance, done) {
          if (action === 'confirm') inspector = instance.inputValue.trim()
          done()
        },
      })
      if (controller.signal.aborted) return
    } catch { return }

    await exportDemandLedger(data, inspector, format, props.deliveries.map(delivery => delivery.deliverDate))
  } catch {
    exportError.value = '台账导出失败，请重试。'
  } finally {
    exporting.value = false
  }
}

onMounted(() => { if (!props.savedLedger) void load() })
onBeforeUnmount(() => controller.abort())
</script>

<template>
  <div class="demand-ledger-panel" :aria-busy="loading">
    <p v-if="loading" role="status">正在读取本次货单的台账资料…</p>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <template v-if="ledger">
      <div v-if="unclassifiedCount" class="ledger-notices">
        <ElAlert :title="`有 ${unclassifiedCount} 条明细缺少可用的保存条件，未计入台账。`"
          type="warning" :closable="false" show-icon />
        <details class="ledger-missing">
          <summary>查看未分类物料</summary>
          <p>{{ savedLedger ? '以下物料在保存这份记录时缺少保存条件。' : '在「货物资料」补齐供应商物料的保存条件后，可关闭汇总后重新查看台账。' }}</p>
          <ul>
            <li v-for="item in ledger.unclassified" :key="(item.materialId || item.deliveryCode) + ':' + item.productName">
              {{ item.productName }}<span v-if="item.materialId">（物料 ID {{ item.materialId }}）</span><span v-else-if="item.deliveryCode">（配送编码 {{ item.deliveryCode }}）</span> · {{ item.count }} 条
            </li>
          </ul>
        </details>
      </div>
      <div class="ledger-categories">
        <ElSegmented v-model="category" :options="categories" aria-label="台账分类" />
        <span>{{ categoryRows.length }} 条</span>
      </div>
      <Teleport v-if="downloadTarget" :to="downloadTarget">
        <ElDropdown trigger="click" placement="top-end" :teleported="false"
          :disabled="!hasRows || exporting" @command="save">
          <ElButton type="primary" :loading="exporting" :disabled="!hasRows || exporting">下载 <span aria-hidden="true">▾</span></ElButton>
          <template #dropdown>
            <ElDropdownMenu>
              <ElDropdownItem command="frozen" :disabled="!ledger.frozen.length">冻货.xlsx</ElDropdownItem>
              <ElDropdownItem command="dry" :disabled="!ledger.dry.length">干货.xlsx</ElDropdownItem>
              <ElDropdownItem command="zip" divided>打包下载 ZIP</ElDropdownItem>
            </ElDropdownMenu>
          </template>
        </ElDropdown>
      </Teleport>
      <div ref="tableScroll" class="ledger-scroll mobile-record-scroll" role="region" aria-label="进货台账明细" tabindex="0">
        <table class="ledger-table mobile-record-list" role="table" :aria-label="categoryName + '台账'">
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader" scope="col">进货日期</th><th role="columnheader" scope="col">产品名称</th><th role="columnheader" scope="col">规格</th><th role="columnheader" scope="col">数量</th>
              <th role="columnheader" scope="col">供应商</th><th role="columnheader" scope="col">联系电话</th><th role="columnheader" scope="col">生产日期或批号</th>
              <th role="columnheader" scope="col">保质期限</th><th role="columnheader" scope="col">保存条件</th><th role="columnheader" scope="col">验收情况</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="(row, index) in pageRows" :key="index">
              <td role="cell" data-mobile="field" data-label="进货日期">{{ row.purchaseDate }}</td>
              <td role="cell" data-mobile="title">{{ row.productName }}</td>
              <td role="cell" data-mobile="field" data-label="规格">{{ row.specification }}</td>
              <td role="cell" data-mobile="field" data-label="数量">{{ row.quantity === null ? '' : row.quantity + row.quantityUnit }}</td>
              <td role="cell" data-mobile="field" data-label="供应商">{{ row.supplier }}</td>
              <td role="cell" data-mobile="field" data-label="联系电话">{{ row.phone }}</td>
              <td role="cell" data-mobile="field" data-label="生产日期或批号">{{ row.batchNumber }}</td>
              <td role="cell" data-mobile="field" data-label="保质期限">1年</td>
              <td role="cell" data-mobile="field" data-label="保存条件">{{ row.storageCondition }}</td>
              <td role="cell" data-mobile="field" data-label="验收情况">正常</td>
            </tr>
            <tr role="row" v-if="!categoryRows.length"><td role="cell" colspan="10" class="ledger-empty" data-mobile="empty">暂无{{ categoryName }}明细。</td></tr>
          </tbody>
        </table>
      </div>
      <ElPagination v-if="categoryRows.length" v-model:current-page="page" class="ledger-pagination"
        :total="categoryRows.length" :page-size="demandReportPageSize" layout="pager" size="small" aria-label="台账页码" />
      <ElAlert v-if="exportError" :title="exportError" type="error" :closable="false" show-icon />
    </template>
    <ElButton v-if="error" class="ledger-retry" type="primary" @click="load">重试</ElButton>
  </div>
</template>

<style scoped>
.ledger-missing { margin: 12px 0; }
.ledger-missing summary { cursor: pointer; }
.ledger-missing ul { max-height: 120px; overflow: auto; padding-left: 20px; }
.ledger-categories { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; margin-top: 14px; }
.ledger-categories > span { color: #617469; font-size: 13px; }
.ledger-scroll { overflow: auto; max-height: 50vh; margin-top: 16px; border: 1px solid #e2e9e4; border-radius: 7px; }
.ledger-pagination { margin-top: 12px; }
.ledger-table { width: 100%; min-width: 980px; border-collapse: separate; border-spacing: 0; font-size: 13px; }
.ledger-table th, .ledger-table td { padding: 9px 12px; text-align: left; border-bottom: 1px solid #e7ede8; }
.ledger-table th { position: sticky; top: 0; background: #f0f5f1; color: #597363; white-space: nowrap; font-weight: 500; }
.ledger-table :is(th, td):is(:nth-child(1), :nth-child(6), :nth-child(7), :nth-child(8), :nth-child(9), :nth-child(10)) { text-align: center; }
.ledger-table :is(th, td):nth-child(4) { text-align: right; font-variant-numeric: tabular-nums; }
.ledger-table td:is(:nth-child(1), :nth-child(4), :nth-child(6)) { white-space: nowrap; }
.ledger-table td.ledger-empty { text-align: center; color: #617469; }
.ledger-retry { margin-top: 12px; }
</style>
