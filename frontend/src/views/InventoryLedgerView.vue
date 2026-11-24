<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import InventoryEditor from '../components/InventoryEditor.vue'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'
import type { InventoryLedger } from '../api/inventory'
import { acknowledgeViewed } from '../api/background-tasks'
import { errorMessage } from '../api/errors'

const route = useRoute()
const account = ref<ManyibaoAccount | null>(null), error = ref(''), loading = ref(false)
const retry = ref(0)
const originalTitle = document.title
const displayedLedgerId = ref<string>()

watch(() => [route.params.accountId, retry.value] as const, async ([accountId], _, onCleanup) => {
  if (route.name !== 'inventory-ledger') return
  const request = new AbortController()
  onCleanup(() => request.abort())
  account.value = null
  loading.value = true
  error.value = ''
  try {
    const { data } = await manyibaoApi.get(Number(accountId), request.signal)
    if (!request.signal.aborted) account.value = data
  } catch (cause) {
    if (!request.signal.aborted) error.value = errorMessage(cause)
  } finally { if (!request.signal.aborted) loading.value = false }
}, { immediate: true })

function changed(ledger: InventoryLedger) {
  document.title = ledger.name + ' · 盘点台账'
  displayedLedgerId.value = ledger.id
}

// 在同一个台账页面点击铃铛时，路由可能只更新提醒 ID。
watch([displayedLedgerId, () => route.params.ledgerId, () => route.query.notice],
  ([displayed, ledgerId, notice], _, onCleanup) => {
    if (!displayed || displayed !== ledgerId || typeof notice !== 'string' || !/^[a-f0-9-]{36}$/i.test(notice)) return
    const request = new AbortController()
    onCleanup(() => request.abort())
    acknowledgeViewed(notice, request.signal)
  }, { flush: 'post' })

onBeforeUnmount(() => { document.title = originalTitle })
</script>

<template>
  <AppShell>
    <p v-if="loading" role="status">正在加载台账…</p>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" class="page-alert" />
    <ElButton v-if="error" @click="retry++">重新加载</ElButton>
    <InventoryEditor v-if="account" :key="`${account.id}-${route.params.ledgerId}`" :account="account" :ledger-id="String(route.params.ledgerId)" @changed="changed" />
  </AppShell>
</template>
