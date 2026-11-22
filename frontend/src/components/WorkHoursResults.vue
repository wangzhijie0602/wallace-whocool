<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDropdown, ElDropdownItem, ElDropdownMenu, ElMessageBox, ElOption, ElPagination, ElSelect, ElTooltip } from 'element-plus'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { workHoursApi } from '../api/work-hours'
import { errorMessage } from '../api/errors'
import { useMediaQuery } from '../composables/useMediaQuery'
import { managerWorkHoursPay, normalizeHourlyRate, sumWorkHours, sumWorkHoursWages, workHoursWage } from '../utils/work-hours-pay'
import { notifyWorkHoursChanged } from '../utils/work-hours-events'
import type { WorkHoursDetail, WorkHoursPerson, WorkHoursHourlyRates } from '../types/work-hours'

const props = defineProps<{ report: WorkHoursDetail }>()
const emit = defineEmits<{ 'rate-status': [status: string]; 'rates-saved': [value: WorkHoursHourlyRates]; 'total-hours': [value: string]; 'total-subsidy': [value: string | null] }>()
type Tab = 'summary' | 'subsidy' | 'night' | 'triple' | 'daily' | 'pairs' | 'anomalies' | 'source'
type DisplayRow = Record<string, string | number>
const tab = ref<Tab>('summary'), page = ref(1)
const tapTooltips = useMediaQuery('(max-width: 760px), (hover: none)')
const advancedOpen = ref(false)
const advancedDropdown = ref<InstanceType<typeof ElDropdown>>()
const advancedIds = new Set<Tab>(['night', 'triple', 'daily', 'pairs', 'source'])
const hourlyRates = ref<Record<string, string>>({}), savedRates = ref('[]'), rateVersion = ref(0)
const ratesSaving = ref(false), ratesError = ref(''), saveUncertain = ref(false)
const managers = ref<Record<string, boolean>>({})
const subsidyStandard = ref('3')
const totalSubsidy = computed(() => workHoursWage(props.report.record.subsidyDays, subsidyStandard.value))
watch(totalSubsidy, value => emit('total-subsidy', value), { immediate: true })
let ratesGeneration = 0, alive = true
let autoSaveTimer: ReturnType<typeof setTimeout> | undefined
let saveTask: Promise<void> | null = null
const selectedEmployees = ref<string[]>([])
const selectedDepartments = ref<string[]>([])
const calculation = computed(() => props.report.calculation)
const hasTriple = computed(() => calculation.value.tripleDates.length > 0)
const tabs = computed(() => [
  { id: 'summary' as Tab, label: '工时汇总' }, { id: 'subsidy' as Tab, label: '高低温补贴' },
  { id: 'night' as Tab, label: '夜宵工时' }, ...(hasTriple.value ? [{ id: 'triple' as Tab, label: '三薪工时' }] : []),
  { id: 'daily' as Tab, label: '每日工时' }, { id: 'pairs' as Tab, label: '配对明细' },
  { id: 'anomalies' as Tab, label: `异常打卡（${props.report.record.anomalyCount}）` }, { id: 'source' as Tab, label: '原始记录' },
])
const title = computed(() => tabs.value.find(item => item.id === tab.value)?.label || '工时汇总')
const primaryTabs = computed(() => tabs.value.filter(item => !advancedIds.has(item.id)))
const advancedTabs = computed(() => tabs.value.filter(item => advancedIds.has(item.id)))
const dateTime = (value: string) => value.replace('T', ' ')
const personKey = (person: WorkHoursPerson) => JSON.stringify([person.name, person.userId, person.department])
const identity = (person: WorkHoursPerson): DisplayRow => ({ employeeKey: personKey(person), name: person.name, userId: person.userId, department: person.department || '' })
const managerPay = computed(() => {
  const daily = new Map<string, number[]>()
  for (const row of calculation.value.daily) {
    const key = personKey(row.employee)
    if (!managers.value[key]) continue
    if (!daily.has(key)) daily.set(key, [])
    daily.get(key)!.push(row.rawHours)
  }
  return new Map([...daily].map(([key, hours]) => [key, managerWorkHoursPay(hours)]))
})
const employeeHours = (person: WorkHoursPerson, hours: number) => managers.value[personKey(person)] ? managerPay.value.get(personKey(person))?.hours || 0 : hours
const allTotalHours = computed(() => sumWorkHours(calculation.value.employees.map(row => employeeHours(row.employee, row.hours))))
watch(allTotalHours, value => emit('total-hours', value), { immediate: true })
const common = [{ key: 'name', label: '姓名' }, { key: 'userId', label: 'UserId' }, { key: 'department', label: '部门' }]
const hoursColumn = { key: 'hours', label: '计薪工时（小时）' }
const numericColumns = new Set([
  'hours', 'hourlyRate', 'wage', 'nightHours', 'tripleHours', 'subsidyDays', 'standard', 'subsidyAmount',
  'rawHours', 'punchCount', 'pairCount', 'number', 'sourceRow',
])
const timeColumns = new Set(['date', 'attendanceDate', 'punchTime', 'start', 'end', 'unmatched'])
function columnClass(key: string) {
  return numericColumns.has(key) ? 'numeric' : timeColumns.has(key) ? 'time-column' : ''
}
const columns = computed(() => {
  const suffix = {
    summary: [hoursColumn, { key: 'hourlyRate', label: '时薪 / 日薪（元）' }, { key: 'wage', label: '工资（元）' }, { key: 'nightHours', label: '夜宵工时（小时）' }, { key: 'tripleHours', label: '三薪工时（小时）' }],
    subsidy: [{ key: 'subsidyDays', label: '补贴天数' }, { key: 'standard', label: '补贴标准（元/天）' }, { key: 'subsidyAmount', label: '补贴金额（元）' }],
    night: [{ key: 'date', label: '考勤日期' }, { key: 'rawHours', label: '00–06 原始时长（小时）' }, hoursColumn, { key: 'segments', label: '覆盖时段' }],
    triple: [{ key: 'date', label: '三薪日期' }, { key: 'rawHours', label: '原始时长（小时）' }, hoursColumn, { key: 'segments', label: '覆盖时段' }],
    daily: [{ key: 'date', label: '考勤日期' }, { key: 'punchCount', label: '打卡次数' }, { key: 'pairCount', label: '配对组数' }, { key: 'rawHours', label: '原始时长（小时）' }, hoursColumn, { key: 'subsidyDays', label: '补贴天数' }, { key: 'punches', label: '当天全部打卡' }],
    pairs: [{ key: 'date', label: '考勤日期' }, { key: 'number', label: '组次' }, { key: 'start', label: '上班时间' }, { key: 'end', label: '下班时间' }, { key: 'hours', label: '时长（小时）' }],
    anomalies: [{ key: 'date', label: '考勤日期' }, { key: 'unmatched', label: '未成对时间' }, { key: 'reason', label: '原因' }, { key: 'punches', label: '当天全部打卡' }],
    source: [{ key: 'attendanceDate', label: '考勤日期' }, { key: 'punchTime', label: '考勤时间' }, { key: 'sourceRow', label: '原始行号' }],
  }
  return [...common.filter(column => !['summary', 'subsidy'].includes(tab.value) || column.key !== 'userId'), ...suffix[tab.value]]
})
const rows = computed<DisplayRow[]>(() => {
  const data = calculation.value
  switch (tab.value) {
    case 'summary': return data.employees.map(row => ({ ...identity(row.employee), hours: employeeHours(row.employee, row.hours), nightHours: row.nightHours, tripleHours: row.tripleHours }))
    case 'subsidy': return data.employees.map(row => ({ ...identity(row.employee), subsidyDays: row.subsidyDays, standard: normalizeHourlyRate(subsidyStandard.value) ?? '—', subsidyAmount: workHoursWage(row.subsidyDays, subsidyStandard.value) ?? '—', subsidyDates: row.subsidyDates.join('、') || '—' }))
    case 'night': case 'triple': return data[tab.value].map(row => ({ ...identity(row.employee), date: row.date, rawHours: row.rawHours, hours: row.hours, segments: row.segments.map(segment => `${dateTime(segment.start)} 至 ${dateTime(segment.end)}`).join('\n') || '—' }))
    case 'daily': return data.daily.map(row => ({ ...identity(row.employee), date: row.date, punchCount: row.punchCount, pairCount: row.pairCount, rawHours: row.rawHours, hours: row.hours, subsidyDays: row.subsidyDays, punches: row.punches.map(dateTime).join('\n') }))
    case 'pairs': return data.pairs.map(row => ({ ...identity(row.employee), date: row.date, number: row.number, start: dateTime(row.start), end: dateTime(row.end), hours: row.hours }))
    case 'anomalies': return data.anomalies.map(row => ({ ...identity(row.employee), date: row.date, unmatched: dateTime(row.unmatched), reason: '当天打卡为奇数条，最后一条未参与配对', punches: row.punches.map(dateTime).join('\n') }))
    case 'source': return data.punches.map(row => ({ ...identity(row.employee), attendanceDate: row.attendanceDate, punchTime: dateTime(row.punchTime), sourceRow: row.sourceRow }))
  }
})
const employeeOptions = computed(() => [...new Map(calculation.value.employees.map(({ employee }) => [personKey(employee), employee])).entries()])
const departmentOptions = computed(() => [...new Set(calculation.value.employees.map(({ employee }) => employee.department || ''))])
const departmentLabel = (department: string) => department || '未填写部门'
const matchesDepartment = (department: string) => !selectedDepartments.value.length || selectedDepartments.value.includes(department)
const availableEmployees = computed(() => employeeOptions.value.filter(([, employee]) => matchesDepartment(employee.department || '')))
watch(availableEmployees, options => {
  if (!selectedEmployees.value.length) return
  const availableKeys = new Set(options.map(([key]) => key))
  selectedEmployees.value = selectedEmployees.value.filter(key => availableKeys.has(key))
})
const filteredRows = computed(() => rows.value.filter(row =>
  matchesDepartment(String(row.department))
  && (!selectedEmployees.value.length || selectedEmployees.value.includes(String(row.employeeKey))),
))
function resetFilters() {
  selectedDepartments.value = []
  selectedEmployees.value = []
}
const totalHours = computed(() => sumWorkHours(filteredRows.value.map(row => Number(row.hours))))
function rowWage(row: DisplayRow) {
  const key = String(row.employeeKey)
  const units = managers.value[key] ? managerPay.value.get(key)?.days || 0 : Number(row.hours)
  return workHoursWage(units, hourlyRates.value[key] || '')
}
const totalWage = computed(() => sumWorkHoursWages(filteredRows.value.map(rowWage)))
function managerChanged(key: string) {
  if (managers.value[key]) hourlyRates.value[key] = '150'
}
function serializeRates(values: Record<string, string>, flags = managers.value, standard = subsidyStandard.value) {
  return JSON.stringify([[...new Set([...Object.keys(values), ...Object.keys(flags)])].sort().flatMap(key => {
    const value = values[key]?.trim() || '', manager = !!flags[key]
    if (!value && !manager) return []
    return [[key, normalizeHourlyRate(value) ?? value, manager]]
  }), normalizeHourlyRate(standard) ?? standard])
}
function clearAutoSave() { if (autoSaveTimer !== undefined) { clearTimeout(autoSaveTimer); autoSaveTimer = undefined } }
function scheduleAutoSave() {
  clearAutoSave()
  if (!alive || !ratesDirty.value || invalidRates.value || ratesSaving.value) return
  autoSaveTimer = setTimeout(() => { autoSaveTimer = undefined; void saveRates() }, 700)
}
const ratesDirty = computed(() => saveUncertain.value || serializeRates(hourlyRates.value) !== savedRates.value)
const invalidRates = computed(() => normalizeHourlyRate(subsidyStandard.value) === null || Object.values(hourlyRates.value).some(value => value.trim() && normalizeHourlyRate(value) === null))
function initializeRates() {
  clearAutoSave(); ratesGeneration++; ratesSaving.value = false; ratesError.value = ''; saveTask = null; saveUncertain.value = false
  hourlyRates.value = Object.fromEntries((props.report.hourlyRates || []).map(row => [personKey(row.employee), row.rate]))
  managers.value = Object.fromEntries((props.report.hourlyRates || []).map(row => [personKey(row.employee), !!row.manager]))
  subsidyStandard.value = props.report.subsidyStandard ?? '3'
  rateVersion.value = props.report.hourlyRatesVersion || 0
  savedRates.value = serializeRates(hourlyRates.value)
}
watch(() => props.report.record.id, initializeRates, { immediate: true })
watch([ratesDirty, ratesSaving, ratesError], () => emit('rate-status', ratesSaving.value ? '正在自动保存' : ratesError.value ? '自动保存失败' : ratesDirty.value ? '等待自动保存' : '已保存'), { immediate: true })
watch(() => serializeRates(hourlyRates.value), () => { ratesError.value = ''; scheduleAutoSave() })
function saveRates(): Promise<void> {
  clearAutoSave()
  if (saveTask) return saveTask
  if (!ratesDirty.value || invalidRates.value || !alive) return Promise.resolve()
  const token = ratesGeneration, id = props.report.record.id
  const submitted = JSON.stringify([hourlyRates.value, managers.value, subsidyStandard.value])
  const values = employeeOptions.value.flatMap(([key, employee]) => {
    const raw = hourlyRates.value[key]?.trim() || '', manager = !!managers.value[key]
    return raw || manager ? [{ employee, rate: normalizeHourlyRate(raw) ?? '', manager }] : []
  })
  ratesSaving.value = true; ratesError.value = ''
  const task = (async () => {
    let succeeded = false
    try {
      const { data } = await workHoursApi.saveHourlyRates(id, rateVersion.value, values, normalizeHourlyRate(subsidyStandard.value)!)
      if (!alive || token !== ratesGeneration || props.report.record.id !== id) return
      const storedValues = Object.fromEntries(data.hourlyRates.map(row => [personKey(row.employee), row.rate]))
      const flags = Object.fromEntries(data.hourlyRates.map(row => [personKey(row.employee), !!row.manager]))
      rateVersion.value = data.hourlyRatesVersion
      savedRates.value = serializeRates(storedValues, flags, data.subsidyStandard ?? '3'); saveUncertain.value = false
      // 用户在保存期间仍可输入；旧响应只能更新已保存快照，不能覆盖新输入。
      if (JSON.stringify([hourlyRates.value, managers.value, subsidyStandard.value]) === submitted) { hourlyRates.value = storedValues; managers.value = flags; subsidyStandard.value = data.subsidyStandard ?? '3' }
      emit('rates-saved', data); notifyWorkHoursChanged(); succeeded = true
    } catch (cause) {
      if (alive && token === ratesGeneration) { ratesError.value = errorMessage(cause); saveUncertain.value = true }
    } finally {
      if (alive && token === ratesGeneration) {
        ratesSaving.value = false; saveTask = null
        if (succeeded && ratesDirty.value && !invalidRates.value) scheduleAutoSave()
      }
    }
  })()
  saveTask = task
  return task
}
async function confirmLeave() {
  clearAutoSave()
  // 离开前立即提交有效输入，并等待串行队列把最后一次修改保存完成。
  while ((ratesDirty.value || ratesSaving.value) && !invalidRates.value && !ratesError.value) {
    await saveRates()
    clearAutoSave()
    if (!alive) return true
  }
  if (!ratesDirty.value) return true
  try {
    await ElMessageBox.confirm('计薪设置尚未保存，确定离开并放弃修改吗？', '未保存的计薪设置', { type: 'warning', confirmButtonText: '离开', cancelButtonText: '继续编辑' })
    return true
  } catch { return false }
}
onBeforeRouteLeave(confirmLeave)
onBeforeRouteUpdate(confirmLeave)
const beforeUnload = (event: BeforeUnloadEvent) => {
  if (ratesDirty.value || ratesSaving.value) { event.preventDefault(); event.returnValue = '' }
}
window.addEventListener('beforeunload', beforeUnload)
onBeforeUnmount(() => { alive = false; ratesGeneration++; clearAutoSave(); window.removeEventListener('beforeunload', beforeUnload) })
const visibleRows = computed(() => filteredRows.value.slice((page.value - 1) * 50, page.value * 50))
watch([tab, selectedEmployees, selectedDepartments], () => { page.value = 1 }, { deep: true })
watch(() => props.report.record.id, () => { tab.value = 'summary'; advancedOpen.value = false; resetFilters(); page.value = 1 })
</script>

<template>
  <div class="hours-primary-navigation">
    <div class="hours-result-tabs" role="tablist" aria-label="工时结果分类">
      <button v-for="item in primaryTabs" :id="`hours-tab-${item.id}`" :key="item.id" type="button" role="tab" :aria-selected="tab === item.id" aria-controls="hours-result-panel" :class="{ active: tab === item.id }" @click="tab = item.id">{{ item.label }}</button>
    </div>
    <ElDropdown :key="report.record.id" ref="advancedDropdown" trigger="click" placement="bottom-end" @command="(value: Tab) => tab = value" @visible-change="advancedOpen = $event">
      <button type="button" class="hours-advanced-toggle" :class="{ active: advancedIds.has(tab) }" :aria-expanded="advancedOpen" aria-haspopup="menu" @keydown.esc.stop.prevent="advancedDropdown?.handleClose()">高级 <span aria-hidden="true">{{ advancedOpen ? '▴' : '▾' }}</span></button>
      <template #dropdown>
        <ElDropdownMenu aria-label="高级工时分类">
          <ElDropdownItem v-for="item in advancedTabs" :key="item.id" :command="item.id" :class="{ 'hours-advanced-selected': tab === item.id }">{{ item.label }}</ElDropdownItem>
        </ElDropdownMenu>
      </template>
    </ElDropdown>
  </div>
  <div class="hours-result-toolbar">
    <div class="hours-filter"><span>筛选部门</span>
      <ElSelect v-model="selectedDepartments" aria-label="筛选部门" multiple filterable clearable collapse-tags placeholder="全部部门">
        <ElOption v-for="department in departmentOptions" :key="department" :value="department" :label="departmentLabel(department)" />
      </ElSelect>
    </div>
    <div class="hours-filter"><span>筛选员工</span>
      <ElSelect v-model="selectedEmployees" aria-label="筛选员工" multiple filterable clearable collapse-tags placeholder="全部员工">
        <ElOption v-for="[key, employee] in availableEmployees" :key="key" :value="key" :label="employee.name" />
      </ElSelect>
    </div>
    <ElButton v-if="selectedDepartments.length || selectedEmployees.length" text @click="resetFilters">重置筛选</ElButton>
    <label v-if="tab === 'subsidy'" class="hours-subsidy-setting">补贴标准（元/天）
      <ElTooltip :visible="normalizeHourlyRate(subsidyStandard) === null" placement="top" popper-class="hours-validation-bubble" content="补贴标准请输入0至1000000之间、最多两位小数的金额。">
        <input v-model="subsidyStandard" class="hours-rate-input" aria-label="统一补贴标准" inputmode="decimal" maxlength="12" :aria-invalid="normalizeHourlyRate(subsidyStandard) === null" @blur="saveRates" @keydown.enter.prevent="saveRates" />
      </ElTooltip>
    </label>
    <span class="muted hours-result-count">{{ filteredRows.length }} 条</span>
  </div>
  <ElAlert v-if="ratesError" :title="ratesError" type="error" :closable="false" show-icon><ElButton link type="primary" :disabled="invalidRates || ratesSaving" @click="saveRates">重试自动保存</ElButton></ElAlert>
  <div id="hours-result-panel" role="tabpanel" :aria-labelledby="advancedIds.has(tab) ? undefined : `hours-tab-${tab}`" :aria-label="advancedIds.has(tab) ? title : undefined">
    <p v-if="tab === 'triple'" class="muted">三薪日期：{{ calculation.tripleDates.join('、') }}</p>
    <div v-if="visibleRows.length" class="hours-result-scroll mobile-record-scroll" tabindex="0" :aria-label="`${title}表格滚动区域`">
      <table class="data-table hours-result-table mobile-record-list" role="table" :aria-label="title">
        <thead role="rowgroup"><tr role="row"><th role="columnheader" v-for="column in columns" :key="column.key" scope="col" :class="columnClass(column.key)">{{ column.label }}</th></tr></thead>
        <tbody role="rowgroup"><tr role="row" v-for="(row, index) in visibleRows" :key="index"><td role="cell" v-for="column in columns" :key="column.key"
          :data-mobile="column.key === 'name' ? 'title' : 'field'" :data-label="column.key === 'name' ? undefined : column.label"
          :class="[columnClass(column.key), { 'hours-long-cell': ['punches', 'segments', 'subsidyDates', 'reason'].includes(column.key) }]">
          <div v-if="tab === 'summary' && column.key === 'hourlyRate'" class="hours-pay-setting">
            <ElTooltip :visible="!!hourlyRates[String(row.employeeKey)]?.trim() && normalizeHourlyRate(hourlyRates[String(row.employeeKey)]!) === null" placement="top" popper-class="hours-validation-bubble" content="请输入0至1000000之间、最多两位小数的金额。">
              <input v-model="hourlyRates[String(row.employeeKey)]" class="hours-rate-input" :aria-label="`${row.name}${managers[String(row.employeeKey)] ? '日薪' : '时薪'}`" :title="managers[String(row.employeeKey)] ? `店长计薪天数：${managerPay.get(String(row.employeeKey))?.days || 0}天，按日薪计算` : '按时薪计算'" inputmode="decimal" maxlength="12" :placeholder="managers[String(row.employeeKey)] ? '填写日薪' : '填写时薪'" :aria-invalid="!!hourlyRates[String(row.employeeKey)]?.trim() && normalizeHourlyRate(hourlyRates[String(row.employeeKey)]!) === null" @blur="saveRates" @keydown.enter.prevent="saveRates" />
            </ElTooltip>
            <label class="hours-manager-toggle"><input v-model="managers[String(row.employeeKey)]" type="checkbox" tabindex="-1" :aria-label="`${row.name}店长`" @change="managerChanged(String(row.employeeKey))" />店长</label>
          </div>
          <template v-else-if="tab === 'summary' && column.key === 'wage'">{{ rowWage(row) ?? '—' }}</template>
          <ElTooltip v-else-if="tab === 'subsidy' && column.key === 'subsidyDays'" :trigger="tapTooltips ? 'click' : ['hover', 'focus']" placement="top" effect="light">
            <template #content><div class="hours-subsidy-dates">补贴日期：{{ row.subsidyDates === '—' ? '暂无' : row.subsidyDates }}</div></template>
            <button type="button" class="hours-subsidy-count" :aria-label="`${row.name}补贴${row.subsidyDays}天，补贴日期：${row.subsidyDates}`">{{ row[column.key] }}</button>
          </ElTooltip>
          <template v-else>{{ column.key === 'department' ? row.department || '—' : row[column.key] }}</template>
        </td></tr></tbody>
        <tfoot v-if="tab === 'summary'"><tr role="row"><th role="rowheader" scope="row" colspan="2">总工时</th><td role="cell" class="numeric">{{ totalHours }}</td><th role="rowheader" scope="row" class="numeric">总工资</th><td role="cell" class="numeric" :aria-label="`总工资 ${totalWage} 元`">{{ totalWage }}</td><td role="cell"></td><td role="cell"></td></tr></tfoot>
      </table>
    </div>
    <p v-else class="hours-result-empty">{{ tab === 'anomalies' && !selectedDepartments.length && !selectedEmployees.length ? '没有未成对的异常打卡。' : '没有匹配的记录。' }}</p>
    <ElPagination v-if="filteredRows.length > 50" layout="total, prev, pager, next" :total="filteredRows.length" :page-size="50" v-model:current-page="page" />

  </div>
</template>

<style scoped>
.hours-primary-navigation { display:flex; align-items:center; gap:12px; border-bottom:1px solid #e0e7df; padding-bottom:12px; }
.hours-primary-navigation .hours-result-tabs { flex:1; min-width:0; padding-bottom:0; border-bottom:0; }
.hours-advanced-toggle { flex-shrink:0; padding:10px 14px; border:1px solid #d4dfd5; border-radius:7px; background:transparent; color:#25675a; font:inherit; font-size:14px; cursor:pointer; }
.hours-result-tabs { display: flex; gap: 8px; overflow-x: auto; padding-bottom: 12px; border-bottom: 1px solid #e0e7df; }
.hours-advanced-toggle.active, .hours-advanced-selected { color:#25675a; background:#eaf3ed; font-weight:600; }
.hours-result-tabs button { flex-shrink: 0; padding: 10px 16px; border: 1px solid transparent; border-radius: 7px; background: transparent; color: #6b7d73; font: inherit; font-size: 14px; cursor: pointer; }
.hours-result-tabs button.active { background: #eaf3ed; color: #25675a; border-color: #c7dccd; font-weight: 600; }
.hours-result-toolbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 16px; margin: 22px 0 16px; }
.hours-filter { display:flex; align-items:center; gap:12px; font-size:14px; max-width:100%; }
.hours-filter :deep(.el-select) { width:290px; max-width:calc(100vw - 140px); }
.hours-subsidy-count { padding:0; border:0; border-bottom:1px dotted #7e9c88; background:transparent; color:inherit; font:inherit; cursor:help; }
.hours-subsidy-dates { max-width:min(420px, calc(100vw - 40px)); white-space:normal; overflow-wrap:anywhere; line-height:1.8; }
.hours-result-count { margin-left:auto; }
.hours-subsidy-setting { display:inline-flex; align-items:center; gap:12px; font-size:14px; flex-wrap:wrap; }
.hours-pay-setting { display:inline-flex; align-items:center; }
.hours-manager-toggle { display:inline-flex; align-items:center; gap:4px; margin-left:10px; color:#6b7d73; font-size:12px; cursor:pointer; }
.hours-manager-toggle input { accent-color:#25675a; }
.hours-rate-input { width:110px; padding:8px 10px; border:1px solid #d4dfd5; border-radius:6px; text-align:center; font:inherit; }
.hours-rate-input[aria-invalid=true] { border-color:#b54d40; }
.hours-result-table tfoot { background:#f5f8f3; font-weight:600; }
.hours-result-scroll { max-width: 100%; overflow: auto; border: 1px solid #e0e7df; border-radius: 8px; }
.hours-result-table { width: 100%; border-collapse: collapse; font-size: 14px; }
.hours-result-table th, .hours-result-table td { text-align: left; white-space: nowrap; }
.hours-result-table .time-column { text-align: center; }
.hours-result-table .numeric { text-align: right; font-variant-numeric: tabular-nums; }
.hours-result-table th { background: #f5f8f3; font-weight: 600; }
.hours-result-table th, .hours-result-table td { padding: 13px 16px; border-bottom: 1px solid #e7ede8; }
.hours-result-table tbody tr:last-child td, .hours-result-table tbody tr:last-child th { border-bottom: 0; }
.hours-result-table td.hours-long-cell { white-space: pre-line; min-width: 220px; max-width: 420px; overflow-wrap: anywhere; line-height: 1.8; }
.hours-result-empty { text-align: center; padding: 35px 12px; color: #6b7d73; }
.el-pagination { margin-top: 20px; max-width: 100%; overflow-x: auto; }
@media (max-width: 760px) {
  .hours-primary-navigation { display: grid; gap: 8px; }
  .hours-primary-navigation .hours-result-tabs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .hours-primary-navigation :deep(.el-dropdown) { justify-self: start; }
  .hours-result-tabs button, .hours-advanced-toggle { min-height: 44px; padding: 6px 10px; }
  .hours-result-toolbar { display: grid; grid-template-columns: minmax(0, 1fr); gap: 10px; margin: 12px 0; }
  .hours-filter { display: grid; gap: 5px; }
  .hours-filter :deep(.el-select) { width: 100%; max-width: none; }
  .hours-filter :deep(.el-select__wrapper) { min-height: 44px; }
  .hours-result-scroll .hours-result-table tbody td:is(.hours-long-cell, :has(.hours-pay-setting)) { grid-column: 1 / -1; }
  .hours-result-scroll.mobile-record-scroll .hours-result-table tbody td.hours-long-cell { white-space: pre-line; }
  .hours-pay-setting { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 12px; }
  .hours-rate-input { max-width: 100%; min-height: 44px; font-size: 16px; }
  .hours-manager-toggle { min-height: 44px; margin-left: 0; font-size: 14px; }
  .hours-manager-toggle input { width: 20px; height: 20px; }
  .hours-subsidy-count { min-width: 44px; min-height: 44px; }
  .hours-result-table tfoot { display: block; }
  .hours-result-table tfoot tr { display: grid; grid-template-columns: minmax(0, 1fr) auto; }
  .hours-result-table tfoot :is(th, td) { padding: 10px 16px; white-space: normal; }
  .hours-result-table tfoot th[scope="row"] { text-align: left; }
  .hours-result-table tfoot td { text-align: right; }
  .hours-result-table tfoot td:empty { display: none; }
}
</style>

<style>
.hours-validation-bubble.el-popper, .hours-validation-bubble.el-popper .el-popper__arrow::before { background:#b54d40; border-color:#b54d40; color:#fff; }
.hours-validation-bubble.el-popper { max-width:min(320px, calc(100vw - 32px)); line-height:1.6; }
</style>
