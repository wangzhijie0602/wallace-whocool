<script setup lang="ts">
import { useMediaQuery } from '../composables/useMediaQuery'
import { computed, onBeforeUnmount, onMounted, reactive, ref, toRaw, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElDropdown,
  ElDropdownMenu,
  ElDropdownItem,
  ElInput,
  ElMessage,
  ElMessageBox,
} from 'element-plus'
import type { ManyibaoAccount } from '../api/manyibao'
import {
  inventoryApi,
  type InventoryDocument,
  type InventoryLedger,
  type InventorySnapshot,
  type LedgerSummary,
  type LedgerInputs,
} from '../api/inventory'
import {
  calculateInventoryRow,
  formatQuantity,
  inputColumns,
  invalidQuantity,
  visibleLedgerColumns,
  parseQuantity,
} from '../utils/inventory-calculator'
import { errorMessage } from '../api/errors'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import InventoryLedgerName from './InventoryLedgerName.vue'
import InventoryLedgerCell from './InventoryLedgerCell.vue'
import { notifyLedgerChanged } from '../utils/inventory-events'
import { captureLedgerExport, exportLedgerExcel, exportLedgerPdf, rawHeaders } from '../utils/inventory-export'
import InventoryCalculator from './InventoryCalculator.vue'
import InventoryImportDrawer from './InventoryImportDrawer.vue'
import type { InventoryImportKind, InventoryImportPayload } from '../utils/inventory-import'
import { useAuthStore } from '../stores/auth'
import { viewUnitPricePermission } from '../utils/roles'

const auth = useAuthStore()
const showPrices = computed(() => auth.can(viewUnitPricePermission))
const displayedColumns = computed(() => visibleLedgerColumns(showPrices.value))
const editableColumns = computed(() => inputColumns.filter(column => showPrices.value || column !== 'O'))
const props = defineProps<{
  account: ManyibaoAccount
  document?: InventoryDocument
  initialSnapshot?: InventorySnapshot
  ledgerId?: string
  autoCreate?: boolean
}>()
const emit = defineEmits<{ changed: [ledger: InventoryLedger] }>()
const account = computed(() => props.account)
const documents = ref<InventoryDocument[]>(
  props.document ? [props.document] : [],
)
const selectedDocument = ref<InventoryDocument | null>(props.document || null)
const snapshot = ref<InventorySnapshot | null>(null),
  ledger = ref<InventoryLedger | null>(null)
const activeTab = ref<'raw' | 'ledger'>('raw')
const inputs = reactive<Record<string, Record<string, string>>>({})
const dirty = ref(false),
  error = ref(''),
  busy = ref<'detail' | 'create' | 'save' | 'open' | null>(null)
const materialQuery = ref(''),
  grid = ref<HTMLDivElement | null>(null)
const mobileCards = useMediaQuery('(max-width: 760px)')
const exporting = ref(false)
const importKind = ref<InventoryImportKind | null>(null)
const importOptions = [
  { kind: 'purchase', label: '导入进货信息', permission: 'demand:access' },
  { kind: 'sales', label: '导入销售信息', permission: 'sales:access' },
  { kind: 'scrap', label: '导入报废信息', permission: 'scrap:access' },
] as const
const availableImports = computed(() => importOptions.filter(option => auth.can(option.permission)))
watch(availableImports, options => {
  if (!options.some(option => option.kind === importKind.value)) importKind.value = null
})
let generation = 0
const controller = new AbortController()
const current = (token: number, id: number) =>
  token === generation && account.value.id === id
const visibleRows = computed(() =>
  (ledger.value?.rows || []).filter((row) =>
    `${row.source.name} ${row.source.code}`.includes(
      materialQuery.value.trim(),
    ),
  ),
)
const calculated = computed(
  () =>
    new Map(
      visibleRows.value.map((row) => [
        row.source.index,
        calculateInventoryRow(row.source, inputs[row.source.index] || {}, row.referencePrice),
      ]),
    ),
)
const rawRows = computed(() =>
  (snapshot.value?.rows || []).filter((row) =>
    `${row.name} ${row.code}`.includes(materialQuery.value.trim()),
  ),
)
async function discard() {
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm(
      '台账有未保存的修改，关闭后这些修改将丢失。是否继续？',
      '未保存的台账',
      {
        confirmButtonText: '放弃修改',
        cancelButtonText: '继续编辑',
        type: 'warning',
      },
    )
    return true
  } catch {
    return false
  }
}
async function loadHistory(token = generation, id = account.value.id) {
  if (current(token, id) && ledger.value) {
    emit('changed', ledger.value)
    notifyLedgerChanged(ledger.value)
  }
}
function renamed(value: LedgerSummary) {
  if (!ledger.value || ledger.value.id !== value.id) return
  Object.assign(ledger.value, value)
  emit('changed', ledger.value)
  notifyLedgerChanged(value)
}
async function openDocument(document: InventoryDocument, refresh = false) {
  const id = account.value?.id,
    token = generation
  if (!id || busy.value || !(await discard()) || !current(token, id)) return
  busy.value = 'detail'
  error.value = ''
  dirty.value = false
  ledger.value = null
  snapshot.value = null
  selectedDocument.value = document
  activeTab.value = 'raw'
  materialQuery.value = ''
  try {
    const response =
      document.hasDetails && !refresh
        ? await inventoryApi.detail(id, document.id, controller.signal)
        : await inventoryApi.fetchDetail(id, document.id, controller.signal)
    if (!current(token, id)) return
    snapshot.value = response.data
    document.hasDetails = true
    acknowledgeViewed(response, controller.signal, () => toRaw(snapshot.value) === response.data && activeTab.value === 'raw')
  } catch (cause) {
    if (current(token, id)) {
      error.value = errorMessage(cause)
      acknowledgeTaskError(cause, controller.signal, () => current(token, id) && Boolean(error.value))
    }
  } finally {
    if (current(token, id)) busy.value = null
  }
}

function applyLedger(value: InventoryLedger) {
  ledger.value = value
  snapshot.value = {
    info: value.info,
    rows: value.rows.map((row) => row.source),
  }
  Object.keys(inputs).forEach((key) => delete inputs[key])
  for (const row of value.rows)
    inputs[row.source.index] = Object.fromEntries(
      inputColumns.map((column) => [column, row.inputs[column] ?? '']),
    )
  activeTab.value = 'ledger'
  dirty.value = false
  materialQuery.value = ''
}

async function createLedger() {
  const id = account.value?.id,
    document = selectedDocument.value,
    token = generation
  if (
    !id ||
    !document ||
    !snapshot.value ||
    busy.value ||
    !(await discard()) ||
    !current(token, id)
  )
    return
  busy.value = 'create'
  error.value = ''
  try {
    const { data } = await inventoryApi.createLedger(
      id,
      document.id,
      controller.signal,
    )
    if (!current(token, id)) return
    applyLedger(data)

    await loadHistory(token, id)
  } catch (cause) {
    if (current(token, id)) error.value = errorMessage(cause)
  } finally {
    if (current(token, id)) busy.value = null
  }
}

async function openLedger(summary: Pick<LedgerSummary, 'id'>) {
  const id = account.value?.id,
    token = generation
  if (!id || busy.value || !(await discard()) || !current(token, id)) return
  busy.value = 'open'
  error.value = ''
  ledger.value = null
  snapshot.value = null
  dirty.value = false
  try {
    const { data } = await inventoryApi.ledger(
      id,
      summary.id,
      controller.signal,
    )
    if (!current(token, id)) return
    applyLedger(data)
    emit('changed', data)
    selectedDocument.value =
      documents.value.find((item) => item.id === data.documentId) ?? null
  } catch (cause) {
    if (current(token, id)) error.value = errorMessage(cause)
  } finally {
    if (current(token, id)) busy.value = null
  }
}

async function save() {
  const id = account.value?.id,
    value = ledger.value,
    token = generation
  if (!id || !value || busy.value) return
  const values: LedgerInputs = {}
  try {
    for (const row of value.rows) {
      const cells: Record<string, string | null> = {}
      for (const column of inputColumns) {
        const input = column === 'O' && !showPrices.value ? row.inputs.O : inputs[row.source.index]?.[column]
        const amount = parseQuantity(input || '')
        if (amount !== null) cells[column] = formatQuantity(amount)
      }
      if (Object.keys(cells).length) values[row.source.index] = cells
    }
  } catch {
    error.value = '请检查标红的单元格：仅支持有效数字，最多 8 位小数。'
    return
  }
  busy.value = 'save'
  error.value = ''
  try {
    const { data } = await inventoryApi.save(
      id,
      value.id,
      value.version,
      values,
      controller.signal,
    )
    if (!current(token, id)) return
    applyLedger(data)
    ElMessage.success('台账已保存到当前满意堡账号')
    await loadHistory(token, id)
  } catch (cause) {
    if (current(token, id)) error.value = errorMessage(cause)
  } finally {
    if (current(token, id)) busy.value = null
  }
}

async function exportFile(format: 'excel' | 'pdf') {
  if (!ledger.value || busy.value || exporting.value) return
  let data
  try {
    data = captureLedgerExport(ledger.value, inputs, account.value.username, dirty.value, showPrices.value)
  } catch {
    error.value = '请先修正标红单元格中的无效数字，再保存为文件。'
    return
  }
  exporting.value = true
  error.value = ''
  try {
    if (format === 'excel') await exportLedgerExcel(data)
    else await exportLedgerPdf(data)
  } catch {
    error.value = '文件生成失败，请稍后重试。'
  } finally { exporting.value = false }
}

function edit(index: number, column: string, event: Event) {
  inputs[index]![column] = (event.target as HTMLInputElement).value
  dirty.value = true
}
function openImport(kind: unknown) {
  const option = availableImports.value.find(option => option.kind === kind)
  if (option && ledger.value && !busy.value && !exporting.value) importKind.value = option.kind
}
function applyImport(value: InventoryImportPayload) {
  const target = ledger.value
  if (!target || busy.value || target.id !== value.ledgerId || account.value.id !== value.accountId) return
  const indices = new Set(target.rows.map(row => row.source.index))
  if (!value.changes.length || value.changes.some(change => !indices.has(change.index)
    || (inputs[change.index]?.[value.column] || '') !== change.before)) {
    ElMessage.warning('台账内容已变化，请核对预览后重新导入。')
    return
  }
  for (const change of value.changes) inputs[change.index]![value.column] = change.value
  dirty.value = true
  activeTab.value = 'ledger'
  importKind.value = null
  ElMessage.success(`已导入${{ C: '进货', E: '销售', I: '报废' }[value.column]}数量，共 ${value.changes.length} 行。请保存台账。`)
}
function focusCell(index: number, column: string) {
  grid.value
    ?.querySelector<HTMLInputElement>(
      `input[data-row="${index}"][data-column="${column}"]`,
    )
    ?.focus()
}
function keydown(event: KeyboardEvent, index: number, column: string) {
  const rows = visibleRows.value,
    position = rows.findIndex((row) => row.source.index === index),
    col = editableColumns.value.findIndex((item) => item === column)
  if (
    event.key === 'Enter' ||
    event.key === 'ArrowDown' ||
    event.key === 'ArrowUp'
  ) {
    event.preventDefault()
    const next = rows[position + (event.key === 'ArrowUp' ? -1 : 1)]
    if (next) focusCell(next.source.index, column)
  } else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
    const input = event.target as HTMLInputElement
    if (
      input.selectionStart !== input.selectionEnd ||
      (event.key === 'ArrowLeft'
        ? input.selectionStart !== 0
        : input.selectionStart !== input.value.length)
    )
      return
    const next = editableColumns.value[col + (event.key === 'ArrowLeft' ? -1 : 1)]
    if (next) {
      event.preventDefault()
      focusCell(index, next)
    }
  }
}
function paste(event: ClipboardEvent, index: number, column: string) {
  const text = event.clipboardData?.getData('text/plain') || ''
  if (!text.includes('\t') && !text.includes('\n')) return
  event.preventDefault()
  const lines = text
    .replace(/\r/g, '')
    .replace(/\n$/, '')
    .split('\n')
    .map((line) => line.split('\t'))
  const rowStart = visibleRows.value.findIndex(
      (row) => row.source.index === index,
    ),
    colStart = editableColumns.value.findIndex((item) => item === column)
  if (
    rowStart + lines.length > visibleRows.value.length ||
    lines.some(
      (line) =>
        colStart + line.length > editableColumns.value.length || line.some(invalidQuantity),
    )
  ) {
    error.value = '粘贴范围超出可填写区域或包含无效数字，未修改单元格。'
    return
  }
  lines.forEach((line, offset) =>
    line.forEach((value, col) => {
      inputs[visibleRows.value[rowStart + offset]!.source.index]![
        editableColumns.value[colStart + col]!
      ] = value.trim()
    }),
  )
  dirty.value = true
}

function beforeUnload(event: BeforeUnloadEvent) {
  if (dirty.value) {
    event.preventDefault()
    event.returnValue = ''
  }
}
onBeforeRouteLeave(discard)
onBeforeRouteUpdate((to, from) => {
  if (props.ledgerId && (to.params.accountId !== from.params.accountId || to.params.ledgerId !== from.params.ledgerId))
    return discard()
})
onMounted(async () => {
  window.addEventListener('beforeunload', beforeUnload)
  if (props.ledgerId) {
    await openLedger({ id: props.ledgerId })
    if (ledger.value && !selectedDocument.value)
      selectedDocument.value = {
        ...ledger.value.info,
        id: ledger.value.documentId,
        accountId: account.value.id,
        hasDetails: true,
        fetchedAt: ledger.value.updatedAt,
        ledgers: [],
      }
  } else if (props.initialSnapshot) {
    snapshot.value = props.initialSnapshot
  } else if (props.document) {
    await openDocument(props.document)
    if (props.autoCreate && snapshot.value) await createLedger()
  }
})
onBeforeUnmount(() => {
  generation++
  controller.abort()
  window.removeEventListener('beforeunload', beforeUnload)
})
defineExpose({ confirmClose: discard })
</script>
<template>
  <ElAlert
    v-if="error"
    :title="error"
    type="error"
    :closable="false"
    show-icon
    class="page-alert"
  />
  <p
    v-if="busy === 'detail' || busy === 'open'"
    role="status"
    class="description"
  >
    正在加载所选单据…
  </p>
  <section v-if="snapshot" class="surface inventory-section inventory-workbook" :class="{ 'inventory-workbook-detail': ledgerId || mobileCards }">
    <div class="section-toolbar">
      <div>
        <h2><InventoryLedgerName v-if="ledger" :ledger="ledger" :disabled="!!busy" @renamed="renamed" /><template v-else>盘点原始数据</template></h2>
        <p class="muted">
          账号：{{ account.username }} · {{ snapshot.info.storeName }} ·
          {{ snapshot.info.billNo }} · <span class="inventory-source-date">来源日期 {{ snapshot.info.busiDate }}</span>
        </p>
      </div>
      <div class="inventory-actions">
        <ElDropdown v-if="ledger && activeTab === 'ledger' && availableImports.length" trigger="click" :disabled="!!busy || exporting" @command="openImport">
          <ElButton :disabled="!!busy || exporting" aria-label="导入台账信息">导入 <span aria-hidden="true">▾</span></ElButton>
          <template #dropdown>
            <ElDropdownMenu>
              <ElDropdownItem v-for="option in availableImports" :key="option.kind" :command="option.kind">
                {{ option.label }}
              </ElDropdownItem>
            </ElDropdownMenu>
          </template>
        </ElDropdown>
        <ElButton
          v-if="ledger"
          type="primary"
          :loading="busy === 'save'"
          :disabled="!!busy || !dirty"
          @click="save"
          >保存台账</ElButton
        >
        <ElDropdown v-if="ledger" trigger="click" :disabled="!!busy || exporting" @command="exportFile">
          <ElButton :loading="exporting" :disabled="!!busy || exporting" aria-label="保存为文件">保存为 <span aria-hidden="true">▾</span></ElButton>
          <template #dropdown><ElDropdownMenu><ElDropdownItem command="excel">Excel（.xlsx）</ElDropdownItem><ElDropdownItem command="pdf">PDF（.pdf）</ElDropdownItem></ElDropdownMenu></template>
        </ElDropdown>
      </div>
    </div>
    <div class="inventory-tabs">
      <ElButton
        v-if="ledger"
        :type="activeTab === 'ledger' ? 'primary' : 'default'"
        @click="activeTab = 'ledger'"
        >网页台账{{ dirty ? ' · 未保存' : '' }}</ElButton
      ><ElButton
        :type="activeTab === 'raw' ? 'primary' : 'default'"
        @click="activeTab = 'raw'"
        >盘点原始数据</ElButton
      ><ElInput
        v-model="materialQuery"
        aria-label="搜索物料"
        placeholder="查找物料名称或编码"
        clearable
      />
    </div>
    <div class="inventory-grid-tools">
      <InventoryCalculator v-if="ledger && activeTab === 'ledger'" :key="ledger.id" :suspended="!!importKind" :inline-on-mobile="mobileCards" />
    </div>
    <template v-if="activeTab === 'ledger' && ledger">
      <div v-if="mobileCards" ref="grid" class="inventory-material-cards" role="region" aria-label="盘点台账物料">
        <article v-for="row in visibleRows" :key="row.source.index" class="inventory-material-card">
          <header>
            <h3>{{ row.source.name }}</h3>
            <p>{{ row.source.code }} · {{ row.source.unit }}</p>
          </header>
          <dl class="inventory-card-fields">
            <div v-for="[column, label] in displayedColumns" :key="column">
              <dt>{{ label }}</dt>
              <dd>
                <InventoryLedgerCell
                  :index="row.source.index"
                  :material="row.source.name"
                  :column="column"
                  :label="label"
                  :value="inputs[row.source.index]?.[column]"
                  :result="calculated.get(row.source.index)?.[column]"
                  :reference-price="row.referencePrice"
                  :disabled="!!busy"
                  @edit="edit(row.source.index, column, $event)"
                  @keydown="keydown($event, row.source.index, column)"
                  @paste="paste($event, row.source.index, column)"
                />
              </dd>
            </div>
          </dl>
        </article>
        <p v-if="!visibleRows.length" role="status" class="muted">没有匹配的物料</p>
      </div>
      <div v-else ref="grid" class="inventory-grid-scroll">
        <table class="inventory-grid" aria-label="盘点台账">
          <colgroup><col style="width: 196px" /><col v-for="[column] in displayedColumns" :key="column" /></colgroup>
          <thead>
            <tr>
              <th scope="col">物料 / 单位</th>
              <th
                v-for="[column, label] in displayedColumns"
                :key="column"
                :data-label="label"
                scope="col"
              >
                {{ label }}
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in visibleRows" :key="row.source.index">
              <th scope="row">
                <span class="inventory-material-name">{{ row.source.name }}</span>
                <small>{{ row.source.code }} · {{ row.source.unit }}</small>
              </th>
              <td
                v-for="[column, label] in displayedColumns"
                :key="column"
                :data-label="label"
                :class="{
                  'inventory-input-cell': inputColumns.includes(
                    column as (typeof inputColumns)[number],
                  ),
                }"
              >
                <InventoryLedgerCell
                  :index="row.source.index"
                  :material="row.source.name"
                  :column="column"
                  :label="label"
                  :value="inputs[row.source.index]?.[column]"
                  :result="calculated.get(row.source.index)?.[column]"
                  :reference-price="row.referencePrice"
                  :disabled="!!busy"
                  @edit="edit(row.source.index, column, $event)"
                  @keydown="keydown($event, row.source.index, column)"
                  @paste="paste($event, row.source.index, column)"
                />
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
    <div v-else-if="mobileCards" class="inventory-material-cards inventory-raw-cards" role="region" aria-label="盘点原始数据物料">
      <article v-for="row in rawRows" :key="row.index" class="inventory-material-card">
        <header>
          <h3>{{ row.name }}</h3>
          <p>{{ row.code }} · {{ row.unit }}</p>
        </header>
        <dl class="inventory-card-fields">
          <div><dt>{{ rawHeaders[3] }}</dt><dd>{{ row.factQty ?? '—' }}</dd></div>
          <div><dt>{{ rawHeaders[4] }}</dt><dd>{{ row.theryQty ?? '—' }}</dd></div>
          <div><dt>{{ rawHeaders[5] }}</dt><dd>{{ row.adjustedQty ?? '—' }}</dd></div>
          <div><dt>{{ rawHeaders[6] }}</dt><dd>{{ row.accQty ?? '—' }}</dd></div>
        </dl>
      </article>
      <p v-if="!rawRows.length" role="status" class="muted">没有匹配的物料</p>
    </div>
    <div v-else class="inventory-raw-wrap">
      <table class="users-table inventory-raw-table" aria-label="盘点原始数据">
        <colgroup><col style="width: 100px" /><col style="width: 220px" /><col style="width: 70px" /><col v-for="index in 4" :key="index" style="width: 100px" /></colgroup>
        <thead>
          <tr>
            <th>物料编码</th>
            <th>物料名称</th>
            <th>单位</th>
            <th>实盘数量</th>
            <th>理论数量</th>
            <th>调整数量</th>
            <th>累计数量</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rawRows" :key="row.index">
            <td :data-label="rawHeaders[0]">{{ row.code }}</td>
            <td :data-label="rawHeaders[1]">{{ row.name }}</td>
            <td :data-label="rawHeaders[2]">{{ row.unit }}</td>
            <td :data-label="rawHeaders[3]">{{ row.factQty ?? '—' }}</td>
            <td :data-label="rawHeaders[4]">{{ row.theryQty ?? '—' }}</td>
            <td :data-label="rawHeaders[5]">{{ row.adjustedQty ?? '—' }}</td>
            <td :data-label="rawHeaders[6]">{{ row.accQty ?? '—' }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
  <InventoryImportDrawer v-if="ledger && importKind" :key="`${account.id}-${ledger.id}-${importKind}`" :kind="importKind" :account="account" :ledger="ledger" :inputs="inputs" @close="importKind = null" @apply="applyImport" />
</template>
