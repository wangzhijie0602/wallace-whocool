<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElDrawer,
  ElMessage,
  ElMessageBox,
  ElPagination,
  ElTooltip,
} from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import InventoryEditor from '../components/InventoryEditor.vue'
import InventoryLedgerName from '../components/InventoryLedgerName.vue'
import NewTabIcon from '../components/NewTabIcon.vue'
import { inventoryChannel, notifyLedgerChanged } from '../utils/inventory-events'
import { useManyibaoStore } from '../stores/manyibao'
import {
  inventoryApi,
  type InventoryDocument,
  type InventoryLedger,
  type LedgerSummary,
} from '../api/inventory'
import { errorMessage } from '../api/errors'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import { useMediaQuery } from '../composables/useMediaQuery'

const tapTooltips = useMediaQuery('(max-width: 760px), (hover: none)')
type Panel = 'ledgers' | 'fetch'
const route = useRoute(),
  router = useRouter()
const { selectedAccount: account, loading: accountLoading, error: accountError, managerOpen: accountManagerOpen } = storeToRefs(useManyibaoStore())
const panel = ref<Panel>(route.query.view === 'fetch' ? 'fetch' : 'ledgers')
const loading = ref(false),
  error = ref('')
const documents = ref<InventoryDocument[]>([]),
  documentTotal = ref(0),
  documentPage = ref(1)
const histories = ref<LedgerSummary[]>([]),
  historyTotal = ref(0),
  historyPage = ref(1)
const deletingId = ref('')
const editorVisible = ref(false),
  editor = ref<InstanceType<typeof InventoryEditor> | null>(null)
const editorDocument = ref<InventoryDocument>(),
  autoCreate = ref(false)
let generation = 0
let disposed = false
const channel = 'BroadcastChannel' in window ? new BroadcastChannel(inventoryChannel) : null
let controller = new AbortController()
const current = (token: number, id: number, selectedPanel: Panel) =>
  generation === token &&
  account.value?.id === id &&
  panel.value === selectedPanel

function resetRequests() {
  controller.abort()
  controller = new AbortController()
  generation++
  documents.value = []
  histories.value = []
  documentTotal.value = 0
  historyTotal.value = 0
  error.value = ''
}
async function confirmClose() {
  return (
    !editorVisible.value || !editor.value || (await editor.value.confirmClose())
  )
}
async function beforeClose(done: () => void) {
  if (await confirmClose()) done()
}
async function updateLocation() {
  await router.replace({
    query: {
      accountId: account.value?.id,
      view: panel.value === 'fetch' ? 'fetch' : 'ledgers',
    },
  })
}
async function selectPanel(value: Panel) {
  if (panel.value === value || !(await confirmClose())) return
  editorVisible.value = false
  resetRequests()
  panel.value = value
  documentPage.value = 1
  historyPage.value = 1
  await updateLocation()
  await loadPanel()
}
async function loadPanel() {
  const id = account.value?.id,
    selectedPanel = panel.value
  if (!id) return
  controller.abort()
  controller = new AbortController()
  const token = ++generation
  loading.value = true
  error.value = ''
  if (selectedPanel === 'fetch') documents.value = []
  else histories.value = []
  try {
    if (selectedPanel === 'fetch') {
      const response = await inventoryApi.query(
        id,
        documentPage.value,
        controller.signal,
      )
      if (!current(token, id, selectedPanel)) return
      const { data } = response
      documents.value = data.items
      documentTotal.value = data.total
      const store = data.items[0]?.storeName
      if (store && account.value) account.value.storeName = store
      acknowledgeViewed(response, controller.signal, () => current(token, id, selectedPanel))
    } else {
      const { data } = await inventoryApi.ledgers(
        id,
        historyPage.value,
        controller.signal,
      )
      if (!current(token, id, selectedPanel)) return
      const lastPage = Math.max(1, Math.ceil(data.total / 10))
      if (historyPage.value > lastPage) {
        historyPage.value = lastPage
        await loadPanel()
        return
      }
      histories.value = data.items
      historyTotal.value = data.total
    }
  } catch (cause) {
    if (current(token, id, selectedPanel)) {
      error.value = errorMessage(cause)
      acknowledgeTaskError(cause, controller.signal, () => current(token, id, selectedPanel))
    }
  } finally {
    if (current(token, id, selectedPanel)) loading.value = false
  }
}
function openDocument(document: InventoryDocument, create = false) {
  editorDocument.value = document
  autoCreate.value = create
  editorVisible.value = true
}
function ledgerLocation(summary: Pick<LedgerSummary, 'id' | 'accountId'>) {
  return { name: 'inventory-ledger', params: { accountId: summary.accountId, ledgerId: summary.id } }
}
function updateLedgerName(value: LedgerSummary) {
  if (account.value?.id !== value.accountId) return
  const existing = histories.value.find((item) => item.id === value.id)
  if (existing && existing.version > value.version) return
  if (existing) Object.assign(existing, value)
  const document = documents.value.find((item) => item.id === value.documentId)
  const linked = document?.ledgers.find((item) => item.id === value.id)
  if (linked) linked.name = value.name
  else document?.ledgers.unshift({ id: value.id, name: value.name })
}
function renamed(value: LedgerSummary) {
  updateLedgerName(value)
  notifyLedgerChanged(value)
}
async function ledgerDeleted(value: Pick<LedgerSummary, 'id' | 'accountId'>) {
  if (disposed || account.value?.id !== value.accountId) return
  for (const document of documents.value) document.ledgers = document.ledgers.filter(item => item.id !== value.id)
  if (panel.value === 'ledgers') {
    historyTotal.value = Math.max(0, historyTotal.value - 1)
    historyPage.value = Math.min(historyPage.value, Math.max(1, Math.ceil(historyTotal.value / 10)))
    await loadPanel()
  }
}
async function deleteLedger(item: LedgerSummary) {
  if (deletingId.value || loading.value) return
  const selected = { ...item }, token = generation
  deletingId.value = selected.id
  try {
    try {
      await ElMessageBox.confirm(`确定删除台账“${selected.name}”吗？删除后无法恢复。`, '删除台账', {
        confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning', closeOnClickModal: false,
      })
    } catch { return }
    if (!current(token, selected.accountId, 'ledgers')) return
    try {
      await inventoryApi.deleteLedger(selected.accountId, selected.id, selected.version)
      if (!disposed) channel?.postMessage({ type: 'deleted', id: selected.id, accountId: selected.accountId, documentId: selected.documentId })
      await ledgerDeleted(selected)
      if (!disposed) ElMessage.success('台账已删除')
    } catch (cause) {
      if (!disposed) ElMessage.error(errorMessage(cause))
      if (!disposed && account.value?.id === selected.accountId && panel.value === 'ledgers') await loadPanel()
    }
  } finally { deletingId.value = '' }
}
async function editorChanged(value: InventoryLedger) {
  if (account.value?.id !== value.accountId) return
  const document = documents.value.find((item) => item.id === value.documentId)
  if (document && !document.ledgers.some((item) => item.id === value.id))
    document.ledgers.unshift({ id: value.id, name: value.name })
  if (panel.value === 'ledgers') await loadPanel()
}
function clearEditor() {
  editorDocument.value = undefined
  autoCreate.value = false
}
async function closeEditor() {
  if (await confirmClose()) editorVisible.value = false
}
watch(() => account.value?.id, async id => {
  editorVisible.value = false
  resetRequests()
  const token = generation
  documentPage.value = 1
  historyPage.value = 1
  loading.value = false
  if (!id) return
  await updateLocation()
  if (!disposed && generation === token) await loadPanel()
}, { immediate: true })
onMounted(() => {
  if (channel) channel.onmessage = ({ data }) => {
    if (data?.type === 'deleted' && typeof data.id === 'string' && typeof data.accountId === 'number')
      void ledgerDeleted(data)
    else if (data && typeof data.id === 'string' && typeof data.name === 'string' && typeof data.version === 'number')
      updateLedgerName(data)
  }
})
onBeforeUnmount(() => {
  disposed = true
  generation++
  controller.abort()
  channel?.close()
})
</script>

<template>
  <AppShell :before-store-change="confirmClose">
    <div class="inventory-subnav" role="tablist" aria-label="盘点子页面">
      <ElButton
        role="tab"
        id="my-ledgers-tab"
        aria-controls="my-ledgers-panel"
        :aria-selected="panel === 'ledgers'"
        :type="panel === 'ledgers' ? 'primary' : 'default'"
        @click="selectPanel('ledgers')"
        >我的台账</ElButton
      >
      <ElButton
        role="tab"
        id="fetch-inventory-tab"
        aria-controls="fetch-inventory-panel"
        :aria-selected="panel === 'fetch'"
        :type="panel === 'fetch' ? 'primary' : 'default'"
        @click="selectPanel('fetch')"
        >盘点</ElButton
      >
    </div>
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="page-alert"
    />
    <section
      v-if="!account && !loading && !accountLoading && !accountError"
      class="surface inventory-empty"
    >
      <h2>先添加满意堡账号</h2>
      <p class="description">每个满意堡账号的台账和盘点记录独立保存。</p>
      <ElButton link type="primary" @click="accountManagerOpen = true">管理满意堡账号 →</ElButton>
    </section>
    <section
      v-if="account && panel === 'ledgers'"
      id="my-ledgers-panel"
      role="tabpanel"
      aria-labelledby="my-ledgers-tab"
      class="surface table-surface inventory-list-panel"
      :aria-busy="loading"
    >
      <div class="table-toolbar">
        <h2>我的台账</h2>
      </div>
      <p v-if="loading" role="status" class="inventory-list-state">
        正在加载当前门店的台账…
      </p>
      <div v-else-if="error" class="inventory-list-state">
        <p>台账加载失败，请重试。</p>
        <ElButton @click="loadPanel">重新加载</ElButton>
      </div>
      <div v-else-if="!histories.length" class="inventory-list-state">
        <h2>这个门店还没有台账</h2>
        <p class="description">前往盘点，为选中的盘点单生成台账。</p>
        <ElButton type="primary" @click="selectPanel('fetch')"
          >前往盘点</ElButton
        >
      </div>
      <div v-else class="table-scroll mobile-record-scroll">
        <table
          class="users-table inventory-ledger-list mobile-record-list" role="table"
          aria-label="我的台账列表"
        >
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader" scope="col">台账名称</th>
              <th role="columnheader" scope="col">盘点日期</th>
              <th role="columnheader" scope="col">更新日期</th>
              <th role="columnheader" scope="col">功能</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="item in histories" :key="item.id">
              <td role="cell" class="inventory-ledger-name" data-mobile="title"><InventoryLedgerName :ledger="item" :disabled="!!deletingId" @renamed="renamed" /></td>
              <td role="cell" data-mobile="field" data-label="盘点日期">{{ item.inventoryDate }}</td>
              <td role="cell" data-mobile="field" data-label="更新日期">{{ new Date(item.updatedAt).toLocaleString('zh-CN') }}</td>
              <td role="cell" data-mobile="actions">
                <div class="inventory-row-actions">
                  <RouterLink class="inventory-open-ledger" :to="ledgerLocation(item)" target="_blank" rel="noopener noreferrer"
                    >打开台账<NewTabIcon /></RouterLink
                  >
                  <ElButton text type="danger" :aria-label="'删除台账 ' + item.name" :loading="deletingId === item.id" :disabled="!!deletingId" @click="deleteLedger(item)">删除</ElButton>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="historyTotal > 10" class="table-pagination">
        <ElPagination
          v-model:current-page="historyPage"
          :page-size="10"
          :total="historyTotal"
          layout="prev, pager, next"
          :disabled="loading"
          @current-change="loadPanel"
        />
      </div>
    </section>
    <section
      v-if="account && panel === 'fetch'"
      id="fetch-inventory-panel"
      role="tabpanel"
      aria-labelledby="fetch-inventory-tab"
      class="surface table-surface inventory-list-panel"
      :aria-busy="loading"
    >
      <div class="table-toolbar">
        <h2>盘点</h2>
      </div>
      <p v-if="loading" role="status" class="inventory-list-state">
        正在实时获取当前门店的盘点…
      </p>
      <div v-else-if="error" class="inventory-list-state">
        <p>盘点获取失败，请重试。</p>
        <ElButton @click="loadPanel">重新获取</ElButton>
      </div>
      <p v-else-if="!documents.length" class="inventory-list-state">
        当前门店暂无盘点记录。
      </p>
      <div v-else class="table-scroll mobile-record-scroll">
        <table
          class="users-table inventory-fetch-list mobile-record-list" role="table"
          aria-label="盘点列表"
        >
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader" scope="col">盘点日期</th>
              <th role="columnheader" scope="col">我的台账</th>
              <th role="columnheader" scope="col">操作</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="item in documents" :key="account.id + '-' + item.id">
              <td role="cell" data-mobile="field" data-label="盘点日期">{{ item.busiDate }}</td>
              <td role="cell" data-mobile="field" data-label="我的台账">
                <ElTooltip
                  placement="top"
                  :trigger="tapTooltips ? 'click' : ['hover', 'focus']"
                  :disabled="!item.ledgers.length"
                  :show-after="100"
                  :enterable="true"
                  :hide-after="200"
                  ><template #content
                    ><div class="inventory-ledger-tooltip">
                      <strong>关联台账</strong>
                      <ul>
                        <li v-for="linked in item.ledgers" :key="linked.id">
                          <RouterLink
                            class="inventory-ledger-tooltip-link"
                            :to="ledgerLocation({ accountId: item.accountId, id: linked.id })"
                            target="_blank"
                            rel="noopener noreferrer"
                            title="在新标签页打开台账"
                          >
                            <span>{{ linked.name }}</span>
                            <NewTabIcon />
                          </RouterLink>
                        </li>
                      </ul>
                    </div></template
                  ><button
                    type="button"
                    class="inventory-ledger-count"
                    :aria-label="
                      '查看 ' + item.ledgers.length + ' 份关联台账名称'
                    "
                  >
                    {{ item.ledgers.length }}
                  </button></ElTooltip
                ><span class="muted"> 份</span>
              </td>
              <td role="cell" data-mobile="actions">
                <div class="inventory-row-actions">
                  <ElButton
                    text
                    type="primary"
                    @click="openDocument(item, true)"
                    >生成台账</ElButton
                  >
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="documentTotal > 10" class="table-pagination">
        <ElPagination
          v-model:current-page="documentPage"
          :page-size="10"
          :total="documentTotal"
          layout="prev, pager, next"
          :disabled="loading"
          @current-change="loadPanel"
        />
      </div>
    </section>
    <ElDrawer
      v-model="editorVisible"
      class="store-operation-drawer"
      title="盘点操作"
      size="min(1400px, 96vw)"
      destroy-on-close
      :close-on-click-modal="false"
      :before-close="beforeClose"
      @closed="clearEditor"
    >
      <InventoryEditor
        v-if="editorVisible && account"
        ref="editor"
        :key="
          account.id +
          '-' +
          editorDocument?.id +
          '-' +
          autoCreate
        "
        :account="account"
        :document="editorDocument"
        :auto-create="autoCreate"
        @changed="editorChanged"
      />
      <template #footer
        ><ElButton @click="closeEditor">关闭</ElButton></template
      >
    </ElDrawer>
  </AppShell>
</template>
