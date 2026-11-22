<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, onBeforeRouteLeave, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElCheckbox, ElDatePicker, ElMessage, ElMessageBox, ElPagination } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import WorkHoursRecordName from '../components/WorkHoursRecordName.vue'
import NewTabIcon from '../components/NewTabIcon.vue'
import { workHoursApi, type WorkHoursRecord } from '../api/work-hours'
import { errorMessage } from '../api/errors'
import { listenWorkHoursChanged, notifyWorkHoursChanged } from '../utils/work-hours-events'

const MAX_WORKBOOK_BYTES = 10 * 1024 * 1024
const pageSize = ref(10)
const router = useRouter()
const tab = ref<'records' | 'calculate'>('records'), records = ref<WorkHoursRecord[]>([])
const total = ref(0), page = ref(1), loading = ref(false), listError = ref('')
const file = ref<File | null>(null), fileInput = ref<HTMLInputElement | null>(null)
const tripleEnabled = ref(false), tripleDates = ref<string[]>([])
const calculating = ref(false), uploadError = ref(''), deleting = ref('')
let alive = true, generation = 0, controller: AbortController | undefined
let unlisten: (() => void) | undefined
watch([tripleEnabled, tripleDates], () => { uploadError.value = '' }, { deep: true })
async function loadRecords(target = page.value) {
  controller?.abort(); controller = new AbortController(); const token = ++generation
  loading.value = true; listError.value = ''
  try {
    const { data } = await workHoursApi.list(target, controller.signal)
    if (!alive || token !== generation) return
    const lastPage = Math.max(1, Math.ceil(data.total / data.size))
    // 删除可使当前页越界。页码仍有效时保留该页，避免重复请求同一个空页。
    if (target > lastPage && !data.items.length) {
      await loadRecords(lastPage)
      return
    }
    records.value = data.items
    total.value = data.total
    page.value = data.page
    pageSize.value = data.size
  } catch (cause) { if (alive && token === generation) listError.value = errorMessage(cause) }
  finally { if (alive && token === generation) loading.value = false }
}
function chooseFile(event: Event) {
  const chosen = (event.target as HTMLInputElement).files?.[0]
  uploadError.value = ''; file.value = null
  if (!chosen) return
  if (!/\.xlsx$/i.test(chosen.name)) uploadError.value = '请上传普通 .xlsx 文件，旧 .xls、宏工作簿请先另存为 .xlsx。'
  else if (!chosen.size || chosen.size > MAX_WORKBOOK_BYTES) uploadError.value = '请选择不超过 10 MB 的非空 Excel 文件。'
  else file.value = chosen
  if (!file.value && fileInput.value) fileInput.value.value = ''
}
async function calculate() {
  if (calculating.value) return
  uploadError.value = ''
  if (!file.value) { uploadError.value = '请先选择考勤 Excel 文件。'; return }
  if (tripleEnabled.value && !tripleDates.value?.length) { uploadError.value = '已启用三薪计算，请至少选择一个三薪日期。'; return }
  calculating.value = true
  try {
    const { data } = await workHoursApi.calculate(file.value, tripleEnabled.value ? tripleDates.value : [])
    notifyWorkHoursChanged()
    if (!alive) return
    ElMessage.success('计算完成，已保存到我的工时')
    file.value = null
    if (fileInput.value) fileInput.value.value = ''
    calculating.value = false
    await router.push({ name: 'work-hours-detail', params: { recordId: data.record.id } })
  } catch (cause) { if (alive) uploadError.value = errorMessage(cause) }
  finally { if (alive) calculating.value = false }
}
function renamed(record: WorkHoursRecord) { records.value = records.value.map(item => item.id === record.id ? record : item) }
async function remove(record: WorkHoursRecord) {
  if (deleting.value) return
  deleting.value = record.id
  try {
    await ElMessageBox.confirm(`确定删除工时记录“${record.name}”吗？上传文件与计算结果将一并删除，删除后无法恢复。`, '删除工时记录', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消',
    })
    if (!alive) return
    await workHoursApi.remove(record.id, record.version)
    if (!alive) return
    notifyWorkHoursChanged(); ElMessage.success('工时记录已删除')
  } catch (cause) {
    if (alive && cause !== 'cancel' && cause !== 'close') {
      const message = errorMessage(cause)
      await loadRecords(); listError.value = message
    }
  } finally { if (alive) deleting.value = '' }
}
onBeforeRouteLeave(() => !calculating.value)
onMounted(() => { void loadRecords(); unlisten = listenWorkHoursChanged(() => { void loadRecords() }) })
onBeforeUnmount(() => { alive = false; generation++; controller?.abort(); unlisten?.() })
</script>

<template>
  <AppShell>
    <div class="inventory-subnav" role="tablist" aria-label="工时子页面">
      <ElButton id="hours-records-tab" role="tab" :aria-selected="tab === 'records'" aria-controls="hours-records" :type="tab === 'records' ? 'primary' : 'default'" @click="tab = 'records'">我的工时</ElButton>
      <ElButton id="hours-calculate-tab" role="tab" :aria-selected="tab === 'calculate'" aria-controls="hours-calculate" :type="tab === 'calculate' ? 'primary' : 'default'" @click="tab = 'calculate'">工时计算</ElButton>
    </div>
    <section v-show="tab === 'records'" id="hours-records" class="surface hours-panel" role="tabpanel" aria-labelledby="hours-records-tab" :aria-busy="loading">
      <div class="section-toolbar"><h2>我的工时 <span class="count-label">共 {{ total }} 条</span></h2></div>
      <ElAlert v-if="listError" :title="listError" type="error" :closable="false" show-icon class="page-alert" />
      <p v-if="loading && !records.length" class="description" role="status">正在读取工时记录…</p>
      <p v-else-if="!records.length && total > 0 && !listError" class="description" role="status">当前页没有工时记录。</p>
      <div v-else-if="!records.length && !listError" class="hours-empty"><h3>还没有工时记录</h3><p>上传考勤 Excel，计算结果会自动保存到这里。</p><ElButton type="primary" @click="tab = 'calculate'">开始计算</ElButton></div>
      <div v-if="records.length" class="hours-table-wrap mobile-record-scroll">
        <table class="data-table hours-records-table mobile-record-list" role="table" aria-label="我的工时">
          <thead role="rowgroup"><tr role="row"><th role="columnheader">工时名称</th><th role="columnheader">考勤日期</th><th role="columnheader">员工数</th><th role="columnheader">计薪工时</th><th role="columnheader">操作</th></tr></thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="record in records" :key="record.id">
              <td role="cell" data-mobile="title"><WorkHoursRecordName :record="record" :disabled="!!deleting" @renamed="renamed" /></td>
              <td role="cell" data-mobile="field" data-label="考勤日期"><time :datetime="record.startDate">{{ record.startDate }}</time> 至 <time :datetime="record.endDate">{{ record.endDate }}</time></td>
              <td role="cell" data-mobile="field" data-label="员工数">{{ record.employeeCount }} 人</td>
              <td role="cell" data-mobile="field" data-label="计薪工时">{{ record.totalHours }} 小时</td>
              <td role="cell" class="hours-actions" data-mobile="actions">
                <RouterLink class="text-link mobile-record-action" :to="{ name: 'work-hours-detail', params: { recordId: record.id } }" target="_blank" rel="noopener" :aria-label="`打开工时 ${record.name}`">打开工时<NewTabIcon /></RouterLink>
                <ElButton text type="danger" :aria-label="`删除工时 ${record.name}`" :loading="deleting === record.id" :disabled="!!deleting || loading" @click="remove(record)">删除</ElButton>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <ElPagination v-if="total > pageSize" layout="prev, pager, next" :total="total" :page-size="pageSize" :current-page="page" :disabled="loading" @current-change="value => loadRecords(value)" />
    </section>
    <section v-show="tab === 'calculate'" id="hours-calculate" class="surface hours-panel" role="tabpanel" aria-labelledby="hours-calculate-tab" :aria-busy="calculating">
      <h2>工时计算</h2>
      <p class="description">上传考勤原始记录，计算完成后自动保存到“我的工时”。</p>
      <div class="hours-upload-box">
        <label for="hours-file" class="hours-file-label">考勤 Excel</label>
        <input id="hours-file" ref="fileInput" type="file" accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" :disabled="calculating" aria-describedby="hours-file-help" @change="chooseFile" />
        <p v-if="file" class="hours-file-chosen">已选择：{{ file.name }}（{{ (file.size / 1024).toFixed(1) }} KB）</p>
        <p id="hours-file-help" class="muted">普通 .xlsx 文件，最大 10 MB。读取“原始记录”工作表。</p>
      </div>
      <div class="hours-triple-controls">
        <ElCheckbox v-model="tripleEnabled" :disabled="calculating">三薪计算</ElCheckbox>
        <label v-if="tripleEnabled" class="hours-triple-dates"><span>三薪日期</span><ElDatePicker v-model="tripleDates" type="dates" value-format="YYYY-MM-DD" format="YYYY-MM-DD" placeholder="选择日期，可跨月多选" popper-class="responsive-date-popper" aria-label="三薪日期" :disabled="calculating" /></label>
        <p v-if="tripleEnabled" class="muted">按所选自然日统计实际工时，包含前一天跨夜进入的时段，工时不乘以 3。</p>
      </div>
      <ElAlert v-if="uploadError" :title="uploadError" type="error" :closable="false" show-icon class="hours-upload-error" />
      <div class="hours-calculate-actions"><ElButton type="primary" :loading="calculating" :disabled="!file" @click="calculate">计算并保存工时</ElButton><span v-if="calculating" class="muted" role="status">正在上传、计算并保存，请保持页面打开…</span></div>
    </section>
  </AppShell>
</template>

<style scoped>
.hours-panel { min-width: 0; }
.hours-empty { padding: 48px 12px; text-align: center; color: #6b7d73; }
.hours-empty h3 { color: #203c37; }
.hours-table-wrap { overflow-x: auto; border: 1px solid #e0e7df; border-radius: 8px; }
.hours-records-table { width: 100%; min-width: 950px; border-collapse: collapse; font-size: 14px; }
.hours-records-table :is(th, td) { text-align: left; }
.hours-records-table :is(th, td):nth-child(2) { text-align: center; }
.hours-records-table :is(th, td):is(:nth-child(3), :nth-child(4)) { text-align: right; font-variant-numeric: tabular-nums; }
.hours-records-table :is(th, td):last-child { text-align: right; }
.hours-records-table th { background: #f5f8f3; font-weight: 600; }
.hours-records-table th, .hours-records-table td { padding: 14px 16px; border-bottom: 1px solid #e7ede8; }
.hours-records-table tbody tr:last-child td { border-bottom: 0; }
.hours-records-table td:first-child { min-width: 420px; }
.hours-records-table th:not(:first-child), .hours-records-table td:not(:first-child) { width: 1%; white-space: nowrap; }
.hours-records-table :deep(.inventory-name-with-edit) { display: inline-flex; align-items: center; white-space: nowrap; overflow-wrap: normal; }
.hours-records-table :deep(.inventory-name-edit) { flex-shrink: 0; }
.hours-actions { white-space: nowrap; }
.hours-panel .el-pagination { margin-top: 22px; }
.hours-upload-box { padding: 28px; border: 1px dashed #9bb4a6; border-radius: 10px; background: #f7faf6; }
.hours-file-label { display: block; margin-bottom: 16px; font-weight: 600; }
.hours-upload-box input { max-width: 100%; font: inherit; font-size: 14px; }
.hours-upload-box input::file-selector-button { padding: 10px 16px; margin-right: 14px; border: 1px solid #b1c3b8; border-radius: 6px; background: white; color: #25675a; cursor: pointer; }
.hours-file-chosen { font-size: 14px; overflow-wrap: anywhere; }
.hours-upload-box .muted { margin: 18px 0 0; line-height: 1.8; }
.hours-triple-controls { margin: 22px 0; }
.hours-triple-dates { display: flex; align-items: center; flex-wrap: wrap; gap: 14px; margin-top: 12px; font-size: 14px; }
.hours-triple-controls .muted { line-height: 1.8; }
.hours-calculate-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 16px; margin-top: 22px; }
.hours-upload-error { white-space: pre-line; }
@media (max-width: 760px) {
  .hours-panel, .hours-upload-box { padding: 16px; }
  .hours-file-label { margin-bottom: 12px; }
  .hours-upload-box input::file-selector-button { min-height: 44px; }
  .hours-triple-controls :deep(.el-checkbox) { min-height: 44px; }
  .hours-triple-dates { display: grid; gap: 8px; }
  .hours-triple-dates :deep(.el-date-editor) { width: 100%; min-height: 44px; }
  .hours-calculate-actions > .el-button { width: 100%; min-height: 44px; }
  .hours-records-table :deep(.inventory-name-with-edit) { white-space: normal; overflow-wrap: anywhere; }
}
</style>
