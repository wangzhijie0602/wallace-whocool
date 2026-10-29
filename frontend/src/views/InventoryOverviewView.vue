<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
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
import ManyibaoAccountDialog from '../components/ManyibaoAccountDialog.vue'
import InventoryEditor from '../components/InventoryEditor.vue'
import InventoryLedgerName from '../components/InventoryLedgerName.vue'
import { inventoryChannel, notifyLedgerChanged } from '../utils/inventory-events'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'
import {
  inventoryApi,
  type InventoryDocument,
  type InventoryLedger,
  type LedgerSummary,
} from '../api/inventory'
import { errorMessage } from '../api/errors'

type Panel = 'ledgers' | 'fetch'
const route = useRoute(),
  router = useRouter()
const accountManagerOpen = ref(false)
const panel = ref<Panel>(route.query.view === 'fetch' ? 'fetch' : 'ledgers')
const account = ref<ManyibaoAccount | null>(null)
const choices = ref<ManyibaoAccount[]>([]), choiceTotal = ref(0)
const accountLoading = ref(false),
  loading = ref(false),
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
let generation = 0,
  accountSearch = 0
let disposed = false
const channel = 'BroadcastChannel' in window ? new BroadcastChannel(inventoryChannel) : null
let controller = new AbortController()
const options = computed(() =>
  account.value &&
  !choices.value.some((choice) => choice.id === account.value!.id)
    ? [account.value, ...choices.value]
    : choices.value,
)
const storeLabel = (choice: ManyibaoAccount) =>
  choice.storeName || choice.remark || choice.username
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
async function loadAccounts() {
  const request = ++accountSearch
  accountLoading.value = true
  try {
    const all: ManyibaoAccount[] = []
    let page = 1, total = 0
    do {
      const { data } = await manyibaoApi.list(page++, '')
      if (request !== accountSearch) return
      all.push(...data.items)
      total = data.total
      if (!data.items.length) break
    } while (all.length < total)
    choices.value = all
    choiceTotal.value = total
    return true
  } catch (cause) {
    if (request === accountSearch) error.value = errorMessage(cause)
  } finally {
    if (request === accountSearch) accountLoading.value = false
  }
}
async function accountsChanged() {
  if (!(await loadAccounts())) return
  const selected = choices.value.find(choice => choice.id === account.value?.id)
  if (selected && account.value) {
    account.value = { ...selected, storeName: selected.storeName || account.value.storeName }
    return
  }
  editorVisible.value = false
  resetRequests()
  account.value = null
  loading.value = false
  if (choices.value[0]) await selectAccount(choices.value[0].id)
  else await updateLocation()
}
async function selectAccount(id: number) {
  if (account.value?.id === id || !(await confirmClose())) return
  editorVisible.value = false
  resetRequests()
  const token = generation
  account.value = null
  documentPage.value = 1
  historyPage.value = 1
  loading.value = true
  try {
    const selected =
      choices.value.find((choice) => choice.id === id) ||
      (await manyibaoApi.get(id)).data
    if (generation !== token) return
    account.value = selected
    await updateLocation()
    if (generation === token) await loadPanel()
  } catch (cause) {
    if (generation === token) {
      error.value = errorMessage(cause)
      loading.value = false
    }
  }
}
async function choose(event: Event) {
  const select = event.target as HTMLSelectElement,
    id = Number(select.value)
  select.value = String(account.value?.id || '')
  if (id) await selectAccount(id)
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
      const { data } = await inventoryApi.query(
        id,
        documentPage.value,
        controller.signal,
      )
      if (!current(token, id, selectedPanel)) return
      documents.value = data.items
      documentTotal.value = data.total
      const store = data.items[0]?.storeName
      if (store && account.value) account.value.storeName = store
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
    if (current(token, id, selectedPanel)) error.value = errorMessage(cause)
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
onMounted(async () => {
  if (channel) channel.onmessage = ({ data }) => {
    if (data?.type === 'deleted' && typeof data.id === 'string' && typeof data.accountId === 'number')
      void ledgerDeleted(data)
    else if (data && typeof data.id === 'string' && typeof data.name === 'string' && typeof data.version === 'number')
      updateLedgerName(data)
  }
  await loadAccounts()
  const query = Number(route.query.accountId)
  const id =
    Number.isSafeInteger(query) && query > 0 ? query : choices.value[0]?.id
  if (id) await selectAccount(id)
})
onBeforeUnmount(() => {
  disposed = true
  generation++
  accountSearch++
  controller.abort()
  channel?.close()
})
</script>

<template>
  <AppShell>
    <ManyibaoAccountDialog v-model="accountManagerOpen" @changed="accountsChanged" />
    <section class="surface inventory-store-bar">
      <label class="inventory-account-label"
        >门店<select
          :value="account?.id || ''"
          aria-label="当前门店"
          @change="choose"
        >
          <option value="" disabled>请选择门店</option>
          <option v-for="choice in options" :key="choice.id" :value="choice.id">
            {{ storeLabel(choice) }} · {{ choice.username }}
          </option>
        </select></label
      >
      <ElButton class="inventory-manage-accounts" @click="accountManagerOpen = true">管理账号</ElButton>
    </section>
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
      v-if="!account && !loading && !accountLoading"
      class="surface inventory-empty"
    >
      <h2>{{ choiceTotal ? '请选择门店' : '先添加满意堡账号' }}</h2>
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
        <div>
          <h2>我的台账</h2>
          <p class="muted">
            {{ storeLabel(account) }} · 共 {{ historyTotal }} 份台账
          </p>
        </div>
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
      <div v-else class="table-scroll">
        <table
          class="users-table inventory-ledger-list"
          aria-label="我的台账列表"
        >
          <thead>
            <tr>
              <th scope="col">台账名称</th>
              <th scope="col">盘点日期</th>
              <th scope="col">更新日期</th>
              <th scope="col">功能</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in histories" :key="item.id">
              <td class="inventory-ledger-name"><InventoryLedgerName :ledger="item" :disabled="!!deletingId" @renamed="renamed" /></td>
              <td>{{ item.inventoryDate }}</td>
              <td>{{ new Date(item.updatedAt).toLocaleString('zh-CN') }}</td>
              <td>
                <div class="inventory-row-actions">
                  <RouterLink class="inventory-open-ledger" :to="ledgerLocation(item)" target="_blank" rel="noopener noreferrer"
                    >打开台账</RouterLink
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
        <div>
          <h2>盘点</h2>
          <p class="muted">
            {{ storeLabel(account) }} · 共 {{ documentTotal }} 条盘点
          </p>
        </div>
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
      <div v-else class="table-scroll">
        <table
          class="users-table inventory-fetch-list"
          aria-label="盘点列表"
        >
          <thead>
            <tr>
              <th scope="col">盘点日期</th>
              <th scope="col">我的台账</th>
              <th scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in documents" :key="account.id + '-' + item.id">
              <td>{{ item.busiDate }}</td>
              <td>
                <ElTooltip
                  placement="top"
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
                            <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M14 4h6v6m0-6-10 10M10 4H5a1 1 0 0 0-1 1v14a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-5" /></svg>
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
              <td>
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
