<script setup lang="ts">
import { ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import { errorMessage } from '../api/errors'
import { acknowledgeViewed } from '../api/background-tasks'
import { openMarinadeRecord, renameMarinadeRecord, type MarinadeRecord, type SavedMarinadeReport } from '../api/marinade'
import MarinadeReport from '../components/MarinadeReport.vue'
import SavedRecordName from '../components/SavedRecordName.vue'
import AppShell from '../layouts/AppShell.vue'

const route = useRoute()
const result = ref<SavedMarinadeReport | null>(null)
const loading = ref(false), error = ref('')
const retry = ref(0)

function rename(id: string, version: number, name: string) {
  return renameMarinadeRecord(Number(route.params.accountId), id, version, name)
}

function renamed(record: MarinadeRecord) {
  if (result.value?.record.id === record.id) result.value = { ...result.value, record }
}

watch(() => [route.params.accountId, route.params.recordId, retry.value] as const, async ([accountId, recordId], _, onCleanup) => {
  if (route.name !== 'marinade-detail') return
  const request = new AbortController()
  onCleanup(() => request.abort())
  result.value = null
  error.value = ''
  loading.value = true
  try {
    const response = await openMarinadeRecord(Number(accountId), String(recordId), request.signal)
    if (!request.signal.aborted) {
      result.value = response.data
      acknowledgeViewed(response, request.signal)
    }
  } catch (cause) {
    if (!request.signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}, { immediate: true })
</script>

<template>
  <AppShell>
    <div class="marinade-detail-back">
      <RouterLink class="text-link" :to="{ name: 'marinade', query: { accountId: String(route.params.accountId) } }">← 我的腌制消耗</RouterLink>
    </div>
    <section class="surface marinade-detail" aria-label="每日腌制消耗" :aria-busy="loading">
      <p v-if="loading" role="status">正在读取已保存的销量…</p>
      <ElAlert v-else-if="error" :title="error" type="error" :closable="false" show-icon>
        <ElButton link @click="retry++">重试加载</ElButton>
      </ElAlert>
      <MarinadeReport v-else-if="result" :result="result" from-history>
        <template #record-title>
          <SavedRecordName :record="result.record" :rename="rename" label="腌制消耗" @renamed="renamed" />
        </template>
      </MarinadeReport>
    </section>
  </AppShell>
</template>

<style scoped>
.marinade-detail-back { display: flex; margin-bottom: 20px; }
.marinade-detail { min-width: 0; }
.marinade-detail > p { margin: 0; }
@media (max-width: 760px) {
  .marinade-detail { padding: 16px; }
  .marinade-detail-back { margin-bottom: 8px; }
  .marinade-detail-back .text-link { display: inline-flex; align-items: center; min-height: 44px; }
}
</style>
