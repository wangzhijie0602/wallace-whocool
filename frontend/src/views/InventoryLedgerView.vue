<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import InventoryEditor from '../components/InventoryEditor.vue'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'
import type { InventoryLedger } from '../api/inventory'
import { errorMessage } from '../api/errors'

const route = useRoute()
const account = ref<ManyibaoAccount | null>(null), error = ref(''), loading = ref(false)
let disposed = false
const originalTitle = document.title
async function load() {
  loading.value = true
  error.value = ''
  try {
    const { data } = await manyibaoApi.get(Number(route.params.accountId))
    if (!disposed) account.value = data
  } catch (cause) {
    if (!disposed) error.value = errorMessage(cause)
  } finally { if (!disposed) loading.value = false }
}
function changed(ledger: InventoryLedger) { document.title = ledger.name + ' · 盘点台账' }
onMounted(load)
onBeforeUnmount(() => { disposed = true; document.title = originalTitle })
</script>

<template>
  <AppShell hide-navigation>
    <p v-if="loading" role="status">正在加载台账…</p>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" class="page-alert" />
    <ElButton v-if="error" @click="load">重新加载</ElButton>
    <InventoryEditor v-if="account" :key="String(route.params.ledgerId)" :account="account" :ledger-id="String(route.params.ledgerId)" @changed="changed" />
  </AppShell>
</template>
