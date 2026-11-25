<script setup lang="ts">
import CalendarDatePicker from './CalendarDatePicker.vue'
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElDialog, ElMessageBox } from 'element-plus'
import ScheduleCopyDayDialog from './ScheduleCopyDayDialog.vue'
import type { ScheduleContent, ScheduleCopyTargetSave, ScheduleDetail, ScheduleEmployee, ScheduleRecord, ScheduleSegment, ShiftColor } from '../types/schedule'
import { cellMinutes, cloneContent, dateText, hours } from '../utils/schedule'
import { minuteLabel, minuteTime, replaceTimelineSegment, sourceKey, timeMinute, timelineColors, timelineConflict, timelineItems, type SegmentSource, type TimelineItem } from '../utils/schedule-timeline'

const props = defineProps<{
  content: ScheduleContent; record: ScheduleRecord; employees: ScheduleEmployee[]; date: string; startDate: string; endDate: string; locked: boolean; busy: boolean
}>()
const emit = defineEmits<{
  save: [content: ScheduleContent, onResult: (error: string) => void]
  dragging: [value: boolean]
  'save-target': [request: ScheduleCopyTargetSave, onResult: (error: string, detail?: ScheduleDetail) => void]
  copied: [detail: ScheduleDetail, date: string]
}>()

const SNAP = 15
const scroller = ref<HTMLElement | null>(null)
const showNextDay = ref(false), color = ref<ShiftColor>('green'), interactionError = ref('')
const now = ref(new Date())
const axisMinutes = computed(() => showNextDay.value ? 2880 : 1440)
const axisHours = computed(() => axisMinutes.value / 60)
const ticks = computed(() => Array.from({ length: axisHours.value + 1 }, (_, hour) => hour * 60))
const currentMinute = computed(() => dateText(now.value) === props.date ? now.value.getHours() * 60 + now.value.getMinutes() : -1)
const rows = computed(() => props.employees.map(employee => {
  const cell = props.content.cells.find(cell => cell.employeeId === employee.id && cell.date === props.date)
  return { employee, cell, items: timelineItems(props.content, props.date, employee.id, showNextDay.value), minutes: cell ? cellMinutes(cell, props.content.shifts) : 0 }
}))
const scheduledPeople = computed(() => rows.value.filter(row => row.minutes > 0).length)
const dayMinutes = computed(() => rows.value.reduce((total, row) => total + row.minutes, 0))
const editorOpen = ref(false), editorError = ref(''), editorSource = ref<SegmentSource | null>(null)
const copyOpen = ref(false), copyEmployeeId = ref(''), copyDate = ref('')
const form = reactive({ id: '', employeeId: '', date: '', label: '工作', startTime: '09:00', endTime: '10:00', nextDay: false, breakMinutes: 0, color: 'green' as ShiftColor, note: '' })

type DragKind = 'create' | 'move' | 'start' | 'end'
interface Drag {
  kind: DragKind; pointerId: number; axis: HTMLElement; source: SegmentSource | null
  original: ScheduleSegment; segment: ScheduleSegment; employeeId: string
  anchorMinute: number; clientStartX: number; clientStartY: number; moved: boolean
}
const drag = shallowRef<Drag | null>(null)
const pending = shallowRef<{ source: SegmentSource | null; employeeId: string; segment: ScheduleSegment } | null>(null)
const preview = computed(() => drag.value || pending.value)
const dragError = computed(() => drag.value
  ? timelineConflict(props.content, drag.value.employeeId, props.date, drag.value.segment, drag.value.source) : '')
const dragDescription = computed(() => {
  if (!drag.value) return ''
  const employee = props.content.employees.find(employee => employee.id === drag.value!.employeeId)
  const segment = drag.value.segment
  return `${employee?.name || ''} · ${minuteLabel(segment.startMinute)} — ${minuteLabel(segment.endMinute)} · ${hours(segment.endMinute - segment.startMinute - segment.breakMinutes)} 小时${dragError.value ? ` · ${dragError.value}` : ''}`
})
let latestPointer = { x: 0, y: 0 }, animationFrame = 0, timer: ReturnType<typeof setInterval> | undefined
let suppressClickUntil = 0

function clamp(value: number, min: number, max: number) { return Math.max(min, Math.min(max, value)) }
function snap(value: number) { return Math.round(value / SNAP) * SNAP }
function pointerMinute(axis: HTMLElement, clientX: number) {
  const bounds = axis.getBoundingClientRect()
  return (clientX - bounds.left) / bounds.width * axisMinutes.value
}
function itemStyle(start: number, end: number) {
  const from = Math.max(0, start), to = Math.min(axisMinutes.value, end)
  return { left: `${from / axisMinutes.value * 100}%`, width: `${Math.max(0, to - from) / axisMinutes.value * 100}%` }
}
function itemTitle(item: TimelineItem) {
  return `${item.adjacent ? `${item.source.date} ` : ''}${item.segment.label} ${minuteLabel(item.segment.startMinute)} — ${minuteLabel(item.segment.endMinute)}${item.segment.breakMinutes ? `，休息 ${item.segment.breakMinutes} 分钟` : ''}${item.segment.note ? `，${item.segment.note}` : ''}`
}
function isSource(item: TimelineItem) { return !!preview.value?.source && sourceKey(preview.value.source) === item.key }
function newSegment(startMinute: number, endMinute: number): ScheduleSegment {
  return { id: crypto.randomUUID(), startMinute, endMinute, breakMinutes: 0, label: '工作', color: color.value, note: '' }
}
function beginCreate(event: PointerEvent, employeeId: string) {
  if (props.locked || props.busy || drag.value || pending.value || event.button !== 0 || (event.target as HTMLElement).closest('button, .adjacent-segment')) return
  const axis = event.currentTarget as HTMLElement
  const minute = snap(pointerMinute(axis, event.clientX))
  if (minute >= 1440) { interactionError.value = '次日区域用于延长跨夜时段。创建次日的工作安排时，请先切换日期。'; return }
  const start = clamp(minute, 0, 1425)
  beginDrag(event, axis, 'create', employeeId, newSegment(start, start + SNAP), null)
}
function beginExisting(event: PointerEvent, item: TimelineItem, kind: DragKind) {
  if (props.locked || props.busy || drag.value || pending.value || item.adjacent || event.button !== 0) return
  const axis = (event.currentTarget as HTMLElement).closest('.timeline-track') as HTMLElement
  const segment = { ...item.segment, id: item.source.kind === 'shift' ? crypto.randomUUID() : item.segment.id }
  beginDrag(event, axis, kind, item.source.employeeId, segment, item.source)
}
function beginDrag(event: PointerEvent, axis: HTMLElement, kind: DragKind, employeeId: string, segment: ScheduleSegment, source: SegmentSource | null) {
  event.preventDefault(); interactionError.value = ''
  latestPointer = { x: event.clientX, y: event.clientY }
  drag.value = { kind, pointerId: event.pointerId, axis, source, original: { ...segment }, segment: { ...segment }, employeeId,
    anchorMinute: pointerMinute(axis, event.clientX), clientStartX: event.clientX, clientStartY: event.clientY, moved: false }
  axis.setPointerCapture(event.pointerId)
  emit('dragging', true)
  animationFrame = requestAnimationFrame(scrollDuringDrag)
}
function updateDrag(clientX: number, clientY: number) {
  const state = drag.value
  if (!state) return
  const moved = state.moved || Math.hypot(clientX - state.clientStartX, clientY - state.clientStartY) > 4
  if (!moved) return
  const minute = pointerMinute(state.axis, clientX)
  let start = state.original.startMinute, end = state.original.endMinute, employeeId = state.employeeId
  const minDuration = Math.max(SNAP, Math.ceil((state.original.breakMinutes + 1) / SNAP) * SNAP)
  if (state.kind === 'create') {
    const anchor = snap(state.anchorMinute), point = snap(clamp(minute, 0, axisMinutes.value))
    start = clamp(Math.min(anchor, point), 0, 1425)
    end = clamp(Math.max(anchor, point), start + SNAP, Math.min(axisMinutes.value, start + 1439))
  } else if (state.kind === 'move') {
    const duration = end - start
    start = clamp(start + snap(minute - state.anchorMinute), 0, 1425)
    end = start + duration
    const hit = document.elementFromPoint(clientX, clientY)?.closest<HTMLElement>('[data-timeline-employee]')
    if (hit?.dataset.timelineEmployee && props.employees.some(employee => employee.id === hit.dataset.timelineEmployee)) employeeId = hit.dataset.timelineEmployee
  } else if (state.kind === 'start') {
    start = clamp(snap(minute), Math.max(0, end - 1439), Math.min(1425, end - minDuration))
  } else {
    end = clamp(snap(minute), start + minDuration, Math.min(axisMinutes.value, start + 1439))
  }
  if (state.moved !== moved || state.segment.startMinute !== start || state.segment.endMinute !== end || state.employeeId !== employeeId) {
    drag.value = { ...state, moved, employeeId, segment: { ...state.segment, startMinute: start, endMinute: end } }
  }
}
function pointerMove(event: PointerEvent) {
  if (drag.value?.pointerId !== event.pointerId) return
  event.preventDefault(); latestPointer = { x: event.clientX, y: event.clientY }; updateDrag(event.clientX, event.clientY)
}
function scrollDuringDrag() {
  const container = scroller.value
  if (!drag.value || !container) return
  if (drag.value.moved) {
    const bounds = container.getBoundingClientRect()
    const nameWidth = window.innerWidth <= 760 ? 142 : 176
    const right = bounds.right - nameWidth
    if (latestPointer.x > right - 28) container.scrollLeft += clamp((latestPointer.x - right + 28) / 3, 0, 20)
    else if (latestPointer.x < bounds.left + 28) container.scrollLeft -= clamp((bounds.left + 28 - latestPointer.x) / 3, 0, 20)
    if (latestPointer.y > bounds.bottom - 24) container.scrollTop += 9
    else if (latestPointer.y < bounds.top + 78) container.scrollTop -= 9
    updateDrag(latestPointer.x, latestPointer.y)
  }
  animationFrame = requestAnimationFrame(scrollDuringDrag)
}
function stopDrag() {
  const state = drag.value
  drag.value = null; cancelAnimationFrame(animationFrame)
  if (state?.axis.hasPointerCapture(state.pointerId)) state.axis.releasePointerCapture(state.pointerId)
  if (state) emit('dragging', false)
}
async function finishDrag(event: PointerEvent) {
  if (drag.value?.pointerId !== event.pointerId) return
  latestPointer = { x: event.clientX, y: event.clientY }; updateDrag(event.clientX, event.clientY)
  const state = drag.value!, error = dragError.value
  stopDrag(); suppressClickUntil = performance.now() + 100
  if (!state.moved) {
    if (state.source) openEditor({ source: state.source, segment: state.original })
    else openNew(state.employeeId, state.original.startMinute)
    return
  }
  if (error) { interactionError.value = `${props.content.employees.find(employee => employee.id === state.employeeId)?.name}：${error}，本次拖动未保存。`; return }
  if (state.source && state.source.employeeId === state.employeeId && state.segment.startMinute === state.original.startMinute && state.segment.endMinute === state.original.endMinute) return
  const content = replaceTimelineSegment(props.content, state.source, state.employeeId, props.date, state.segment)
  pending.value = { source: state.source, employeeId: state.employeeId, segment: state.segment }
  const result = await requestSave(content)
  pending.value = null
  if (result) interactionError.value = result
}
function cancelPointer(event: PointerEvent) { if (drag.value?.pointerId === event.pointerId) stopDrag() }
function keyCancel(event: KeyboardEvent) { if (event.key === 'Escape' && drag.value) { event.preventDefault(); stopDrag() } }
function requestSave(content: ScheduleContent): Promise<string> { return new Promise(resolve => emit('save', content, resolve)) }

function openCopy(employeeId: string) {
  if (props.busy || drag.value || pending.value) return
  const cell = props.content.cells.find(cell => cell.employeeId === employeeId && cell.date === props.date)
  if (!cell || cell.rest || !cellMinutes(cell, props.content.shifts)) return
  copyEmployeeId.value = employeeId; copyDate.value = props.date
  interactionError.value = ''; copyOpen.value = true
}
async function saveCopiedDay(content: ScheduleContent, onResult: (error: string) => void) {
  try { onResult(await requestSave(content)) }
  catch (cause) { onResult(cause instanceof Error ? cause.message : '复制失败，请稍后重试。') }
}

function openNew(employeeId: string, start = 540) {
  if (props.locked || props.busy) return
  const from = Math.min(start, 1380)
  openEditor({ source: null, segment: newSegment(from, from + 60) }, employeeId)
}
function openEditor(item: { source: SegmentSource | null; segment: ScheduleSegment }, employeeId?: string) {
  if (props.locked || props.busy) return
  editorSource.value = item.source ? { ...item.source } : null
  const segment = item.segment
  Object.assign(form, { ...segment, id: item.source?.kind === 'shift' ? crypto.randomUUID() : segment.id,
    employeeId: employeeId || item.source?.employeeId || '', date: item.source?.date || props.date,
    startTime: minuteTime(segment.startMinute), endTime: minuteTime(segment.endMinute), nextDay: segment.endMinute >= 1440 })
  editorError.value = ''; interactionError.value = ''; editorOpen.value = true
}
function keyboardEdit(event: MouseEvent, item: TimelineItem) {
  if (event.detail === 0 && performance.now() > suppressClickUntil) openEditor(item)
}
async function saveEditor() {
  if (props.busy) return
  editorError.value = ''
  const segment: ScheduleSegment = { id: form.id, label: form.label.trim(), startMinute: timeMinute(form.startTime),
    endMinute: timeMinute(form.endTime) + (form.nextDay ? 1440 : 0), breakMinutes: form.breakMinutes, color: form.color, note: form.note.trim() }
  if (!segment.label || !form.startTime || !form.endTime || !Number.isInteger(segment.breakMinutes) || segment.breakMinutes < 0) { editorError.value = '请填写时段名称、有效的上下班时间与休息分钟。'; return }
  if (form.date < props.startDate || form.date > props.endDate || !props.content.employees.some(employee => employee.id === form.employeeId)) { editorError.value = '请选择当前排班表中的员工和日期。'; return }
  const conflict = timelineConflict(props.content, form.employeeId, form.date, segment, editorSource.value)
  if (conflict) { editorError.value = conflict; return }
  const result = await requestSave(replaceTimelineSegment(props.content, editorSource.value, form.employeeId, form.date, segment))
  if (result) editorError.value = result
  else editorOpen.value = false
}
async function deleteSegment() {
  if (props.busy || !editorSource.value) return
  const result = await requestSave(replaceTimelineSegment(props.content, editorSource.value, form.employeeId, form.date, null))
  if (result) editorError.value = result
  else editorOpen.value = false
}
async function toggleRest(employee: ScheduleEmployee) {
  if (props.busy || props.locked) return
  const { date, content: snapshot } = props
  const cell = snapshot.cells.find(cell => cell.employeeId === employee.id && cell.date === date)
  if (cell && !cell.rest) {
    try {
      await ElMessageBox.confirm(`将“${employee.name}”在 ${props.date} 设为休息，会移除当天的 ${cell.shiftIds.length + (cell.segments || []).length} 个工作时段。`, '设为休息', { confirmButtonText: '设为休息', cancelButtonText: '取消', type: 'warning' })
    } catch { return }
  }
  // 若确认期间切换日期或刷新排班，只读旧确认结果，不能清除新快照的工作时段。
  if (props.date !== date || props.content !== snapshot || props.busy || props.locked) return
  const content = cloneContent(snapshot)
  content.cells = content.cells.filter(cell => cell.employeeId !== employee.id || cell.date !== date)
  if (!cell?.rest) content.cells.push({ employeeId: employee.id, date, rest: true, shiftIds: [], segments: [], note: '' })
  const result = await requestSave(content)
  if (result) interactionError.value = result
}
watch(() => props.date, () => { stopDrag(); pending.value = null; editorOpen.value = false; copyOpen.value = false; interactionError.value = '' })
watch(() => [props.date, props.content] as const, () => {
  if (props.content.cells.some(cell => cell.date === props.date && ((cell.segments || []).some(segment => segment.endMinute > 1440)
    || cell.shiftIds.some(id => { const shift = props.content.shifts.find(shift => shift.id === id); return shift && shift.endTime < shift.startTime && shift.endTime !== '00:00' })))) showNextDay.value = true
}, { immediate: true })
watch(() => props.busy || props.locked, value => { if (value) stopDrag() })
watch(showNextDay, () => stopDrag())
onMounted(() => {
  timer = setInterval(() => { now.value = new Date() }, 60000)
  window.addEventListener('keydown', keyCancel); window.addEventListener('blur', stopDrag)
})
onBeforeUnmount(() => { stopDrag(); if (timer) clearInterval(timer); window.removeEventListener('keydown', keyCancel); window.removeEventListener('blur', stopDrag) })

// 供用户通过选择日期后更快看到日间时段，保留零点及所有时间的横向滚动入口。
onMounted(async () => { await nextTick(); if (scroller.value) scroller.value.scrollLeft = 220 })
</script>

<template>
  <div class="timeline-workspace">
    <div class="timeline-tools">
      <div class="timeline-guide"><span class="drag-icon" aria-hidden="true">↔</span><span>{{ locked ? '已发布，可复制到其他排班表' : '拖动空白添加时段 · 拖动色块移动 · 拖动两端调整' }}</span></div>
      <div class="timeline-options">
        <div v-if="!locked" class="paint-colors" role="group" aria-label="新时段颜色"><button v-for="option in timelineColors" :key="option.value" :aria-label="`使用${option.label}`" :aria-pressed="color === option.value" :style="{ '--paint-color': option.hex }" :class="{ selected: color === option.value }" :disabled="busy" @click="color = option.value"><span aria-hidden="true">{{ color === option.value ? '✓' : '' }}</span></button></div>
        <span class="snap-label">15 分钟对齐</span>
        <label class="nextday-toggle"><input v-model="showNextDay" type="checkbox" :disabled="!!drag" />显示次日</label>
      </div>
    </div>
    <ElAlert v-if="interactionError" :title="interactionError" type="error" show-icon closable class="timeline-error" @close="interactionError = ''" />
    <div ref="scroller" class="timeline-scroll" tabindex="0" aria-label="员工排班时间轴" :class="{ 'is-dragging': !!drag }">
      <div class="timeline-grid" :style="{ '--axis-width': `${axisHours * 52}px`, '--hour-count': axisHours }">
        <div class="timeline-header">
          <div class="time-ruler"><div v-if="showNextDay" class="nextday-zone"></div><span v-for="tick in ticks" :key="tick" class="time-tick" :class="{ 'first-tick': tick === 0, 'last-tick': tick === axisMinutes, 'midnight-tick': tick === 1440 && showNextDay }" :style="{ left: `${tick / axisMinutes * 100}%` }"><small v-if="tick === 1440 && showNextDay" class="nextday-tick-label">次日</small>{{ tick === axisMinutes ? '24:00' : minuteTime(tick) }}</span><div v-if="currentMinute >= 0" class="now-line ruler-now" :style="{ left: `${currentMinute / axisMinutes * 100}%` }"><span>现在</span></div></div>
          <div class="timeline-name name-header"><strong>员工</strong><span>{{ employees.length }} 位 · 姓名固定在右侧</span></div>
        </div>
        <div v-for="row in rows" :key="row.employee.id" class="timeline-row" :data-timeline-employee="row.employee.id">
          <div class="timeline-track" :class="{ 'is-rest': row.cell?.rest, readonly: locked, 'drop-row': preview?.employeeId === row.employee.id }" :aria-label="`${row.employee.name}的时间轴`" @pointerdown="beginCreate($event, row.employee.id)" @pointermove="pointerMove" @pointerup="finishDrag" @pointercancel="cancelPointer" @lostpointercapture="cancelPointer">
            <div v-if="showNextDay" class="nextday-zone"></div>
            <span v-if="row.cell?.rest && preview?.employeeId !== row.employee.id" class="track-empty rest-indicator">休息</span>
            <span v-else-if="!row.items.length && preview?.employeeId !== row.employee.id" class="track-empty">{{ locked ? '未安排' : '拖动添加工作时段' }}</span>
            <template v-for="item in row.items" :key="item.key">
              <div v-if="item.adjacent" class="timeline-segment adjacent-segment" :class="`segment-${item.segment.color}`" :style="itemStyle(item.start, item.end)" :title="`${item.source.date < date ? '前日跨夜' : '次日已有安排'} · ${itemTitle(item)}，切换到对应日期可编辑`"><span>{{ item.source.date < date ? '前日跨夜' : '次日安排' }} · {{ item.segment.label }}</span></div>
              <div v-else class="timeline-segment" :class="[`segment-${item.segment.color}`, { 'source-segment': isSource(item), 'short-segment': item.end - item.start < 30 }]" :style="itemStyle(item.start, item.end)" :data-segment-id="item.source.id">
                <button class="segment-body" :aria-label="`编辑时段 ${row.employee.name} ${minuteLabel(item.segment.startMinute)}–${minuteLabel(item.segment.endMinute)}`" :title="`${itemTitle(item)}${locked ? '' : '；拖动移动，点击编辑'}`" :disabled="locked || busy" @pointerdown.stop="beginExisting($event, item, 'move')" @click="keyboardEdit($event, item)"><strong>{{ item.segment.label }}</strong><span>{{ minuteTime(item.segment.startMinute) }}–{{ minuteTime(item.segment.endMinute) }}{{ item.segment.endMinute >= 1440 ? ' ⁺¹' : '' }}</span></button>
                <button v-if="!locked" class="resize-handle handle-start" :aria-label="`调整开始时间 ${row.employee.name} ${minuteTime(item.segment.startMinute)}`" :disabled="busy" @pointerdown.stop="beginExisting($event, item, 'start')" @click="keyboardEdit($event, item)"><span></span></button>
                <button v-if="!locked" class="resize-handle handle-end" :aria-label="`调整结束时间 ${row.employee.name} ${minuteTime(item.segment.endMinute)}`" :disabled="busy" @pointerdown.stop="beginExisting($event, item, 'end')" @click="keyboardEdit($event, item)"><span></span></button>
              </div>
            </template>
            <div v-if="preview?.employeeId === row.employee.id" class="timeline-segment preview-segment" :class="[`segment-${preview.segment.color}`, { 'invalid-preview': !!dragError, 'pending-preview': !!pending }]" :style="itemStyle(preview.segment.startMinute, preview.segment.endMinute)"><strong>{{ minuteLabel(preview.segment.startMinute) }} — {{ minuteLabel(preview.segment.endMinute) }}</strong><span>{{ hours(preview.segment.endMinute - preview.segment.startMinute - preview.segment.breakMinutes) }} 小时{{ dragError ? ' · 时间冲突' : pending ? ' · 正在保存' : '' }}</span></div>
            <div v-if="currentMinute >= 0" class="now-line" :style="{ left: `${currentMinute / axisMinutes * 100}%` }"></div>
          </div>
          <div class="timeline-name"><div class="name-top"><strong>{{ row.employee.name }}</strong><span class="person-hours">{{ hours(row.minutes) }}<small> h</small></span></div><div class="name-bottom"><span :title="`${row.employee.position} ${row.employee.number}`">{{ row.employee.position || '员工' }}{{ row.employee.number ? ` · ${row.employee.number}` : '' }}</span><div class="person-actions"><button class="copy-day-button" :aria-label="`复制当天排班 ${row.employee.name}`" :title="row.minutes ? '复制当天全部工作时段' : '当天没有工作时段可复制'" :disabled="busy || !!drag || !!pending || !row.minutes" @click="openCopy(row.employee.id)"><svg viewBox="0 0 20 20" width="13" height="13" fill="none" stroke="currentColor" stroke-width="1.5" aria-hidden="true"><rect x="7" y="7" width="9" height="10" rx="2" /><path d="M11 7V5a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h2" /></svg></button><button v-if="!locked" :aria-label="`${row.cell?.rest ? '取消休息' : '设为休息'} ${row.employee.name}`" :class="{ 'rest-active': row.cell?.rest }" :disabled="busy || !!drag" @click="toggleRest(row.employee)">休</button><button v-if="!locked" :aria-label="`为${row.employee.name}添加时段`" :disabled="busy || !!drag" @click="openNew(row.employee.id)">＋</button></div></div></div>
        </div>
      </div>
    </div>
    <div class="timeline-status" :class="{ invalid: !!dragError }" role="status" aria-live="polite"><span v-if="drag">{{ dragDescription }}</span><span v-else-if="pending">正在保存 {{ minuteLabel(pending.segment.startMinute) }} — {{ minuteLabel(pending.segment.endMinute) }}…</span><span v-else>{{ scheduledPeople }} 人已排班 · 当日 {{ hours(dayMinutes) }} 小时<span class="status-separator">/</span>{{ locked ? '已锁定编辑' : '点击时段可精确修改时间、休息和备注' }}</span><span v-if="drag" class="escape-hint">Esc 取消</span></div>

    <ScheduleCopyDayDialog v-model="copyOpen" :content="content" :record="record" :source-employee-id="copyEmployeeId" :source-date="copyDate" :busy="busy" @save="saveCopiedDay" @save-target="(request, onResult) => emit('save-target', request, onResult)" @copied="(detail, date) => emit('copied', detail, date)" />

    <ElDialog v-model="editorOpen" :title="editorSource ? '编辑工作时段' : '添加工作时段'" width="500px" class="timeline-editor-dialog responsive-dialog" :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy">
      <form class="timeline-editor" @submit.prevent="saveEditor"><ElAlert v-if="editorError" :title="editorError" type="error" show-icon :closable="false" /><fieldset :disabled="busy"><div class="editor-columns"><label>员工<select v-model="form.employeeId" aria-label="时段员工" required><option v-for="employee in content.employees" :key="employee.id" :value="employee.id">{{ employee.name }}{{ employee.number ? ` · ${employee.number}` : '' }}</option></select></label><CalendarDatePicker v-model="form.date" label="归属日期" selection="date" :min="startDate" :max="endDate" :disabled="busy" manual /></div><label>时段名称<input v-model="form.label" aria-label="时段名称" maxlength="24" required placeholder="如：开店、午高峰、晚班" /></label><div class="editor-columns"><label>开始时间<input v-model="form.startTime" type="time" aria-label="时段开始时间" required /></label><label>结束时间<input v-model="form.endTime" type="time" aria-label="时段结束时间" required /></label></div><label class="nextday-field"><input v-model="form.nextDay" type="checkbox" />次日下班</label><label>休息 / 分钟<input v-model.number="form.breakMinutes" type="number" aria-label="时段休息分钟" min="0" max="1438" required /></label><label>备注<input v-model="form.note" aria-label="时段备注" maxlength="120" placeholder="选填，如：负责开店准备" /></label><div class="editor-colors" role="group" aria-label="时段颜色"><label v-for="option in timelineColors" :key="option.value" :style="{ '--paint-color': option.hex }" :class="{ selected: form.color === option.value }"><input v-model="form.color" type="radio" :value="option.value" name="segment-color" :aria-label="option.label" /><span aria-hidden="true">{{ form.color === option.value ? '✓' : '' }}</span></label></div></fieldset><div class="editor-footer"><ElButton v-if="editorSource" type="danger" text :disabled="busy" class="delete-segment" @click="deleteSegment">删除时段</ElButton><ElButton :disabled="busy" @click="editorOpen = false">取消</ElButton><ElButton type="primary" native-type="submit" :loading="busy">保存时段</ElButton></div></form>
    </ElDialog>
  </div>
</template>

<style scoped>
.timeline-tools { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 15px; padding: 4px 24px 20px; }
.timeline-guide { display: flex; align-items: center; gap: 8px; color: #7b8b76; font-size: 12px; line-height: 1.8; }
.drag-icon { display: grid; place-items: center; width: 25px; height: 25px; border: 1px solid #e0e9db; border-radius: 6px; color: #70945d; font-size: 18px; }
.timeline-options { display: flex; align-items: center; gap: 17px; flex-wrap: wrap; }
.paint-colors { display: flex; gap: 7px; }
.paint-colors button, .editor-colors label { display: grid; place-items: center; position: relative; width: 19px; height: 19px; padding: 0; border: 0; border-radius: 50%; background: var(--paint-color); color: #fff; cursor: pointer; font-size: 11px; }
.paint-colors .selected, .editor-colors .selected { outline: 1px solid var(--paint-color); outline-offset: 3px; }
.snap-label { color: #95a08d; font-size: 11px; }
.nextday-toggle { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: #7a8b70; cursor: pointer; }
.nextday-toggle input, .timeline-editor input[type=checkbox], .timeline-editor input[type=radio] { accent-color: #25675a; width: 14px; height: 14px; }
.timeline-error { margin: 0 20px 16px; width: auto; }
.timeline-scroll { max-height: min(66vh, 760px); min-height: 160px; overflow: auto; position: relative; border-top: 1px solid #e6ecdf; border-bottom: 1px solid #e6ecdf; overscroll-behavior: contain; scrollbar-width: thin; scrollbar-color: #c1d0b8 #f6f8f2; }
.timeline-grid { --people-width: 176px; min-width: calc(var(--axis-width) + var(--people-width)); user-select: none; }
.timeline-header, .timeline-row { display: grid; grid-template-columns: minmax(0, 1fr) var(--people-width); }
.timeline-header { position: sticky; top: 0; z-index: 9; background: #f7f9f4; }
.time-ruler { position: relative; height: 56px; color: #89987f; background: #f7f9f4; border-bottom: 1px solid #e3e9dc; }
.time-tick { position: absolute; bottom: 0; height: 100%; padding-top: 21px; transform: translateX(-50%); white-space: nowrap; font-size: 11px; font-variant-numeric: tabular-nums; }
.time-tick::after { content: ''; width: 1px; height: 9px; background: #d9e2d0; position: absolute; bottom: 0; left: 50%; }
.first-tick { transform: none; padding-left: 4px; }.first-tick::after { left: 0; }.last-tick { transform: translateX(-100%); padding-right: 2px; }.last-tick::after { left: auto; right: 0; }
.nextday-tick-label { position: absolute; top: 4px; left: 50%; transform: translateX(-50%); font-size: 9px; font-weight: 400; color: #9b87ac; }
.pending-preview { opacity: .8; border-style: solid; }
.person-actions .copy-day-button { display: inline-grid; place-items: center; }
.person-actions button:disabled { opacity: .4; cursor: default; }
.timeline-track { isolation: isolate; }
.short-segment .resize-handle { width: 3px; }
.short-segment .segment-body { padding-inline: 1px; }
.midnight-tick { color: #8e7fa1; font-weight: 500; }
.timeline-name { position: sticky; right: 0; z-index: 4; min-width: 0; background: #fff; border-left: 1px solid #dfe7d7; border-bottom: 1px solid #e9eee3; padding: 16px; box-shadow: -5px 0 9px -9px #6b7a5e; }
.name-header { display: flex; flex-direction: column; justify-content: center; gap: 6px; background: #f5f8f0; padding-block: 10px; }
.name-header strong { font-size: 12px; font-weight: 500; color: #5d7651; }.name-header span { color: #9aa68f; font-size: 10px; }
.name-top { display: flex; align-items: center; justify-content: space-between; gap: 6px; }.name-top > strong { font-weight: 500; font-size: 14px; color: #49673e; overflow-wrap: anywhere; }
.person-hours { color: #7c9470; font-size: 15px; white-space: nowrap; font-variant-numeric: tabular-nums; }.person-hours small { color: #9daa90; font-size: 10px; }
.name-bottom { display: flex; justify-content: space-between; align-items: center; gap: 5px; margin-top: 9px; min-height: 22px; }.name-bottom > span { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 10px; color: #9aa58e; }
.person-actions { display: flex; gap: 3px; flex-shrink: 0; }.person-actions button { height: 22px; width: 23px; border: 1px solid #e6ecdf; background: #fff; border-radius: 5px; color: #98a68b; font-size: 10px; cursor: pointer; }.person-actions button:last-child { font-size: 14px; }.person-actions button:hover { color: #507840; background: #f2f7ec; }.person-actions .rest-active { background: #f1f5eb; color: #6f8b5d; }
.timeline-track { position: relative; min-height: 94px; background-color: #fff; background-image: repeating-linear-gradient(to right, transparent 0, transparent calc(100% / var(--hour-count) - 1px), #eaf0e5 calc(100% / var(--hour-count) - 1px), #eaf0e5 calc(100% / var(--hour-count))), repeating-linear-gradient(to right, transparent 0, transparent calc(100% / var(--hour-count) / 4 - 1px), #f5f7f1 calc(100% / var(--hour-count) / 4 - 1px), #f5f7f1 calc(100% / var(--hour-count) / 4)); border-bottom: 1px solid #e9eee3; cursor: crosshair; touch-action: none; }
.timeline-track.readonly { cursor: default; }.timeline-track.is-rest { background-color: #fafbf8; }.timeline-track.drop-row { background-color: #f8fbf4; }
.track-empty { position: sticky; left: 30px; display: inline-block; margin: 37px 30px 0; color: #c2cbb9; font-size: 11px; pointer-events: none; }.rest-indicator { color: #aab69f; }
.nextday-zone { position: absolute; inset: 0 0 0 50%; background: #f4f1f833; pointer-events: none; border-left: 1px dashed #c9bad9; }
.timeline-segment { position: absolute; top: 18px; height: 58px; min-width: 4px; border: 1px solid var(--segment-border); border-left: 3px solid var(--segment-color); border-radius: 7px; background: var(--segment-bg); color: var(--segment-color); z-index: 2; box-shadow: 0 2px 3px #46643b08; }
.segment-green { --segment-color: #39866b; --segment-bg: #e6f2eb; --segment-border: #cce3d5; }.segment-blue { --segment-color: #4c83bd; --segment-bg: #eaf2fc; --segment-border: #d0e0f3; }.segment-amber { --segment-color: #b1802f; --segment-bg: #faf2df; --segment-border: #ebd9b6; }.segment-purple { --segment-color: #8e6abc; --segment-bg: #f0eaf8; --segment-border: #dfd2ef; }.segment-rose { --segment-color: #ba6a86; --segment-bg: #faeaf1; --segment-border: #edceda; }.segment-slate { --segment-color: #738394; --segment-bg: #edf1f5; --segment-border: #dbe3eb; }
.segment-body { width: 100%; height: 100%; display: flex; flex-direction: column; align-items: flex-start; justify-content: center; gap: 7px; background: transparent; color: inherit; border: 0; padding: 8px 12px; overflow: hidden; text-align: left; cursor: grab; touch-action: none; font: inherit; }.segment-body:disabled { cursor: default; opacity: 1; }.segment-body strong { white-space: nowrap; font-size: 12px; font-weight: 500; }.segment-body span { white-space: nowrap; font-size: 11px; font-variant-numeric: tabular-nums; }
.resize-handle { position: absolute; top: 0; bottom: 0; width: 9px; padding: 0; display: grid; place-items: center; border: 0; background: transparent; color: var(--segment-color); cursor: ew-resize; touch-action: none; }.handle-start { left: -2px; }.handle-end { right: -1px; }.resize-handle span { width: 2px; height: 18px; border-radius: 2px; background: currentColor; opacity: .35; }.timeline-segment:hover .resize-handle span { opacity: .8; }
.timeline-segment.source-segment { opacity: .2; pointer-events: none; }.preview-segment { display: flex; flex-direction: column; justify-content: center; gap: 7px; padding: 8px 12px; border-style: dashed; border-color: var(--segment-color); box-shadow: 0 4px 12px #355a3c20; pointer-events: none; z-index: 6; overflow: hidden; }.preview-segment strong { font-size: 12px; font-weight: 500; white-space: nowrap; }.preview-segment span { font-size: 11px; white-space: nowrap; }.invalid-preview { --segment-color: #b45d58; --segment-bg: #fceeea; --segment-border: #d99e98; }
.adjacent-segment { top: 24px; height: 46px; opacity: .55; display: flex; align-items: center; padding: 0 10px; background-image: repeating-linear-gradient(135deg, #fff4, #fff4 4px, transparent 4px, transparent 9px); border-style: dashed; font-size: 10px; overflow: hidden; cursor: help; }.adjacent-segment span { white-space: nowrap; }
.now-line { position: absolute; inset-block: 0; width: 1px; background: #cd8580; pointer-events: none; z-index: 3; }.ruler-now { z-index: 5; background: #cd8580; }.ruler-now span { position: absolute; top: 1px; left: 0; transform: translateX(-50%); padding: 2px 5px; background: #cd8580; border-radius: 3px; font-size: 9px; color: #fff; white-space: nowrap; }
.timeline-status { min-height: 44px; padding: 13px 24px; display: flex; align-items: center; justify-content: space-between; gap: 12px; color: #8c9b7f; font-size: 11px; line-height: 1.8; background: #fcfdfa; border-bottom: 1px solid #edf1e7; }.status-separator { margin: 0 10px; color: #c7d0bd; }.timeline-status.invalid { color: #b1685f; }.escape-hint { flex-shrink: 0; color: #a4af98; font-size: 10px; }
.timeline-editor { display: grid; gap: 20px; }.timeline-editor fieldset { display: grid; gap: 19px; border: 0; padding: 0; margin: 0; min-width: 0; }.timeline-editor label:not(.nextday-field, .editor-colors label) { display: grid; gap: 8px; font-size: 12px; color: #607452; }.timeline-editor input:not([type=checkbox], [type=radio]), .timeline-editor select { width: 100%; min-width: 0; height: 41px; padding: 0 10px; border: 1px solid #dce4d5; border-radius: 7px; background: #fff; color: #3b5c32; font: inherit; font-size: 13px; }.editor-columns { display: grid; grid-template-columns: 1fr 1fr; gap: 15px; }.nextday-field { display: inline-flex; align-items: center; gap: 6px; margin-top: -9px; color: #8b9b7c; font-size: 12px; }.editor-colors { display: flex; gap: 12px; padding: 2px; }.editor-colors label { width: 23px; height: 23px; }.editor-colors input { position: absolute; inset: 0; opacity: 0; width: 100% !important; height: 100% !important; margin: 0; cursor: pointer; }.editor-colors span { pointer-events: none; }.editor-footer { display: flex; justify-content: flex-end; gap: 3px; }.editor-footer .delete-segment { margin-right: auto; }
button:focus-visible, input:focus-visible, select:focus-visible, .timeline-scroll:focus-visible, .editor-colors label:has(input:focus-visible) { outline: 2px solid #88b4a1; outline-offset: 2px; }
@media (max-width: 760px) {
  .timeline-tools { padding-inline: 14px; gap: 10px; }
  .timeline-guide { font-size: 12px; line-height: 1.6; }
  .timeline-options { width: 100%; flex-wrap: wrap; gap: 6px 12px; }
  .paint-colors { flex-wrap: wrap; }
  .paint-colors button { width: 32px; height: 32px; }
  .nextday-toggle { min-height: 44px; font-size: 13px; }
  .nextday-toggle input { width: 18px; height: 18px; }
  .timeline-grid { --people-width: 142px; }
  .timeline-name { padding: 8px 10px; }
  .name-header { padding-block: 9px; }
  .name-header span { font-size: 10px; }
  .name-top > strong, .person-hours { font-size: 13px; }
  .name-bottom { display: grid; gap: 4px; }
  .name-bottom > span { font-size: 11px; }
  .person-actions { justify-content: end; gap: 4px; }
  .person-actions button { width: 36px; height: 36px; }
  .timeline-status { padding-inline: 14px; font-size: 12px; }
  .status-separator { margin-inline: 6px; }
  .timeline-error { margin-inline: 14px; }
  .timeline-scroll { max-height: 64dvh; }
  .timeline-editor fieldset { gap: 12px; }
  .editor-columns { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .timeline-editor input:not([type=checkbox], [type=radio]), .timeline-editor select { min-height: 44px; font-size: 16px; }
  .editor-colors { flex-wrap: wrap; gap: 8px; }
  .editor-colors label { width: 36px; height: 36px; }
  .editor-footer { flex-wrap: wrap; gap: 8px; }
  .editor-footer .el-button { min-height: 44px; }
  .editor-footer .el-button + .el-button { margin-left: 0; }
}
@media (max-width: 360px) {
  .editor-columns { grid-template-columns: minmax(0, 1fr); }
}
</style>
