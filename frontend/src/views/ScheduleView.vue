<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElDialog, ElMessage, ElMessageBox, ElPagination, ElTag } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import SchedulePlanDialog from '../components/SchedulePlanDialog.vue'
import { useAuthStore } from '../stores/auth'
import ScheduleResourcesDialog from '../components/ScheduleResourcesDialog.vue'
import ScheduleTimeline from '../components/ScheduleTimeline.vue'
import { scheduleApi } from '../api/schedule'
import { errorMessage } from '../api/errors'
import type { ScheduleCell, ScheduleContent, ScheduleCopyTargetSave, ScheduleDetail, ScheduleEmployee, ScheduleRecord, ScheduleSegment } from '../types/schedule'
import { addDays, assignmentError, cellMinutes, cloneContent, datesInRange, dateText, daysBetween, hours, isScheduleRange, scheduleWeekday, weekStart } from '../utils/schedule'
import CalendarDatePicker from '../components/CalendarDatePicker.vue'
import { minuteLabel } from '../utils/schedule-timeline'

const auth = useAuthStore()
const planOpen = ref(false)
const route = useRoute(), router = useRouter()
const records = ref<ScheduleRecord[]>([]), total = ref(0), listPage = ref(1), listBusy = ref(false), listError = ref('')
const listSize = ref(8)
const detail = ref<ScheduleDetail | null>(null), selectedId = ref(''), detailBusy = ref(false), pageError = ref('')
const saving = ref(false), creating = ref(false), dialogError = ref(''), search = ref(''), week = ref('')
const viewMode = ref<'timeline' | 'week'>('timeline'), activeDate = ref(''), timelineDragging = ref(false)
const today = dateText(new Date())
const createOpen = ref(false), copySource = ref<ScheduleDetail | null>(null), copyAssignments = ref(true)
const createForm = reactive({ name: '', startDate: '', endDate: '' })
const infoOpen = ref(false), infoForm = reactive({ name: '', note: '' })
const resourceOpen = ref(false), resourceMode = ref<'employees' | 'shifts'>('employees')
const assignOpen = ref(false), singleCell = ref(false), assignmentMode = ref<'WORK' | 'REST'>('WORK')
const assignForm = reactive({ employeeIds: [] as string[], dates: [] as string[], shiftIds: [] as string[], segments: [] as ScheduleSegment[], note: '' })
let alive = true, listGeneration = 0, detailGeneration = 0
let listController: AbortController | undefined, detailController: AbortController | undefined

const locked = computed(() => detail.value?.record.status === 'PUBLISHED')
const busy = computed(() => saving.value || creating.value || detailBusy.value)
const allDates = computed(() => detail.value ? datesInRange(detail.value.record.startDate, detail.value.record.endDate) : [])
const visibleDates = computed(() => week.value ? Array.from({ length: 7 }, (_, i) => addDays(week.value, i)) : [])
const filteredEmployees = computed(() => detail.value?.content.employees.filter(employee =>
  `${employee.name} ${employee.position} ${employee.number}`.toLowerCase().includes(search.value.trim().toLowerCase())) || [])
const shiftsById = computed(() => new Map(detail.value?.content.shifts.map(shift => [shift.id, shift]) || []))
const cellsByKey = computed(() => new Map(detail.value?.content.cells.map(cell => [`${cell.employeeId}/${cell.date}`, cell]) || []))
const employeeTotals = computed(() => {
  const totals = new Map<string, { minutes: number; work: number; rest: number }>()
  for (const cell of detail.value?.content.cells || []) {
    const value = totals.get(cell.employeeId) || { minutes: 0, work: 0, rest: 0 }
    value.minutes += cellMinutes(cell, detail.value!.content.shifts)
    if (cell.rest) value.rest++; else value.work++
    totals.set(cell.employeeId, value)
  }
  return totals
})
const dailyTotals = computed(() => {
  const totals = new Map<string, { people: number; minutes: number }>()
  for (const cell of detail.value?.content.cells || []) {
    if (cell.rest) continue
    const value = totals.get(cell.date) || { people: 0, minutes: 0 }
    value.people++; value.minutes += cellMinutes(cell, detail.value!.content.shifts); totals.set(cell.date, value)
  }
  return totals
})
const unassigned = computed(() => detail.value ? detail.value.content.employees.length * allDates.value.length - detail.value.content.cells.length : 0)
const workingDays = computed(() => detail.value?.content.cells.filter(cell => !cell.rest).length || 0)
const existingSelection = computed(() => detail.value?.content.cells.filter(cell => assignForm.employeeIds.includes(cell.employeeId) && assignForm.dates.includes(cell.date)).length || 0)
const firstWeek = computed(() => detail.value ? weekStart(detail.value.record.startDate) : '')
const lastWeek = computed(() => detail.value ? weekStart(detail.value.record.endDate) : '')
const canClear = computed(() => singleCell.value && existingSelection.value > 0)
const weekDays = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
function shortDate(date: string) { return `${Number(date.slice(5, 7))}/${Number(date.slice(8, 10))}` }
function weekday(date: string) { return weekDays[scheduleWeekday(date)] }
function inRange(date: string) { return !!detail.value && date >= detail.value.record.startDate && date <= detail.value.record.endDate }
function cellFor(employeeId: string, date: string) { return cellsByKey.value.get(`${employeeId}/${date}`) }
function weekFor(record: ScheduleRecord) { return weekStart(today >= record.startDate && today <= record.endDate ? today : record.startDate) }

async function loadList(target = listPage.value, choose = false) {
  listController?.abort(); listController = new AbortController(); const token = ++listGeneration
  listBusy.value = true; listError.value = ''
  try {
    const { data } = await scheduleApi.list(target, listController.signal)
    if (!alive || token !== listGeneration) return
    const lastPage = Math.max(1, Math.ceil(data.total / data.size))
    if (target > lastPage && !data.items.length) {
      await loadList(lastPage, choose)
      return
    }
    records.value = data.items; total.value = data.total; listPage.value = data.page; listSize.value = data.size
    if (choose) {
      const requested = typeof route.query.plan === 'string' ? route.query.plan : ''
      const id = requested || data.items[0]?.id
      if (id) await selectPlan(id)
    }
  } catch (cause) { if (alive && token === listGeneration) listError.value = errorMessage(cause) }
  finally { if (alive && token === listGeneration) listBusy.value = false }
}
async function selectPlan(id: string, force = false) {
  if (saving.value || creating.value || timelineDragging.value || (!force && detail.value?.record.id === id)) return
  detailController?.abort(); detailController = new AbortController(); const token = ++detailGeneration
  selectedId.value = id; detailBusy.value = true; pageError.value = ''; detail.value = null
  search.value = ''; planOpen.value = false; assignOpen.value = false; resourceOpen.value = false; infoOpen.value = false
  void router.replace({ query: { ...route.query, plan: id } })
  try {
    const { data } = await scheduleApi.get(id, detailController.signal)
    if (!alive || token !== detailGeneration) return
    detail.value = data; week.value = weekFor(data.record)
    activeDate.value = today >= data.record.startDate && today <= data.record.endDate ? today : data.record.startDate
  } catch (cause) { if (alive && token === detailGeneration) pageError.value = errorMessage(cause) }
  finally { if (alive && token === detailGeneration) detailBusy.value = false }
}
async function saveTimeline(content: ScheduleContent, onResult: (error: string) => void) {
  try {
    const saved = await commit(content)
    onResult(saved ? '' : pageError.value || '保存未完成，请稍后重试。')
  } catch (cause) { onResult(errorMessage(cause)) }
}
async function saveCopyTarget(request: ScheduleCopyTargetSave, onResult: (error: string, detail?: ScheduleDetail) => void) {
  if (busy.value) { onResult('正在保存其他修改，请稍后重试。'); return }
  saving.value = true
  try {
    const { data } = request.kind === 'new'
      ? await scheduleApi.create({ name: request.name, startDate: request.startDate, endDate: request.endDate, content: request.content })
      : await scheduleApi.save(request.record, request.content)
    if (!alive) { onResult('页面已关闭，请重新打开目标排班检查结果。'); return }
    onResult('', data)
  } catch (cause) { onResult(errorMessage(cause)) }
  finally { if (alive) saving.value = false }
}
function openCopiedSchedule(data: ScheduleDetail, date: string) {
  detailController?.abort(); detailGeneration++
  detail.value = data; selectedId.value = data.record.id; detailBusy.value = false
  search.value = ''; pageError.value = ''; week.value = weekStart(date); activeDate.value = date
  void router.replace({ query: { ...route.query, plan: data.record.id } })
  void loadList(1)
}
async function commit(content: ScheduleContent, options: { name?: string; status?: 'DRAFT' | 'PUBLISHED'; dialog?: boolean } = {}) {
  if (!detail.value || busy.value) return false
  dialogError.value = ''; pageError.value = ''
  const invalid = assignmentError(content)
  if (invalid) { if (options.dialog) dialogError.value = invalid; else pageError.value = invalid; return false }
  saving.value = true
  try {
    const { data } = await scheduleApi.save(detail.value.record, content, options.name, options.status)
    if (!alive) return false
    detail.value = data
    records.value = records.value.map(record => record.id === data.record.id ? data.record : record)
    return true
  } catch (cause) {
    if (alive) { if (options.dialog) dialogError.value = errorMessage(cause); else pageError.value = errorMessage(cause) }
    return false
  } finally { if (alive) saving.value = false }
}
async function applyPlan(additions: ScheduleCell[]) {
  if (!detail.value || locked.value || !auth.can('ai:use')) return
  const content = cloneContent(detail.value.content)
  content.cells.push(...additions)
  if (await commit(content, { status: 'DRAFT', dialog: true })) {
    planOpen.value = false
    ElMessage.success('已保存到草稿，请核对后手动发布')
  }
}
function openCreate(copy = false) {
  if (busy.value) return
  dialogError.value = ''; copySource.value = copy && detail.value ? JSON.parse(JSON.stringify(detail.value)) as ScheduleDetail : null
  const record = copySource.value?.record
  createForm.name = record ? `${record.name.slice(0, 114)}（副本）` : ''
  createForm.startDate = record ? addDays(record.endDate, 1) : weekStart(today)
  createForm.endDate = record ? addDays(createForm.startDate, daysBetween(record.startDate, record.endDate)) : addDays(createForm.startDate, 6)
  copyAssignments.value = true; createOpen.value = true
}
async function createSchedule() {
  if (busy.value) return
  dialogError.value = ''
  const name = createForm.name.trim()
  if (!name || name.length > 120) { dialogError.value = '请输入 1–120 个字符的排班名称。'; return }
  if (!isScheduleRange(createForm.startDate, createForm.endDate)) { dialogError.value = '请选择有效的起止日期，最多包含 93 天。'; return }
  let content: ScheduleContent | undefined
  if (copySource.value) {
    content = cloneContent(copySource.value.content)
    const offset = daysBetween(copySource.value.record.startDate, createForm.startDate)
    content.cells = copyAssignments.value ? content.cells.map(cell => ({ ...cell, date: addDays(cell.date, offset) }))
      .filter(cell => cell.date >= createForm.startDate && cell.date <= createForm.endDate) : []
  }
  creating.value = true
  try {
    const { data } = await scheduleApi.create({ name, startDate: createForm.startDate, endDate: createForm.endDate, content })
    if (!alive) return
    detailController?.abort(); detailGeneration++; detailBusy.value = false
    detail.value = data; selectedId.value = data.record.id; week.value = weekFor(data.record); activeDate.value = data.record.startDate; search.value = ''; pageError.value = ''
    createOpen.value = false
    void router.replace({ query: { ...route.query, plan: data.record.id } })
    await loadList(1)
    ElMessage.success(copySource.value ? '已复制为新的排班草稿' : '排班表已创建，可以添加员工了')
  } catch (cause) { if (alive) dialogError.value = errorMessage(cause) }
  finally { if (alive) creating.value = false }
}
function openResources(mode: 'employees' | 'shifts') {
  if (locked.value || busy.value) return
  resourceMode.value = mode; dialogError.value = ''; resourceOpen.value = true
}
async function saveResources(content: ScheduleContent) {
  if (await commit(content, { dialog: true })) { resourceOpen.value = false; ElMessage.success(resourceMode.value === 'employees' ? '员工名单已保存' : '班次设置已保存') }
}
function openInfo() {
  if (!detail.value || locked.value || busy.value) return
  infoForm.name = detail.value.record.name; infoForm.note = detail.value.content.note; dialogError.value = ''; infoOpen.value = true
}
async function saveInfo() {
  if (!detail.value) return
  const content = cloneContent(detail.value.content); content.note = infoForm.note
  if (await commit(content, { name: infoForm.name.trim(), dialog: true })) { infoOpen.value = false; ElMessage.success('排班信息已保存') }
}
function openAssignment(employee?: ScheduleEmployee, date?: string) {
  if (!detail.value || locked.value || busy.value) return
  dialogError.value = ''; singleCell.value = !!employee && !!date
  const existing = employee && date ? cellFor(employee.id, date) : undefined
  assignForm.employeeIds = employee ? [employee.id] : []
  assignForm.dates = date ? [date] : visibleDates.value.filter(inRange)
  assignForm.shiftIds = existing ? [...existing.shiftIds] : detail.value.content.shifts[0] ? [detail.value.content.shifts[0].id] : []
  assignForm.segments = existing ? JSON.parse(JSON.stringify(existing.segments || [])) as ScheduleSegment[] : []
  assignForm.note = existing?.note || ''; assignmentMode.value = existing?.rest ? 'REST' : 'WORK'; assignOpen.value = true
}
async function saveAssignments(clear = false) {
  if (!detail.value || busy.value) return
  dialogError.value = ''
  if (!assignForm.employeeIds.length || !assignForm.dates.length) { dialogError.value = '请至少选择一位员工和一个日期。'; return }
  if (!clear && assignmentMode.value === 'WORK' && !assignForm.shiftIds.length && !assignForm.segments.length) { dialogError.value = '请选择至少一个班次，或设为休息。'; return }
  const content = cloneContent(detail.value.content)
  content.cells = content.cells.filter(cell => !assignForm.employeeIds.includes(cell.employeeId) || !assignForm.dates.includes(cell.date))
  if (!clear) {
    for (const employeeId of assignForm.employeeIds) {
      for (const date of assignForm.dates) {
        const cell: ScheduleCell = { employeeId, date, rest: assignmentMode.value === 'REST', shiftIds: assignmentMode.value === 'REST' ? [] : [...assignForm.shiftIds],
          segments: assignmentMode.value === 'REST' ? [] : assignForm.segments.map(segment => ({ ...segment })), note: assignForm.note.trim() }
        content.cells.push(cell)
      }
    }
  }
  if (await commit(content, { dialog: true })) { assignOpen.value = false; ElMessage.success(clear ? '已清除安排' : '排班已保存') }
}
async function changeStatus() {
  if (!detail.value || busy.value) return
  const selected = detail.value.record
  const status = selected.status === 'PUBLISHED' ? 'DRAFT' : 'PUBLISHED'
  try {
    await ElMessageBox.confirm(status === 'PUBLISHED'
      ? `确认发布“${detail.value.record.name}”吗？${unassigned.value ? `当前还有 ${unassigned.value} 个人日未安排。` : ''}发布后锁定编辑，可撤回为草稿继续修改。`
      : '撤回后可以继续修改员工、班次和工作安排。', status === 'PUBLISHED' ? '发布排班' : '撤回排班', { confirmButtonText: status === 'PUBLISHED' ? '确认发布' : '撤回为草稿', cancelButtonText: '取消', type: 'warning' })
    // 确认框只授权当前这张表及其版本，异步等待期间可能已切换或保存。
    if (!alive || busy.value || detail.value?.record.id !== selected.id || detail.value.record.version !== selected.version) return
    if (await commit(cloneContent(detail.value.content), { status })) ElMessage.success(status === 'PUBLISHED' ? '排班已发布' : '已撤回为草稿')
  } catch (cause) { if (cause !== 'cancel' && cause !== 'close' && alive) pageError.value = errorMessage(cause) }
}
async function removePlan() {
  if (!detail.value || busy.value) return
  const record = detail.value.record
  try {
    await ElMessageBox.confirm(`确定删除“${record.name}”吗？当前排班表的员工名单、班次和安排将一并删除，无法恢复。`, '删除排班表', { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' })
    if (!alive || busy.value || detail.value?.record.id !== record.id || detail.value.record.version !== record.version) return
    saving.value = true; pageError.value = ''
    await scheduleApi.remove(record.id, record.version)
    if (!alive) return
    detail.value = null; selectedId.value = ''; saving.value = false
    const query = { ...route.query }; delete query.plan; await router.replace({ query })
    await loadList(listPage.value, true); ElMessage.success('排班表已删除')
  } catch (cause) { if (cause !== 'cancel' && cause !== 'close' && alive) pageError.value = errorMessage(cause) }
  finally { if (alive) saving.value = false }
}
async function refresh() {
  if (busy.value) return
  await Promise.allSettled([loadList(), selectedId.value ? selectPlan(selectedId.value, true) : Promise.resolve()])
}
onBeforeRouteLeave(() => !saving.value && !creating.value && !timelineDragging.value)
onMounted(() => { void loadList(1, true) })
onBeforeUnmount(() => { alive = false; listGeneration++; detailGeneration++; listController?.abort(); detailController?.abort() })
</script>

<template>
  <AppShell>
    <div class="schedule-page">
      <section class="page-heading schedule-heading">
        <div><p class="eyebrow">团队工作安排 / TEAM SCHEDULE</p><h1>排班管理</h1><p class="description">在时间轴上，拖动安排每一段工作。</p></div>
        <ElButton type="primary" :disabled="busy || timelineDragging" @click="openCreate()"><span class="button-plus">＋</span> 新建排班</ElButton>
      </section>
      <div class="schedule-layout">
        <aside class="schedule-sidebar surface" aria-label="我的排班表">
          <div class="sidebar-heading"><h2>我的排班 <span>{{ total }}</span></h2><button class="icon-button" aria-label="刷新排班" :disabled="busy || listBusy" @click="refresh">↻</button></div>
          <ElAlert v-if="listError" :title="listError" type="error" :closable="false" show-icon />
          <p v-if="listBusy && !records.length" class="sidebar-message" role="status">正在加载排班表…</p>
          <div v-else-if="!records.length && !listError" class="sidebar-message">还没有排班表。<br />创建第一张，开始安排。</div>
          <div class="plan-list">
            <button v-for="record in records" :key="record.id" class="plan-card" :class="{ selected: selectedId === record.id }" :aria-pressed="selectedId === record.id" :disabled="saving || creating || timelineDragging" @click="selectPlan(record.id)">
              <span class="plan-card-top"><span class="plan-date">{{ record.startDate.slice(0, 4) }} · {{ shortDate(record.startDate) }}—{{ shortDate(record.endDate) }}</span><span class="status-dot" :class="{ published: record.status === 'PUBLISHED' }" :title="record.status === 'PUBLISHED' ? '已发布' : '草稿'"></span></span>
              <strong>{{ record.name }}</strong><span class="plan-card-bottom">{{ record.employeeCount }} 位员工<span>{{ record.status === 'PUBLISHED' ? '已发布' : '草稿' }}</span></span>
            </button>
          </div>
          <ElPagination v-if="total > listSize" :current-page="listPage" :page-size="listSize" :total="total" :disabled="busy || listBusy" layout="prev, pager, next" :pager-count="5" size="small" @current-change="loadList($event)" />
          <div class="sidebar-tip"><span class="tip-mark">i</span><p>每张排班表独立保存。<br />复制排班，可快速沿用员工与班次。</p></div>
        </aside>
        <div class="schedule-content" :aria-busy="detailBusy || saving">
          <ElAlert v-if="pageError" :title="pageError" type="error" :closable="false" show-icon class="page-alert"><ElButton v-if="!detail && selectedId" text @click="selectPlan(selectedId, true)">重新加载</ElButton></ElAlert>
          <div v-if="detailBusy" class="surface schedule-loading" role="status"><span class="loading-calendar">▦</span>正在打开排班表…</div>
          <template v-else-if="detail">
            <section class="schedule-overview surface">
              <div class="schedule-title-row"><div><div class="title-with-status"><h2>{{ detail.record.name }}</h2><ElTag :type="locked ? 'success' : 'info'" effect="plain" size="small">{{ locked ? '已发布' : '草稿' }}</ElTag></div><p class="period-label">{{ detail.record.startDate }} — {{ detail.record.endDate }}<span>共 {{ allDates.length }} 天</span></p></div><div class="plan-actions"><ElButton :disabled="busy" text @click="openCreate(true)">复制排班</ElButton><ElButton v-if="!locked" :disabled="busy" text @click="openInfo">编辑信息</ElButton><ElButton :disabled="busy" text class="delete-plan" @click="removePlan">删除</ElButton></div></div>
              <p v-if="detail.content.note" class="schedule-note">{{ detail.content.note }}</p>
              <div class="schedule-metrics">
                <div><span>排班员工</span><strong>{{ detail.content.employees.length }}<small>位</small></strong></div>
                <div><span>计划工时</span><strong>{{ hours(detail.record.plannedMinutes) }}<small>小时</small></strong></div>
                <div><span>已排工作</span><strong>{{ workingDays }}<small>人日</small></strong></div>
                <div><span>待安排</span><strong :class="{ 'metric-pending': unassigned > 0 }">{{ unassigned }}<small>人日</small></strong></div>
              </div>
            </section>
            <section class="schedule-board surface">
              <div class="board-toolbar">
                <div class="board-date-controls">
                  <div class="schedule-view-switch" role="group" aria-label="排班视图"><button :aria-pressed="viewMode === 'timeline'" :disabled="busy || timelineDragging" @click="viewMode = 'timeline'">时间轴</button><button :aria-pressed="viewMode === 'week'" :disabled="busy || timelineDragging" @click="viewMode = 'week'">周排班</button></div>
                  <div v-if="viewMode === 'timeline'" class="week-controls day-controls"><div class="week-arrows"><button class="icon-button" aria-label="前一天" :disabled="busy || timelineDragging || activeDate <= detail.record.startDate" @click="activeDate = addDays(activeDate, -1)">‹</button><button class="icon-button" aria-label="后一天" :disabled="busy || timelineDragging || activeDate >= detail.record.endDate" @click="activeDate = addDays(activeDate, 1)">›</button></div><CalendarDatePicker v-model="activeDate" label="时间轴日期" selection="date" :min="detail.record.startDate" :max="detail.record.endDate" :disabled="busy || timelineDragging" hide-label manual /><span class="selected-weekday">{{ weekday(activeDate) }}</span></div>
                  <div v-else class="week-controls"><div class="week-arrows"><button class="icon-button" aria-label="上一周" :disabled="week <= firstWeek" @click="week = addDays(week, -7)">‹</button><button class="icon-button" aria-label="下一周" :disabled="week >= lastWeek" @click="week = addDays(week, 7)">›</button></div><strong>{{ shortDate(week) }} — {{ shortDate(addDays(week, 6)) }}</strong><button class="text-button" @click="week = weekFor(detail.record)">回到{{ today >= detail.record.startDate && today <= detail.record.endDate ? '本周' : '首周' }}</button></div>
                </div>
                <div class="board-actions">
                  <ElButton v-if="!locked && auth.can('ai:use')" :disabled="busy || timelineDragging || !detail.content.employees.length || !detail.content.shifts.length"
                    @click="dialogError = ''; planOpen = true">AI 排班辅助</ElButton>
                  <ElButton :disabled="locked || busy" @click="openResources('employees')">员工管理</ElButton><ElButton :disabled="locked || busy" @click="openResources('shifts')">班次设置</ElButton><ElButton type="primary" :disabled="locked || busy || !detail.content.employees.length" @click="openAssignment()">批量排班</ElButton></div>
              </div>
              <div class="board-filter"><label class="staff-search"><svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.5" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6.5" /><path d="m16 16 4.5 4.5" /></svg><input v-model="search" aria-label="搜索排班员工" placeholder="搜索姓名、工号或岗位" /><button v-if="search" aria-label="清空搜索" @click="search = ''">×</button></label><div v-if="viewMode === 'week'" class="shift-legend"><span v-for="shift in detail.content.shifts" :key="shift.id" class="legend-item" :class="`color-${shift.color}`"><i></i>{{ shift.name }}</span><span class="legend-item rest-legend"><i></i>休息</span></div></div>
              <div v-if="!detail.content.employees.length" class="board-empty"><span class="empty-symbol" aria-hidden="true">＋</span><h3>先添加员工，再拖动排班</h3><p>员工姓名显示在右侧，每人一条时间轴，可以拖动添加多个时段。</p><ElButton type="primary" :disabled="busy || locked" @click="openResources('employees')">添加员工</ElButton></div>
              <div v-else-if="!filteredEmployees.length" class="board-empty"><h3>没有匹配的员工</h3><p>试试其他姓名、工号或岗位。</p><ElButton text @click="search = ''">清空筛选</ElButton></div>
              <ScheduleTimeline v-else-if="viewMode === 'timeline'" :content="detail.content" :record="detail.record" :employees="filteredEmployees" :date="activeDate" :start-date="detail.record.startDate" :end-date="detail.record.endDate" :locked="locked" :busy="busy" @save="saveTimeline" @save-target="saveCopyTarget" @copied="openCopiedSchedule" @dragging="timelineDragging = $event" />
              <div v-else class="schedule-table-scroll" tabindex="0" aria-label="横向滚动查看排班表">
                <table class="schedule-table" aria-label="员工排班表">
                  <thead><tr><th class="employee-column" scope="col">员工 <span>{{ filteredEmployees.length }}</span></th><th v-for="date in visibleDates" :key="date" scope="col" :class="{ 'today-column': date === today, 'outside-range': !inRange(date) }"><span class="column-weekday">{{ weekday(date) }}<i v-if="date === today">今天</i></span><strong>{{ shortDate(date) }}</strong></th><th class="total-column" scope="col">周期合计<small>工时 / 天数</small></th></tr></thead>
                  <tbody><tr v-for="(employee, index) in filteredEmployees" :key="employee.id"><th class="employee-column" scope="row"><div class="employee-identity"><span class="employee-avatar" :class="`avatar-${index % 4}`">{{ employee.name.slice(0, 1) }}</span><div><strong>{{ employee.name }}</strong><small>{{ employee.position || '未设置岗位' }}<span v-if="employee.number"> · {{ employee.number }}</span></small></div></div></th><td v-for="date in visibleDates" :key="date" :class="{ 'today-column': date === today, 'outside-range': !inRange(date) }"><button v-if="inRange(date)" class="schedule-cell" :class="{ 'has-assignment': cellFor(employee.id, date), 'cell-locked': locked }" :aria-label="`${locked ? '查看' : '编辑'}排班 ${employee.name} ${date}`" :disabled="busy || locked" @click="openAssignment(employee, date)"><template v-if="cellFor(employee.id, date)"><span v-if="cellFor(employee.id, date)!.rest" class="rest-chip">休息</span><span v-for="shiftId in cellFor(employee.id, date)!.shiftIds" :key="shiftId" class="shift-chip" :class="`color-${shiftsById.get(shiftId)?.color}`"><strong>{{ shiftsById.get(shiftId)?.name }}</strong><small>{{ shiftsById.get(shiftId)?.startTime }}–{{ shiftsById.get(shiftId)?.endTime }}<sup v-if="shiftsById.get(shiftId)!.endTime < shiftsById.get(shiftId)!.startTime">+1</sup></small></span><span v-for="segment in cellFor(employee.id, date)!.segments || []" :key="segment.id" class="shift-chip" :class="`color-${segment.color}`"><strong>{{ segment.label }}</strong><small>{{ minuteLabel(segment.startMinute) }}–{{ minuteLabel(segment.endMinute) }}</small></span><span v-if="cellFor(employee.id, date)!.note" class="cell-note" :title="cellFor(employee.id, date)!.note">{{ cellFor(employee.id, date)!.note }}</span></template><span v-else class="empty-cell"><span aria-hidden="true">＋</span>{{ locked ? '未安排' : '排班' }}</span></button><span v-else class="outside-mark">—</span></td><td class="total-column"><strong>{{ hours(employeeTotals.get(employee.id)?.minutes || 0) }}<small> h</small></strong><span>{{ employeeTotals.get(employee.id)?.work || 0 }} 天工作 · {{ employeeTotals.get(employee.id)?.rest || 0 }} 天休息</span></td></tr></tbody>
                  <tfoot><tr><th class="employee-column" scope="row">当日人力<small>当前排班表全部员工</small></th><td v-for="date in visibleDates" :key="date" :class="{ 'outside-range': !inRange(date) }"><template v-if="inRange(date)"><strong>{{ dailyTotals.get(date)?.people || 0 }}<small> 人</small></strong><span>{{ hours(dailyTotals.get(date)?.minutes || 0) }} 小时</span></template><span v-else>—</span></td><td class="total-column"><span>按上班日期统计</span></td></tr></tfoot>
                </table>
              </div>
              <div class="board-footer"><p><span class="saved-dot"></span>所有已确认的修改均已保存<span class="footer-divider">·</span>跨夜班次归属上班日期，工时扣除休息时长</p><ElButton :type="locked ? 'default' : 'primary'" :loading="saving" :disabled="busy || (!locked && detail.record.plannedMinutes === 0)" @click="changeStatus">{{ locked ? '撤回为草稿' : '发布排班' }}</ElButton></div>
            </section>
          </template>
          <section v-else-if="!pageError && !listBusy && !listError" class="surface welcome-empty"><div class="welcome-calendar" aria-hidden="true"><svg viewBox="0 0 80 80" fill="none"><rect x="13" y="20" width="54" height="47" rx="9" stroke="currentColor" stroke-width="2" /><path d="M13 34h54M27 13v14m26-14v14" stroke="currentColor" stroke-width="2" stroke-linecap="round" /><path d="M28 47h7m10 0h7m-24 9h7" stroke="currentColor" stroke-width="3" stroke-linecap="round" /></svg></div><p class="eyebrow">从一份清楚的安排开始</p><h2>让团队的每一天井然有序</h2><p>创建排班表，添加员工与班次。<br />在同一个页面安排工作、休息，查看团队工时。</p><ElButton type="primary" @click="openCreate()">＋ 创建第一张排班表</ElButton><div class="welcome-steps"><span>01 创建排班</span><i></i><span>02 添加员工</span><i></i><span>03 安排班次</span></div></section>
        </div>
      </div>
    </div>

    <ElDialog v-model="createOpen" :title="copySource ? '复制排班' : '新建排班'" width="480px" class="schedule-dialog responsive-dialog" :close-on-click-modal="false" :close-on-press-escape="!creating" :show-close="!creating">
      <form class="schedule-form" @submit.prevent="createSchedule"><p class="dialog-intro">{{ copySource ? '沿用员工和班次，生成一份独立的新草稿。' : '先确定排班周期，再为员工安排工作和休息。' }}</p><ElAlert v-if="dialogError" :title="dialogError" type="error" :closable="false" show-icon /><fieldset :disabled="creating"><label>排班名称 <input v-model="createForm.name" aria-label="排班名称" maxlength="120" placeholder="如：人民路店 11 月第 1 周" required /></label><div class="form-two-columns"><CalendarDatePicker v-model="createForm.startDate" label="开始日期" selection="date" min="0001-01-01" max="9998-12-31" :disabled="creating" manual /><CalendarDatePicker v-model="createForm.endDate" label="结束日期" selection="date" :min="createForm.startDate" max="9998-12-31" :disabled="creating" manual /></div><p class="field-hint">可按周、月或自定义周期创建，每张最多 93 天。</p><label v-if="copySource" class="checkbox-line"><input v-model="copyAssignments" type="checkbox" />同时复制已有安排，按新开始日期平移</label><p v-if="copySource" class="field-hint">超出新排班周期的安排会自动略过。取消勾选则仅复制员工与班次。</p></fieldset><div class="dialog-footer"><ElButton :disabled="creating" @click="createOpen = false">取消</ElButton><ElButton type="primary" native-type="submit" :loading="creating">{{ copySource ? '创建副本' : '创建排班' }}</ElButton></div></form>
    </ElDialog>

    <SchedulePlanDialog v-if="detail && planOpen && !locked && auth.can('ai:use')" :key="detail.record.id"
      :detail="detail" :initial-date="activeDate" :dates="allDates" :saving="saving" :save-error="dialogError"
      @close="planOpen = false" @apply="applyPlan" />
    <ScheduleResourcesDialog v-if="detail" v-model="resourceOpen" :mode="resourceMode" :content="detail.content" :busy="saving" :error="dialogError" @save="saveResources" />

    <ElDialog v-model="infoOpen" title="编辑排班信息" width="480px" class="schedule-dialog responsive-dialog" :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving"><form class="schedule-form" @submit.prevent="saveInfo"><ElAlert v-if="dialogError" :title="dialogError" type="error" :closable="false" show-icon /><fieldset :disabled="saving"><label>排班名称<input v-model="infoForm.name" aria-label="排班名称" maxlength="120" required /></label><label>排班说明<input v-model="infoForm.note" aria-label="排班说明" maxlength="500" placeholder="选填，如：周末高峰时段请提前到岗" /></label><p class="field-hint">排班周期创建后固定。如需调整周期，可以复制为一张新表。</p></fieldset><div class="dialog-footer"><ElButton :disabled="saving" @click="infoOpen = false">取消</ElButton><ElButton type="primary" native-type="submit" :loading="saving">保存信息</ElButton></div></form></ElDialog>

    <ElDialog v-model="assignOpen" :title="singleCell ? '安排班次' : '批量排班'" width="620px" class="schedule-dialog responsive-dialog" :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
      <form v-if="detail" class="schedule-form assignment-form" @submit.prevent="saveAssignments()"><ElAlert v-if="dialogError" :title="dialogError" type="error" :closable="false" show-icon /><fieldset :disabled="saving"><div v-if="singleCell" class="single-assignment-heading"><span class="assignment-avatar">{{ detail.content.employees.find(employee => employee.id === assignForm.employeeIds[0])?.name.slice(0, 1) }}</span><div><strong>{{ detail.content.employees.find(employee => employee.id === assignForm.employeeIds[0])?.name }}</strong><span>{{ assignForm.dates[0] }} {{ weekday(assignForm.dates[0]!) }}</span></div></div><template v-else><div class="selection-label"><span>选择员工 <small>已选 {{ assignForm.employeeIds.length }} 位</small></span><button type="button" class="text-button" @click="assignForm.employeeIds = assignForm.employeeIds.length === detail.content.employees.length ? [] : detail.content.employees.map(employee => employee.id)">{{ assignForm.employeeIds.length === detail.content.employees.length ? '取消全选' : '全选员工' }}</button></div><div class="choice-list employee-choices"><label v-for="employee in detail.content.employees" :key="employee.id" class="choice-chip"><input v-model="assignForm.employeeIds" type="checkbox" :value="employee.id" /><span>{{ employee.name }}<small v-if="employee.number"> · {{ employee.number }}</small></span></label></div><div class="selection-label"><span>选择日期 <small>已选 {{ assignForm.dates.length }} 天</small></span><button type="button" class="text-button" @click="assignForm.dates = assignForm.dates.length === allDates.length ? [] : [...allDates]">{{ assignForm.dates.length === allDates.length ? '取消全选' : '全选日期' }}</button></div><CalendarDatePicker v-model="assignForm.dates" label="排班日期" selection="dates" :min="detail.record.startDate" :max="detail.record.endDate" :disabled="saving" hide-label /></template><div class="assignment-mode" role="group" aria-label="安排类型"><label :class="{ selected: assignmentMode === 'WORK' }"><input v-model="assignmentMode" type="radio" value="WORK" name="assignment-mode" />安排工作</label><label :class="{ selected: assignmentMode === 'REST' }"><input v-model="assignmentMode" type="radio" value="REST" name="assignment-mode" />安排休息</label></div><p v-if="singleCell && assignmentMode === 'WORK' && assignForm.segments.length" class="field-hint">保留时间轴中安排的 {{ assignForm.segments.length }} 个独立时段；可回到时间轴逐段修改。</p><div v-if="assignmentMode === 'WORK'" class="shift-choices"><label v-for="shift in detail.content.shifts" :key="shift.id" class="shift-choice" :class="[`color-${shift.color}`, { checked: assignForm.shiftIds.includes(shift.id) }]"><input v-model="assignForm.shiftIds" type="checkbox" :value="shift.id" :aria-label="`选择${shift.name}`" /><span><strong>{{ shift.name }}</strong><small>{{ shift.startTime }} — {{ shift.endTime }}{{ shift.endTime < shift.startTime ? '（次日）' : '' }}</small></span></label><p v-if="!detail.content.shifts.length" class="field-hint">请先关闭弹窗，在“班次设置”中添加班次。</p><p v-else class="field-hint">可选择多个不重叠班次，用于分段上班。</p></div><p v-else class="rest-description">将所选日期标记为休息，已有工作安排会被替换。</p><label>排班备注<input v-model="assignForm.note" aria-label="排班备注" maxlength="120" placeholder="选填，如：负责开店准备" /></label><p v-if="!singleCell && existingSelection" class="replace-notice">保存将替换所选范围内已有的 {{ existingSelection }} 个人日安排。</p></fieldset><div class="dialog-footer"><ElButton v-if="canClear" type="danger" text :disabled="saving" class="clear-assignment" @click="saveAssignments(true)">清除安排</ElButton><ElButton :disabled="saving" @click="assignOpen = false">取消</ElButton><ElButton type="primary" native-type="submit" :loading="saving">保存排班</ElButton></div></form>
    </ElDialog>
  </AppShell>
</template>

<style scoped>
.schedule-page { max-width: 1640px; margin: 0 auto; }
.schedule-heading { display: flex; justify-content: space-between; align-items: center; gap: 20px; padding-top: 38px; }
.schedule-heading h1 { font-size: 32px; letter-spacing: -.7px; }
.schedule-heading .eyebrow { font-size: 10px; margin-bottom: 10px; letter-spacing: 1.5px; }
.schedule-heading .description { margin: 10px 0 10px; font-size: 13px; }
.button-plus { font-size: 19px; line-height: 1; margin-right: 3px; }
.schedule-layout { display: grid; grid-template-columns: 232px minmax(0, 1fr); gap: 22px; align-items: start; }
.schedule-sidebar { padding: 20px 14px 16px; }
.sidebar-heading { display: flex; align-items: center; justify-content: space-between; padding: 0 6px 13px; }
.sidebar-heading h2 { font-size: 14px; }
.sidebar-heading h2 span { margin-left: 5px; padding: 2px 6px; border-radius: 4px; background: #f0f3ed; color: #829181; font-size: 11px; font-weight: 400; }
.icon-button { display: inline-grid; place-items: center; width: 30px; height: 30px; border: 1px solid #e2e8e0; border-radius: 6px; color: #577365; background: #fff; cursor: pointer; font-size: 21px; }
.icon-button:disabled { opacity: .35; cursor: default; }
button:focus-visible, input:focus-visible, .schedule-table-scroll:focus-visible { outline: 2px solid #88b4a1; outline-offset: 2px; }
.plan-list { display: grid; gap: 7px; }
.plan-card { display: flex; flex-direction: column; align-items: stretch; gap: 12px; width: 100%; padding: 15px 13px; border: 1px solid transparent; border-radius: 9px; color: #486154; background: transparent; text-align: left; cursor: pointer; transition: background .15s; font: inherit; }
.plan-card:hover { background: #f7f9f5; }
.plan-card.selected { background: #edf4eb; border-color: #cfdfca; color: #275c47; }
.plan-card:disabled { cursor: wait; }
.plan-card-top, .plan-card-bottom { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.plan-date { color: #84917f; font-size: 10px; letter-spacing: .3px; }
.plan-card strong { font-weight: 600; font-size: 13px; overflow-wrap: anywhere; line-height: 1.5; }
.status-dot { width: 6px; height: 6px; border-radius: 50%; background: #b4bdae; flex-shrink: 0; }
.status-dot.published { background: #47996f; }
.plan-card-bottom { color: #85917f; font-size: 11px; }
.sidebar-message { padding: 25px 8px; color: #8b9687; font-size: 12px; line-height: 1.9; }
.sidebar-tip { display: flex; gap: 9px; border-top: 1px solid #eaf0e6; padding: 18px 6px 0; margin-top: 20px; }
.tip-mark { display: grid; place-items: center; width: 14px; height: 14px; margin-top: 2px; border: 1px solid #a4b49c; border-radius: 50%; color: #8f9f87; font-family: Georgia, serif; font-size: 10px; flex-shrink: 0; }
.sidebar-tip p { margin: 0; color: #8f9a89; font-size: 10px; line-height: 1.9; }
.schedule-sidebar :deep(.el-pagination) { justify-content: center; margin-top: 16px; }
.schedule-content { min-width: 0; display: grid; gap: 18px; }
.schedule-content > .page-alert { margin: 0; }
.schedule-overview { padding: 24px 26px 0; }
.schedule-title-row { display: flex; justify-content: space-between; align-items: flex-start; gap: 20px; }
.title-with-status { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.title-with-status h2 { font-size: 19px; line-height: 1.5; }
.period-label { margin: 9px 0 0; font-size: 11px; color: #85917f; font-variant-numeric: tabular-nums; }
.period-label span { margin-left: 14px; }
.plan-actions { display: flex; flex-shrink: 0; flex-wrap: wrap; align-items: center; gap: 0; }
.plan-actions .el-button { margin: 0; font-size: 11px; }
.delete-plan { color: #a4776c; }
.schedule-note { color: #7f8d79; margin: 14px 0 0; font-size: 12px; line-height: 1.8; }
.schedule-metrics { display: grid; grid-template-columns: repeat(4, 1fr); margin-top: 24px; padding: 20px 0 22px; border-top: 1px solid #edf0e8; }
.schedule-metrics > div { display: flex; flex-direction: column; gap: 9px; padding-left: 28px; border-left: 1px solid #eaf0e6; }
.schedule-metrics > div:first-child { padding-left: 0; border: 0; }
.schedule-metrics > div > span { font-size: 11px; color: #8a9583; }
.schedule-metrics strong { font-size: 27px; font-weight: 500; letter-spacing: -.8px; font-variant-numeric: tabular-nums; }
.schedule-metrics strong small { margin-left: 7px; color: #8b9785; font-size: 10px; font-weight: 400; letter-spacing: 0; }
.schedule-metrics strong.metric-pending { color: #b28a46; }
.schedule-board { padding: 0; overflow: hidden; }
.board-toolbar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 16px; padding: 22px 24px 18px; }
.board-date-controls { display: flex; align-items: center; gap: 18px; flex-wrap: wrap; }
.schedule-view-switch { display: inline-flex; gap: 3px; padding: 3px; border: 1px solid #e1e8da; border-radius: 7px; background: #f6f9f2; }
.schedule-view-switch button { border: 0; border-radius: 4px; padding: 7px 12px; background: transparent; color: #90a083; cursor: pointer; font: inherit; font-size: 12px; }
.schedule-view-switch button[aria-pressed=true] { background: #fff; color: #376e4e; box-shadow: 0 1px 4px #45623516; }
.day-controls { gap: 9px; }
.day-controls .order-date-filter { width: 135px; }
.selected-weekday { color: #97a58b; font-size: 11px; }
.week-controls { display: flex; align-items: center; gap: 14px; flex-wrap: wrap; }
.week-arrows { display: flex; gap: 5px; }
.week-controls > strong { font-size: 14px; font-weight: 600; font-variant-numeric: tabular-nums; }
.text-button { background: none; padding: 3px 0; border: 0; color: #7b9271; font: inherit; font-size: 11px; cursor: pointer; }
.board-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.board-actions .el-button { min-height: 34px; padding: 0 13px; font-size: 11px; margin: 0; border-radius: 6px; }
.board-filter { display: flex; justify-content: space-between; align-items: center; gap: 18px; padding: 0 24px 18px; flex-wrap: wrap; }
.staff-search { display: flex; align-items: center; gap: 8px; color: #95a28d; }
.staff-search input { border: 0; background: none; color: #48614e; width: 190px; max-width: 100%; font: inherit; font-size: 11px; padding: 6px 0; }
.staff-search input::placeholder { color: #a2ac9b; }
.staff-search button { border: 0; background: none; color: #8a9981; cursor: pointer; }
.shift-legend { display: flex; flex-wrap: wrap; gap: 13px; }
.legend-item { display: inline-flex; align-items: center; gap: 5px; font-size: 11px; color: #748168; }
.legend-item i { width: 6px; height: 6px; border-radius: 2px; background: var(--shift-color); }
.rest-legend i { background: #c2c9bb; }
.color-green { --shift-color: #39866b; --shift-bg: #eaf4ee; --shift-border: #d5e8dc; }
.color-blue { --shift-color: #4c83bd; --shift-bg: #edf3fb; --shift-border: #dce7f4; }
.color-purple { --shift-color: #8e6abc; --shift-bg: #f2eef8; --shift-border: #e4dbef; }
.color-amber { --shift-color: #bd8732; --shift-bg: #fbf4e6; --shift-border: #f0e2c5; }
.color-rose { --shift-color: #ba6a86; --shift-bg: #faf0f3; --shift-border: #f0dfe6; }
.color-slate { --shift-color: #738394; --shift-bg: #f0f3f6; --shift-border: #e1e7ed; }
.schedule-table-scroll { overflow: auto; width: 100%; max-height: 65vh; }
.schedule-table { border-collapse: separate; border-spacing: 0; width: 100%; min-width: 1020px; font-size: 12px; table-layout: fixed; }
.schedule-table th, .schedule-table td { border-right: 1px solid #eaf0e6; border-bottom: 1px solid #eaf0e6; }
.schedule-table th:last-child, .schedule-table td:last-child { border-right: 0; }
.schedule-table thead th { position: sticky; top: 0; z-index: 3; text-align: left; padding: 15px 12px; background: #f8faf6; color: #74846a; font-weight: 400; }
.column-weekday { display: flex; align-items: center; gap: 5px; font-size: 10px; margin-bottom: 6px; }
.column-weekday i { padding: 1px 3px; font-style: normal; border-radius: 3px; background: #e1edde; color: #4a7f4e; font-size: 9px; }
.schedule-table thead th > strong { font-weight: 500; font-size: 14px; color: #4f6950; font-variant-numeric: tabular-nums; }
.schedule-table .employee-column { position: sticky; left: 0; width: 175px; z-index: 2; background: #fff; padding: 15px 18px; text-align: left; }
.schedule-table thead .employee-column { background: #f8faf6; z-index: 4; font-size: 11px; }
.employee-column > span { margin-left: 5px; color: #a0ad95; font-size: 10px; }
.schedule-table .total-column { width: 139px; padding: 12px 14px; text-align: right; background: #fcfdfa; font-variant-numeric: tabular-nums; }
.total-column > small, .total-column > span, tfoot th > small { display: block; margin-top: 6px; font-size: 10px; font-weight: 400; color: #93a089; line-height: 1.6; }
.total-column > strong { font-size: 16px; font-weight: 500; color: #4d6b4c; }
.total-column > strong small { font-size: 10px; color: #95a48b; }
.employee-identity { display: flex; align-items: center; gap: 10px; }
.employee-avatar { display: grid; place-items: center; flex-shrink: 0; width: 31px; height: 31px; border-radius: 9px; font-size: 12px; font-weight: 400; color: #71876b; background: #ecf1e7; }
.avatar-1 { background: #f1ede5; color: #a28a63; }.avatar-2 { background: #e9eef2; color: #758d9a; }.avatar-3 { background: #f2eaf0; color: #9a7790; }
.employee-identity strong { font-size: 13px; font-weight: 500; color: #526849; }
.employee-identity small { display: block; font-size: 10px; font-weight: 400; color: #849177; margin-top: 6px; overflow-wrap: anywhere; line-height: 1.5; }
.schedule-table tbody td { padding: 5px; vertical-align: top; height: 95px; }
.schedule-table tbody .total-column { vertical-align: middle; padding: 12px 14px; }
.schedule-cell { display: flex; flex-direction: column; align-items: stretch; gap: 5px; min-height: 83px; width: 100%; border: 1px solid transparent; border-radius: 7px; padding: 5px; background: transparent; cursor: pointer; font: inherit; text-align: left; }
.schedule-cell:hover:not(:disabled) { border-color: #d5e4cd; background: #f9fbf7; }
.schedule-cell.cell-locked { cursor: default; opacity: 1; }
.empty-cell { display: flex; flex: 1; justify-content: center; align-items: center; gap: 3px; width: 100%; color: #bdc7b4; font-size: 10px; opacity: .55; }
.empty-cell > span { font-size: 15px; }
.schedule-cell:hover .empty-cell, .schedule-cell:focus-visible .empty-cell { color: #719863; opacity: 1; }
.shift-chip { display: flex; flex-direction: column; gap: 6px; padding: 9px 8px; border-radius: 5px; border-left: 2px solid var(--shift-color); background: var(--shift-bg); color: var(--shift-color); }
.shift-chip strong { font-size: 12px; font-weight: 500; }
.shift-chip small { font-size: 11px; font-variant-numeric: tabular-nums; white-space: nowrap; letter-spacing: -.3px; }
.shift-chip sup { margin-left: 2px; font-size: 8px; }
.rest-chip { align-self: center; display: block; margin: auto; color: #9da991; font-size: 11px; padding: 16px 0; }
.cell-note { font-size: 10px; color: #7e8a72; padding-inline: 3px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.schedule-table .today-column { background: #fcfdf8; }
.schedule-table thead .today-column { background: #eef4e8; }
.schedule-table .outside-range { background: #fafbf8; color: #c9d0c2; }
.outside-mark { display: block; padding-top: 30px; text-align: center; font-size: 11px; }
.schedule-table tfoot { background: #fbfcf9; }
.schedule-table tfoot td { padding: 15px; font-size: 11px; color: #839477; }
.schedule-table tfoot td strong { font-weight: 500; font-size: 12px; color: #6b835e; }
.schedule-table tfoot td small { font-size: 10px; font-weight: 400; }
.schedule-table tfoot td > span { display: block; font-size: 9px; color: #a0ad95; margin-top: 5px; }
.schedule-table tfoot th { font-size: 10px; font-weight: 500; color: #7e9071; background: #fbfcf9; }
.board-footer { padding: 18px 22px; display: flex; justify-content: space-between; align-items: center; gap: 16px; flex-wrap: wrap; }
.board-footer p { display: flex; align-items: center; flex-wrap: wrap; gap: 7px; margin: 0; color: #9aa58f; font-size: 9px; line-height: 1.8; }
.saved-dot { width: 5px; height: 5px; background: #91b47d; border-radius: 50%; }
.footer-divider { color: #c3ccba; margin-inline: 3px; }
.board-footer .el-button { min-height: 33px; font-size: 11px; padding: 0 16px; }
.board-empty, .schedule-loading { padding: 65px 24px; display: flex; flex-direction: column; align-items: center; text-align: center; }
.board-empty h3 { font-size: 16px; font-weight: 500; margin: 20px 0 0; }
.board-empty p { font-size: 12px; color: #97a18d; line-height: 1.8; margin: 12px 0 25px; }
.empty-symbol { width: 50px; height: 50px; display: grid; place-items: center; font-size: 26px; color: #87a277; background: #f1f5ec; border-radius: 15px; }
.schedule-loading { color: #8c9e7f; gap: 18px; font-size: 13px; }
.loading-calendar { font-size: 45px; color: #b9c8ad; }
.welcome-empty { text-align: center; padding: 60px 24px 46px; min-height: 500px; }
.welcome-calendar { width: 92px; height: 92px; margin: 0 auto 26px; padding: 6px; border-radius: 25px; color: #75956c; background: #f0f5e9; transform: rotate(-5deg); }
.welcome-calendar svg { width: 100%; height: 100%; }
.welcome-empty .eyebrow { font-size: 10px; color: #9aa98f; }
.welcome-empty h2 { font-size: 23px; font-weight: 500; }
.welcome-empty > p:not(.eyebrow) { font-size: 12px; line-height: 2; margin: 17px 0 28px; color: #97a08e; }
.welcome-steps { display: flex; align-items: center; justify-content: center; gap: 12px; margin-top: 45px; color: #a7b19f; font-size: 9px; }
.welcome-steps i { height: 1px; width: 30px; background: #e2e9db; }
.schedule-form { display: grid; gap: 18px; }
.dialog-intro { margin: -3px 0 0; font-size: 12px; line-height: 1.8; color: #85917c; }
.schedule-form fieldset { border: 0; padding: 0; margin: 0; min-width: 0; display: grid; gap: 20px; }
.schedule-form label:not(.choice-chip, .shift-choice, .checkbox-line) { display: grid; gap: 9px; font-size: 12px; color: #607452; }
.schedule-form input:not([type=checkbox], [type=radio]) { width: 100%; min-width: 0; height: 41px; padding: 0 12px; border: 1px solid #dce4d5; border-radius: 7px; color: #3b5c32; font: inherit; font-size: 13px; background: #fff; }
.schedule-form input::placeholder { color: #acb5a4; }
.form-two-columns { display: grid; grid-template-columns: 1fr 1fr; gap: 15px; }
.field-hint { margin: -8px 0 0; color: #9aa58e; font-size: 11px; line-height: 1.8; }
.checkbox-line { display: flex; align-items: center; gap: 7px; font-size: 12px; color: #718467; line-height: 1.8; }
.schedule-form input[type=checkbox], .schedule-form input[type=radio] { accent-color: #25675a; width: 14px; height: 14px; margin: 0; flex-shrink: 0; }
.dialog-footer { display: flex; justify-content: flex-end; align-items: center; gap: 3px; margin-top: 7px; }
.dialog-footer .clear-assignment { margin-right: auto; font-size: 12px; }
.single-assignment-heading { display: flex; align-items: center; gap: 13px; padding: 15px; border-radius: 9px; background: #f5f8f0; }
.assignment-avatar { width: 36px; height: 36px; display: grid; place-items: center; color: #708d60; background: #e6eddd; border-radius: 10px; font-size: 14px; }
.single-assignment-heading strong { font-size: 14px; font-weight: 500; }
.single-assignment-heading div > span { display: block; margin-top: 6px; color: #98a28d; font-size: 11px; }
.selection-label { display: flex; justify-content: space-between; align-items: center; font-size: 12px; color: #607452; }
.selection-label small { color: #a4ae98; margin-left: 6px; font-size: 10px; }
.choice-list { display: flex; flex-wrap: wrap; gap: 8px; margin-top: -8px; max-height: 160px; overflow-y: auto; padding: 3px; }
.choice-chip { display: flex; align-items: center; gap: 7px; padding: 9px 11px; border: 1px solid #e3e9db; border-radius: 6px; cursor: pointer; font-size: 12px; color: #718366; }
.choice-chip:has(input:checked) { border-color: #a8bf9b; background: #f1f6eb; }
.choice-chip small { color: #9ca991; font-size: 10px; }
.choice-chip:has(input:focus-visible) { outline: 2px solid #88b4a1; outline-offset: 1px; }
.assignment-mode { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
.assignment-mode label { display: flex !important; flex-direction: row; justify-content: center; align-items: center; padding: 11px; border: 1px solid #e3e9db; border-radius: 7px; cursor: pointer; }
.assignment-mode label.selected { background: #f0f6ea; border-color: #adc49f; }
.shift-choices { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.shift-choice { display: flex; align-items: center; gap: 11px; padding: 13px; border: 1px solid #e4e8df; border-radius: 8px; cursor: pointer; }
.shift-choice.checked { border-color: var(--shift-color); background: var(--shift-bg); }
.shift-choice strong { color: var(--shift-color); font-size: 12px; font-weight: 500; }
.shift-choice small { display: block; margin-top: 7px; color: #9aa58e; font-size: 10px; }
.shift-choices .field-hint { grid-column: 1 / -1; margin-top: 0; }
.rest-description { background: #f7f9f4; color: #8f9e80; margin: 0; padding: 18px; border-radius: 7px; font-size: 12px; line-height: 1.8; }
.replace-notice { margin: -4px 0 0; padding: 10px 12px; color: #ad8b51; font-size: 11px; background: #fcf8ef; border-radius: 6px; }
@media (max-width: 1100px) { .schedule-layout { grid-template-columns: 195px minmax(0, 1fr); gap: 16px; }.schedule-title-row { flex-direction: column; gap: 10px; }.schedule-sidebar { padding-inline: 10px; }.schedule-metrics > div { padding-left: 16px; }.board-toolbar { padding-inline: 18px; }.board-filter { padding-inline: 18px; } }
@media (max-width: 760px) {
  .schedule-heading { align-items: flex-start; flex-wrap: wrap; gap: 10px; padding-top: 20px; }
  .schedule-heading h1 { font-size: 25px; }
  .schedule-heading .eyebrow { font-size: 10px; margin-bottom: 6px; }
  .schedule-heading .description { margin: 6px 0; font-size: 13px; }
  .schedule-heading > .el-button { min-height: 44px; margin-left: auto; }
  .schedule-layout { grid-template-columns: minmax(0, 1fr); gap: 12px; }
  .schedule-content { gap: 12px; }
  .schedule-sidebar { min-width: 0; padding: 14px; }
  .sidebar-heading { padding-bottom: 8px; }
  .sidebar-tip { display: none; }
  .plan-list { display: flex; overflow-x: auto; scroll-snap-type: x proximity; padding: 2px 0; }
  .plan-card { flex: 0 0 min(190px, 80%); padding: 12px; gap: 8px; scroll-snap-align: start; }
  .sidebar-message { margin: 0; padding: 10px; }
  .schedule-overview { padding: 16px 16px 0; }
  .schedule-title-row { gap: 4px; }
  .title-with-status { flex-wrap: wrap; }
  .title-with-status h2 { font-size: 19px; }
  .period-label { font-size: 12px; }
  .plan-actions .el-button { min-height: 44px; font-size: 13px; }
  .schedule-metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; padding-block: 12px; margin-top: 8px; }
  .schedule-metrics > div { gap: 5px; padding: 10px; border: 0; border-radius: 7px; background: #f5f8f3; }
  .schedule-metrics > div:first-child { padding-left: 10px; }
  .schedule-metrics > div > span { font-size: 12px; color: #596f5b; }
  .schedule-metrics strong { font-size: 21px; overflow-wrap: anywhere; }
  .schedule-metrics strong small { font-size: 11px; margin-left: 4px; }
  .board-toolbar { gap: 12px; padding: 14px; }
  .board-date-controls { width: 100%; gap: 10px; }
  .schedule-view-switch { display: flex; width: 100%; }
  .schedule-view-switch button { flex: 1; min-height: 40px; font-size: 14px; }
  .week-controls { width: 100%; gap: 8px; }
  .week-controls .icon-button, .sidebar-heading .icon-button { width: 44px; height: 44px; }
  .week-controls > strong { font-size: 13px; }
  .week-controls .text-button { min-height: 44px; }
  .board-actions { width: 100%; }
  .board-actions .el-button { flex: 1 0 auto; min-height: 44px; padding-inline: 8px; font-size: 13px; }
  .board-filter { padding: 0 14px 12px; gap: 10px; }
  .staff-search { width: 100%; min-height: 44px; padding-inline: 10px; border: 1px solid #dce4d5; border-radius: 7px; }
  .staff-search svg { flex: none; }
  .staff-search input { flex: 1; min-width: 0; font-size: 16px; }
  .staff-search button { min-width: 36px; min-height: 40px; }
  .board-footer { padding: 12px 14px; }
  .board-footer p { font-size: 12px; }
  .board-footer .el-button { min-height: 44px; margin-left: auto; font-size: 14px; }
  .schedule-table .employee-column { width: 136px; padding: 10px; }
  .schedule-table { min-width: 990px; }
  .schedule-table-scroll { max-height: 64dvh; }
  .welcome-empty { min-height: 0; padding: 24px 16px; }
  .welcome-empty h2 { font-size: 20px; }
  .welcome-steps { gap: 7px; font-size: 10px; }
  .welcome-steps i { width: 15px; }
  .schedule-form input:not([type=checkbox], [type=radio]) { min-height: 44px; font-size: 16px; }
  .form-two-columns { grid-template-columns: minmax(0, 1fr); gap: 12px; }
  .choice-chip, .shift-choice, .assignment-mode label, .dialog-footer .el-button { min-height: 44px; }
  .shift-choices { grid-template-columns: minmax(0, 1fr); }
  .dialog-footer { flex-wrap: wrap; gap: 8px; }
  .dialog-footer .el-button + .el-button { margin-left: 0; }
}
</style>
