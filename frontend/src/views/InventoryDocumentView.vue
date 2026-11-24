<script setup lang="ts">
import { computed, shallowRef, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import InventoryRawData from '../components/InventoryRawData.vue'
import { inventoryApi, type InventorySnapshot } from '../api/inventory'
import { acknowledgeViewed } from '../api/background-tasks'
import { errorMessage } from '../api/errors'
import { useInventoryLedgerLaunch } from '../composables/useInventoryLedgerLaunch'
import { useAuthStore } from '../stores/auth'

const route = useRoute()
const auth = useAuthStore()
const accountId = computed(() => Number(route.params.accountId))
const documentId = computed(() => Number(route.params.documentId))
const noticeId = computed(() => typeof route.query.notice === 'string' && /^[a-f0-9-]{36}$/i.test(route.query.notice)
  ? route.query.notice : undefined)
const snapshot = shallowRef<InventorySnapshot>()
const loading = ref(false)
const error = ref('')
const retry = ref(0)
const { creatingId, openDocument } = useInventoryLedgerLaunch()
let controller = new AbortController()

watch(() => [accountId.value, documentId.value, noticeId.value, retry.value] as const, async ([account, id, notice], _, onCleanup) => {
  const request = new AbortController()
  controller = request
  onCleanup(() => request.abort())
  snapshot.value = undefined
  error.value = ''
  loading.value = true
  try {
    const response = await inventoryApi.detail(account, id, request.signal)
    if (request.signal.aborted) return
    snapshot.value = response.data
    // 消息可能对应同一盘点单的较早任务，展示后确认本次点击的那条。
    acknowledgeViewed(notice ?? response, request.signal, () => Boolean(snapshot.value))
  } catch (cause) {
    if (!request.signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}, { immediate: true })
</script>

<template>
  <AppShell>
    <section class="surface table-surface inventory-list-panel" aria-labelledby="inventory-document-title" :aria-busy="loading">
      <div class="table-toolbar">
        <h1 id="inventory-document-title">盘点明细</h1>
        <div v-if="snapshot" class="inventory-row-actions">
          <ElButton type="primary" :loading="creatingId !== undefined" :aria-busy="creatingId !== undefined"
            @click="openDocument(accountId, { id: documentId, hasDetails: true }, controller.signal, noticeId)">生成台账</ElButton>
        </div>
      </div>
      <p v-if="loading" role="status" class="inventory-list-state">正在读取盘点明细…</p>
      <div v-else-if="error" class="inventory-list-state">
        <ElAlert :title="error" type="error" :closable="false" show-icon />
        <ElButton @click="retry++">重新加载</ElButton>
      </div>
      <InventoryRawData v-else-if="snapshot && auth.showDebugInfo" :rows="snapshot.rows" />
    </section>
  </AppShell>
</template>

<style scoped>
.table-toolbar h1 { margin: 0; font-size: 20px; }
.inventory-list-state .el-button { margin-block-start: 12px; }
</style>
