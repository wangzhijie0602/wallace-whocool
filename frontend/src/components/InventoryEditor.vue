<script setup lang="ts">
import { useMediaQuery } from '../composables/useMediaQuery'
import { useDraftAutosave } from '../composables/useDraftAutosave'
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElDropdown,
  ElDropdownMenu,
  ElDropdownItem,
  ElInput,
  ElMessage,
} from 'element-plus'
import type { ManyibaoAccount } from '../api/manyibao'
import {
  inventoryApi,
  createLedgerFromDocument,
  inventoryLedgerPath,
  type InventoryDocument,
  type InventoryLedger,
  type LedgerSummary,
  type LedgerChanges,
} from '../api/inventory'
import {
  calculateInventoryRow,
  formatQuantity,
  inputColumns,
  editableLedgerColumns,
  invalidQuantity,
  visibleLedgerColumns,
  parseQuantity,
} from '../utils/inventory-calculator'
import { errorMessage } from '../api/errors'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import RecordAnalysis from './RecordAnalysis.vue'
import InventoryLedgerName from './InventoryLedgerName.vue'
import InventoryLedgerCell from './InventoryLedgerCell.vue'
import InventoryRawData from './InventoryRawData.vue'
import { notifyLedgerChanged } from '../utils/inventory-events'
import { captureLedgerExport, exportLedgerExcel, exportLedgerPdf } from '../utils/inventory-export'
import InventoryImportDrawer from './InventoryImportDrawer.vue'
import type { InventoryImportKind, InventoryImportPayload } from '../utils/inventory-import'
import { useAuthStore } from '../stores/auth'
import { viewUnitPricePermission } from '../utils/roles'

const auth = useAuthStore()
const showPrices = computed(() => auth.can(viewUnitPricePermission))
const advancedOpen = ref(false)
const advancedColumns = new Set(['K', 'L', 'M', 'N', 'O', 'P'])
const displayedColumns = computed(() => visibleLedgerColumns(showPrices.value)
  .filter(([column]) => advancedOpen.value || !advancedColumns.has(column)))
const editableColumns = computed(() => editableLedgerColumns.filter(column => showPrices.value || column !== 'O'))
// 方向键只走可见列，草稿恢复和保存仍包含已收起的字段。
const visibleEditableColumns = computed(() => editableColumns.value
  .filter(column => displayedColumns.value.some(([displayed]) => displayed === column)))
const props = defineProps<{
  account: ManyibaoAccount
  document?: InventoryDocument
  ledgerId?: string
}>()
const emit = defineEmits<{ changed: [ledger: InventoryLedger] }>()
const account = computed(() => props.account)
const ledger = ref<InventoryLedger | null>(null)
const rawDataOpen = ref(false)
watch(() => auth.showDebugInfo, enabled => {
  if (!enabled) rawDataOpen.value = false
})
const inputs = reactive<Record<string, Record<string, string>>>({})
const error = ref(''),
  busy = ref<'create' | 'open' | null>(null)
interface CellEdit { index: number; column: string; value: string }
interface CellChange extends CellEdit { before: string }
const undoStack = ref<CellChange[][]>([])
const redoStack = ref<CellChange[][]>([])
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
const autosave = useDraftAutosave({
  read: () => JSON.stringify(inputs),
  restore(raw) {
    const draft = JSON.parse(raw)
    const changes = (ledger.value?.rows || []).flatMap(row => editableColumns.value.flatMap(column => {
      const value = draft?.[row.source.index]?.[column]
      return typeof value === 'string' ? [{ index: row.source.index, column, value }] : []
    }))
    applyEdits(changes, false)
  },
  prepare: prepareChanges,
  // 无备注时沿用旧草稿的数量签名，兼容升级前缓存的草稿。
  signature: changes => JSON.stringify(Object.keys(changes.remarks).length ? changes : changes.inputs),
  save(version, values, exit) {
    const value = ledger.value
    if (!value) return
    const id = account.value.id, token = generation
    const request = exit
      ? exit<InventoryLedger>(inventoryLedgerPath(id, value.id), { version, ...values })
      : inventoryApi.save(id, value.id, version, values).then(({ data }) => data)
    return request?.then(data => {
      // 保存响应只更新服务端快照，保留请求在途时用户新输入的值和当前视图。
      if (current(token, id) && ledger.value?.id === data.id) {
        ledger.value = data
        void loadHistory(token, id)
      }
      return data.version
    })
  },
})
const { dirty, saving, conflict, error: saveError, storageError, leave: confirmClose, reloadServer } = autosave
async function loadHistory(token = generation, id = account.value.id) {
  if (current(token, id) && ledger.value) {
    emit('changed', ledger.value)
    notifyLedgerChanged(ledger.value)
  }
}
function renamed(value: LedgerSummary) {
  if (!ledger.value || ledger.value.id !== value.id) return
  Object.assign(ledger.value, value)
  autosave.updateVersion(value.version)
  emit('changed', ledger.value)
  notifyLedgerChanged(value)
}
function applyLedger(value: InventoryLedger) {
  if (ledger.value?.id !== value.id) rawDataOpen.value = false
  ledger.value = value
  Object.keys(inputs).forEach((key) => delete inputs[key])
  for (const row of value.rows)
    inputs[row.source.index] = {
      ...Object.fromEntries(inputColumns.map(column => [column, row.inputs[column] ?? ''])),
      remark: row.remark ?? '',
    }
  resetHistory()
  autosave.open(`inventory:${value.accountId}:${value.id}`, value.version)
  materialQuery.value = ''
}

async function createLedger(document: InventoryDocument) {
  const id = account.value.id, token = generation
  busy.value = 'create'
  try {
    const { ledger: data, noticeId } = await createLedgerFromDocument(id, document, controller.signal)
    if (!current(token, id)) return
    applyLedger(data)
    acknowledgeViewed(noticeId, controller.signal, () => current(token, id) && ledger.value?.id === data.id)
    await loadHistory(token, id)
  } catch (cause) {
    if (current(token, id)) {
      error.value = errorMessage(cause)
      acknowledgeTaskError(cause, controller.signal, () => current(token, id) && Boolean(error.value))
    }
  } finally {
    if (current(token, id)) busy.value = null
  }
}

async function openLedger(ledgerId: string) {
  const id = account.value.id, token = generation
  busy.value = 'open'
  try {
    const { data } = await inventoryApi.ledger(
      id,
      ledgerId,
      controller.signal,
    )
    if (!current(token, id)) return
    applyLedger(data)
    emit('changed', data)
  } catch (cause) {
    if (current(token, id)) error.value = errorMessage(cause)
  } finally {
    if (current(token, id)) busy.value = null
  }
}

function prepareChanges(): LedgerChanges | null {
  const value = ledger.value
  if (!value) return null
  const changes: LedgerChanges = { inputs: {}, remarks: {} }
  try {
    for (const row of value.rows) {
      const cells: Record<string, string | null> = {}
      for (const column of inputColumns) {
        const input = column === 'O' && !showPrices.value ? row.inputs.O : inputs[row.source.index]?.[column]
        const amount = parseQuantity(input || '')
        if (amount !== null) cells[column] = formatQuantity(amount)
      }
      if (Object.keys(cells).length) changes.inputs[row.source.index] = cells
      const remark = inputs[row.source.index]?.remark
      if (remark) changes.remarks[row.source.index] = remark
    }
  } catch {
    return null
  }
  return changes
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
  applyEdits([{ index, column, value: (event.target as HTMLInputElement).value }])
}
function applyEdits(changes: CellEdit[], persist = true) {
  const operation: CellChange[] = []
  for (const change of changes) {
    const { index, column, value } = change
    const before = inputs[index]![column] ?? ''
    if (value === before) continue
    operation.push({ ...change, before })
    inputs[index]![column] = value
  }
  if (!operation.length) return
  // 一次粘贴或导入记为一项操作。新编辑会清除重做记录，只保留最近 100 次操作。
  undoStack.value = [...undoStack.value.slice(-99), operation]
  redoStack.value = []
  if (persist) autosave.changed()
}
function resetHistory() {
  undoStack.value = []
  redoStack.value = []
}
function moveHistory(action: 'undo' | 'redo') {
  if (busy.value) return
  const undoing = action === 'undo'
  const source = undoing ? undoStack : redoStack
  const target = undoing ? redoStack : undoStack
  const changes = source.value.at(-1)
  if (!changes) return
  for (const { index, column, value, before } of changes) {
    inputs[index]![column] = undoing ? before : value
  }
  source.value = source.value.slice(0, -1)
  target.value = [...target.value, changes]
  autosave.changed()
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
  applyEdits(value.changes.map(change => ({ index: change.index, column: value.column, value: change.value })))
  importKind.value = null
  ElMessage.success(`已导入${{ C: '进货', E: '销售', I: '报废' }[value.column]}数量，共 ${value.changes.length} 行。`)
}
function focusCell(index: number, column: string) {
  grid.value
    ?.querySelector<HTMLInputElement>(
      `input[data-row="${index}"][data-column="${column}"]`,
    )
    ?.focus()
}
function keydown(event: KeyboardEvent, index: number, column: string) {
  // 输入法确认候选字时，Enter 和方向键仍由输入法处理。
  if (event.isComposing) return
  const key = event.key.toLowerCase()
  if (!event.altKey && (event.ctrlKey || event.metaKey) && key === 'z') {
    event.preventDefault()
    moveHistory(event.shiftKey ? 'redo' : 'undo')
    return
  }
  if (!event.altKey && event.ctrlKey && !event.shiftKey && key === 'y') {
    event.preventDefault()
    moveHistory('redo')
    return
  }
  const rows = visibleRows.value,
    position = rows.findIndex((row) => row.source.index === index),
    col = visibleEditableColumns.value.findIndex((item) => item === column)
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
    const next = visibleEditableColumns.value[col + (event.key === 'ArrowLeft' ? -1 : 1)]
    if (next) {
      event.preventDefault()
      focusCell(index, next)
    }
  }
}
function paste(event: ClipboardEvent, index: number, column: string) {
  if (column === 'remark') return
  const text = event.clipboardData?.getData('text/plain') || ''
  if (!text.includes('\t') && !text.includes('\n')) return
  event.preventDefault()
  const lines = text
    .replace(/\r/g, '')
    .replace(/\n$/, '')
    .split('\n')
    .map((line) => line.split('\t'))
  // 多格粘贴只填数量列，备注使用文本框原生粘贴。
  const quantityColumns = visibleEditableColumns.value.filter(item => item !== 'remark')
  const rowStart = visibleRows.value.findIndex(
      (row) => row.source.index === index,
    ),
    colStart = quantityColumns.findIndex((item) => item === column)
  if (
    rowStart + lines.length > visibleRows.value.length ||
    lines.some(
      (line) =>
        colStart + line.length > quantityColumns.length || line.some(invalidQuantity),
    )
  ) {
    error.value = '粘贴范围超出可填写区域或包含无效数字，未修改单元格。'
    return
  }
  applyEdits(lines.flatMap((line, offset) => line.map((value, col) => ({
    index: visibleRows.value[rowStart + offset]!.source.index,
    column: quantityColumns[colStart + col]!,
    value: value.trim(),
  }))))
}

onBeforeRouteLeave(confirmClose)
onBeforeRouteUpdate((to, from) => {
  if (props.ledgerId && (to.params.accountId !== from.params.accountId || to.params.ledgerId !== from.params.ledgerId))
    return confirmClose()
})
onMounted(() => {
  if (props.ledgerId) void openLedger(props.ledgerId)
  else if (props.document) void createLedger(props.document)
})
onBeforeUnmount(() => {
  generation++
  controller.abort()
})
defineExpose({ confirmClose })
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
  <ElAlert v-if="saveError" :title="saveError" type="error" :closable="false" show-icon class="page-alert">
    <ElButton v-if="conflict" link type="primary" @click="reloadServer">使用服务器版本</ElButton>
  </ElAlert>
  <ElAlert v-if="storageError" title="本机草稿缓存不可用，请等待自动保存后再离开。" type="warning" :closable="false" show-icon class="page-alert" />
  <p
    v-if="busy"
    role="status"
    class="description"
  >
    {{ busy === 'create' ? '正在生成台账…' : '正在加载台账…' }}
  </p>
  <section v-if="ledger" class="surface inventory-section inventory-workbook" :class="{ 'inventory-workbook-detail': ledgerId || mobileCards }">
    <div class="section-toolbar">
      <div>
        <h2><InventoryLedgerName :ledger="ledger" :disabled="saving" @renamed="renamed" /></h2>
      </div>
      <div class="inventory-actions">
        <ElButton v-if="auth.showDebugInfo" class="inventory-raw-toggle" :aria-pressed="rawDataOpen"
          :type="rawDataOpen ? 'primary' : 'default'" @click="rawDataOpen = !rawDataOpen">
          {{ rawDataOpen ? '返回网页台账' : '盘点原始数据' }}
        </ElButton>
        <RecordAnalysis kind="inventory" :account-id="ledger.accountId" :record="ledger"
          :disabled="!!busy || dirty || saving || !!conflict || !!saveError" />
        <ElDropdown v-if="availableImports.length" trigger="click" :disabled="exporting" @command="openImport">
          <ElButton :disabled="!!busy || exporting" aria-label="导入台账信息">导入 <span aria-hidden="true">▾</span></ElButton>
          <template #dropdown>
            <ElDropdownMenu>
              <ElDropdownItem v-for="option in availableImports" :key="option.kind" :command="option.kind">
                {{ option.label }}
              </ElDropdownItem>
            </ElDropdownMenu>
          </template>
        </ElDropdown>
        <ElDropdown trigger="click" :disabled="exporting" @command="exportFile">
          <ElButton :loading="exporting" :disabled="!!busy || exporting" aria-label="保存为文件">保存为 <span aria-hidden="true">▾</span></ElButton>
          <template #dropdown><ElDropdownMenu><ElDropdownItem command="excel">Excel（.xlsx）</ElDropdownItem><ElDropdownItem command="pdf">PDF（.pdf）</ElDropdownItem></ElDropdownMenu></template>
        </ElDropdown>
      </div>
    </div>
    <div class="inventory-search">
      <ElInput
        v-model="materialQuery"
        aria-label="搜索物料"
        placeholder="查找物料名称或编码"
        clearable
      />
      <ElButton v-if="!rawDataOpen" class="inventory-advanced-button" :type="advancedOpen ? 'primary' : 'default'" plain
        :aria-expanded="advancedOpen" @click="advancedOpen = !advancedOpen">
        {{ advancedOpen ? '收起高级列' : '展开高级列' }}
        <span class="inventory-advanced-chevron" aria-hidden="true"></span>
      </ElButton>
    </div>
    <InventoryRawData v-if="auth.showDebugInfo && rawDataOpen" :rows="visibleRows.map(row => row.source)" />
    <div v-else-if="mobileCards" ref="grid" class="inventory-material-cards" role="region" aria-label="盘点台账物料">
      <article v-for="row in visibleRows" :key="row.source.index" class="inventory-material-card">
        <header>
          <h3>{{ row.source.name }}</h3>
          <p>{{ row.source.code }} · {{ row.source.unit }}</p>
        </header>
        <dl class="inventory-card-fields">
          <div v-for="[column, label] in displayedColumns" :key="column" :class="{ 'inventory-remark-cell': column === 'remark' }">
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
      <table class="inventory-grid" aria-label="盘点台账" :style="{ '--inventory-quantity-column-count': displayedColumns.length - 1 }">
        <colgroup><col style="width: 196px" /><col v-for="[column] in displayedColumns" :key="column" :class="{ 'inventory-remark-column': column === 'remark' }" /></colgroup>
        <thead>
          <tr>
            <th scope="col">物料 / 单位</th>
            <th
              v-for="[column, label] in displayedColumns"
              :key="column"
              :data-label="label"
              :class="{ 'inventory-remark-cell': column === 'remark' }"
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
                'inventory-input-cell': editableLedgerColumns.some(editable => editable === column),
                'inventory-remark-cell': column === 'remark',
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
  </section>
  <InventoryImportDrawer v-if="ledger && importKind" :key="`${account.id}-${ledger.id}-${importKind}`" :kind="importKind" :account="account" :ledger="ledger" :inputs="inputs" @close="importKind = null" @apply="applyImport" />
</template>

<style scoped>
@media (max-width: 760px) {
  .inventory-raw-toggle { grid-column: 1 / -1; min-height: 44px; }
}
</style>
