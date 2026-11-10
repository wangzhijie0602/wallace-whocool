<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElDialog, ElDropdown, ElDropdownItem, ElDropdownMenu, ElForm, ElFormItem, ElInput } from 'element-plus'
import { demandApi } from '../api/demand'
import { errorMessage } from '../api/errors'
import type { DemandLedger } from '../types/demand'
import { exportDemandLedger, type LedgerDownload } from '../utils/demand-ledger-export'

const props = defineProps<{ accountId: number; deliveryIds: string[] }>()
const emit = defineEmits<{ close: [] }>()
const ledger = ref<DemandLedger | null>(null)
const loading = ref(false)
const error = ref('')
const exportError = ref('')
const exporting = ref(false)
const hasRows = computed(() => Boolean(ledger.value?.frozen.length || ledger.value?.dry.length))
const inspector = ref('')
const unclassifiedCount = computed(() => ledger.value?.unclassified.reduce((sum, item) => sum + item.count, 0) ?? 0)
const controller = new AbortController()

async function load() {
  loading.value = true
  error.value = ''
  try {
    const { data } = await demandApi.ledger(props.accountId, props.deliveryIds, controller.signal)
    if (!controller.signal.aborted) ledger.value = data
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

async function save(format: LedgerDownload) {
  if (!ledger.value || exporting.value || (format === 'zip' ? !hasRows.value : !ledger.value[format].length)) return
  exporting.value = true
  exportError.value = ''
  try {
    await exportDemandLedger(ledger.value, inspector.value, format)
  } catch {
    exportError.value = '台账导出失败，请重试。'
  } finally {
    exporting.value = false
  }
}

onMounted(load)
onBeforeUnmount(() => controller.abort())
</script>

<template>
  <ElDialog :model-value="true" title="导出台账" width="min(530px, 94vw)" append-to-body
    :close-on-click-modal="false" @update:model-value="value => { if (!value) emit('close') }">
    <p v-if="loading" role="status">正在读取本次货单的台账资料…</p>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <template v-if="ledger">
      <p class="ledger-intro">冻货 {{ ledger.frozen.length }} 条，干货 {{ ledger.dry.length }} 条。每个工作表最多 13 条明细。</p>
      <ElAlert v-if="unclassifiedCount" :title="`有 ${unclassifiedCount} 条明细缺少可用的保存条件，未计入台账。`"
        type="warning" :closable="false" show-icon />
      <details v-if="unclassifiedCount" class="ledger-missing">
        <summary>查看未分类物料</summary>
        <p>可在「货物资料」补齐供应商物料的保存条件后重新打开导出。</p>
        <ul>
          <li v-for="item in ledger.unclassified" :key="(item.materialId || item.deliveryCode) + ':' + item.productName">
            {{ item.productName }}<span v-if="item.materialId">（物料 ID {{ item.materialId }}）</span><span v-else-if="item.deliveryCode">（配送编码 {{ item.deliveryCode }}）</span> · {{ item.count }} 条
          </li>
        </ul>
      </details>
      <ElForm label-position="top" class="ledger-settings">
        <ElFormItem label="验收人">
          <ElInput v-model="inspector" aria-label="验收人" maxlength="80" />
        </ElFormItem>
      </ElForm>
      <ElAlert v-if="exportError" :title="exportError" type="error" :closable="false" show-icon />
    </template>
    <template #footer>
      <ElButton @click="emit('close')">关闭</ElButton>
      <ElButton v-if="error" type="primary" @click="load">重试</ElButton>
      <ElDropdown v-if="ledger" class="ledger-download" trigger="click" placement="bottom-end" :teleported="false"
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
    </template>
  </ElDialog>
</template>

<style scoped>
.ledger-intro { margin: 0 0 14px; line-height: 1.6; }
.ledger-missing { margin: 12px 0; }
.ledger-missing summary { cursor: pointer; }
.ledger-missing ul { max-height: 120px; overflow: auto; padding-left: 20px; }
.ledger-settings { margin-top: 14px; }
.ledger-download { margin-left: 12px; }
.ledger-settings :deep(.el-form-item) { margin-bottom: 0; }
.ledger-settings :deep(.el-input) { max-width: 150px; }
</style>
