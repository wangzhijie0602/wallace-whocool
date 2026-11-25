<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog, ElMessage, ElOption, ElSelect } from 'element-plus'
import { useNextPageScroll } from '../composables/useNextPageScroll'
import { scheduleApi } from '../api/schedule'
import { errorMessage } from '../api/errors'
import type { ScheduleContent, ScheduleCopyTargetSave, ScheduleDetail, ScheduleRecord } from '../types/schedule'
import { addDays, cellMinutes, datesInRange, daysBetween, hours, isScheduleRange, scheduleWeekday } from '../utils/schedule'
import CalendarDatePicker from './CalendarDatePicker.vue'
import { minuteLabel, timelineItems } from '../utils/schedule-timeline'
import { copyScheduleDay, dayCopyTargets, type DayCopyMode } from '../utils/schedule-copy'

const props = defineProps<{
  modelValue: boolean; content: ScheduleContent; record: ScheduleRecord; sourceEmployeeId: string; sourceDate: string; busy: boolean
}>()
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  save: [content: ScheduleContent, onResult: (error: string) => void]
  'save-target': [request: ScheduleCopyTargetSave, onResult: (error: string, detail?: ScheduleDetail) => void]
  copied: [detail: ScheduleDetail, date: string]
}>()
const NEW_TARGET = '__new__'
const employeeIds = ref<string[]>([]), dates = ref<string[]>([]), mode = ref<DayCopyMode>('append')
const error = ref(''), submitting = ref(false), targetId = ref(''), targetDetail = ref<ScheduleDetail | null>(null)
const targetLoading = ref(false), targetError = ref(''), listLoading = ref(false), listError = ref('')
const targetListOpen = ref(false), targetListFooter = ref<HTMLElement | null>(null)
const targetPicker = ref<HTMLElement | null>(null)
const schedules = ref<ScheduleRecord[]>([]), listPage = ref(0), listTotal = ref(0), listSize = ref(8), addSource = ref(false), addedEmployeeId = ref('')
const newPlan = reactive({ name: '', startDate: '', endDate: '' })
const saving = computed(() => props.busy || submitting.value)
const employee = computed(() => props.content.employees.find(employee => employee.id === props.sourceEmployeeId))
const source = computed(() => props.content.cells.find(cell => cell.employeeId === props.sourceEmployeeId && cell.date === props.sourceDate))
const periods = computed(() => props.modelValue && source.value && !source.value.rest
  ? timelineItems(props.content, props.sourceDate, props.sourceEmployeeId).filter(item => !item.adjacent) : [])
const isCurrent = computed(() => targetId.value === props.record.id)
const isNew = computed(() => targetId.value === NEW_TARGET)
const targetRecord = computed(() => isCurrent.value ? props.record : targetDetail.value?.record)
const targetName = computed(() => isNew.value ? newPlan.name : targetRecord.value?.name || '')
const startDate = computed(() => isNew.value ? newPlan.startDate : targetRecord.value?.startDate || '')
const endDate = computed(() => isNew.value ? newPlan.endDate : targetRecord.value?.endDate || '')
const rangeValid = computed(() => isScheduleRange(startDate.value, endDate.value))
const baseContent = computed<ScheduleContent | null>(() => {
  if (isCurrent.value) return props.content
  if (isNew.value) return { employees: props.content.employees.map(employee => ({ ...employee })), shifts: props.content.shifts.map(shift => ({ ...shift })), cells: [], note: '' }
  return targetDetail.value?.content || null
})
const matchedEmployee = computed(() => {
  const roster = baseContent.value?.employees || [], source = employee.value
  if (!source) return undefined
  return roster.find(target => target.id === source.id)
    || (source.number.trim() ? roster.find(target => target.number.trim().toLowerCase() === source.number.trim().toLowerCase()) : undefined)
})
const targetContent = computed<ScheduleContent | null>(() => {
  const base = baseContent.value
  if (!base) return null
  return addSource.value && employee.value && !matchedEmployee.value
    ? { ...base, employees: [...base.employees, { ...employee.value, id: addedEmployeeId.value }] } : base
})
const targetEmployees = computed(() => targetContent.value?.employees || [])
const selfTargetId = computed(() => matchedEmployee.value?.id || (addSource.value ? addedEmployeeId.value : ''))
const targetLocked = computed(() => !isNew.value && targetRecord.value?.status === 'PUBLISHED')
const ready = computed(() => !!targetContent.value && !targetLoading.value && !targetError.value && !targetLocked.value && rangeValid.value)
const allDates = computed(() => rangeValid.value ? datesInRange(startDate.value, endDate.value) : [])
const targets = computed(() => dayCopyTargets(props.sourceEmployeeId, props.sourceDate, employeeIds.value, dates.value, isCurrent.value))
const targetKeys = computed(() => new Set(targets.value.map(target => `${target.employeeId}/${target.date}`)))
const existing = computed(() => (targetContent.value?.cells || []).filter(cell => targetKeys.value.has(`${cell.employeeId}/${cell.date}`)))
const restCount = computed(() => existing.value.filter(cell => cell.rest).length)
const skipsSource = computed(() => isCurrent.value && employeeIds.value.includes(props.sourceEmployeeId) && dates.value.includes(props.sourceDate))
const hasMore = computed(() => listPage.value * listSize.value < listTotal.value)
const weekDays = ['日', '一', '二', '三', '四', '五', '六']
let listGeneration = 0, targetGeneration = 0
let listController: AbortController | undefined, targetController: AbortController | undefined
function weekday(date: string) { return '周' + weekDays[scheduleWeekday(date)] }
function chooseDefaultTargets() {
  employeeIds.value = isCurrent.value ? [] : selfTargetId.value ? [selfTargetId.value] : []
  dates.value = rangeValid.value ? [props.sourceDate >= startDate.value && props.sourceDate <= endDate.value ? props.sourceDate : startDate.value] : []
}
async function loadSchedules(reset = false) {
  if (listLoading.value && !reset) return
  if (reset) { listController?.abort(); schedules.value = []; listPage.value = 0; listTotal.value = 0 }
  listController = new AbortController(); const token = ++listGeneration, page = reset ? 1 : listPage.value + 1
  listLoading.value = true; listError.value = ''
  try {
    const { data } = await scheduleApi.list(page, listController.signal)
    if (!props.modelValue || token !== listGeneration) return
    const combined = new Map([...schedules.value, ...data.items].map(record => [record.id, record]))
    schedules.value = [...combined.values()]; listPage.value = data.page; listTotal.value = data.total; listSize.value = data.size
  } catch (cause) { if (props.modelValue && token === listGeneration) listError.value = errorMessage(cause) }
  finally { if (token === listGeneration) listLoading.value = false }
}
async function selectTarget(id: string) {
  targetController?.abort(); const token = ++targetGeneration
  targetId.value = id; targetDetail.value = null; targetError.value = ''; error.value = ''
  targetLoading.value = false; employeeIds.value = []; dates.value = []; addSource.value = false; addedEmployeeId.value = crypto.randomUUID()
  if (id === props.record.id || id === NEW_TARGET) { chooseDefaultTargets(); return }
  targetController = new AbortController(); targetLoading.value = true
  try {
    const { data } = await scheduleApi.get(id, targetController.signal)
    if (!props.modelValue || token !== targetGeneration || targetId.value !== id) return
    targetDetail.value = data; chooseDefaultTargets()
  } catch (cause) { if (props.modelValue && token === targetGeneration) targetError.value = errorMessage(cause) }
  finally { if (token === targetGeneration) targetLoading.value = false }
}
const targetListScroll = computed(() => {
  if (!targetListOpen.value) return null
  return targetListFooter.value?.closest('.el-select-dropdown')?.querySelector<HTMLElement>('.el-select-dropdown__wrap') ?? null
})
useNextPageScroll(() => targetListScroll.value, () => {
  if (props.modelValue && hasMore.value && !saving.value && !listError.value) void loadSchedules()
}, () => targetPicker.value?.querySelector<HTMLElement>('[role="combobox"]') ?? null)
function cancelReads() { listGeneration++; targetGeneration++; listController?.abort(); targetController?.abort(); listLoading.value = false; targetLoading.value = false }
watch(() => props.modelValue, open => {
  if (!open) { cancelReads(); return }
  newPlan.startDate = addDays(props.record.endDate, 1)
  newPlan.endDate = addDays(newPlan.startDate, daysBetween(props.record.startDate, props.record.endDate))
  newPlan.name = `${props.record.name.slice(0, 100)} · 下一周期`
  mode.value = 'append'; error.value = ''; submitting.value = false
  void selectTarget(props.record.status === 'PUBLISHED' ? NEW_TARGET : props.record.id)
  void loadSchedules(true)
})
watch([() => newPlan.startDate, () => newPlan.endDate], () => {
  if (!isNew.value) return
  dates.value = rangeValid.value ? dates.value.filter(date => date >= startDate.value && date <= endDate.value) : []
  if (!dates.value.length && rangeValid.value) dates.value = [startDate.value]
})
watch(addSource, value => {
  if (value && !matchedEmployee.value) employeeIds.value = [...new Set([...employeeIds.value, addedEmployeeId.value])]
  else employeeIds.value = employeeIds.value.filter(id => id !== addedEmployeeId.value)
})
onBeforeUnmount(cancelReads)
async function save() {
  if (saving.value || !ready.value || !targetContent.value) return
  error.value = ''
  try {
    const result = copyScheduleDay(targetContent.value, { sourceEmployeeId: props.sourceEmployeeId, sourceDate: props.sourceDate,
      employeeIds: employeeIds.value, dates: dates.value, mode: mode.value, startDate: startDate.value, endDate: endDate.value }, isCurrent.value ? undefined : props.content)
    if (isNew.value && (!newPlan.name.trim() || newPlan.name.trim().length > 120)) { error.value = '请输入 1–120 个字符的目标排班名称。'; return }
    submitting.value = true
    let saved: ScheduleDetail | undefined
    let message: string
    if (isCurrent.value) {
      message = await new Promise<string>(resolve => emit('save', result.content, resolve))
    } else {
      const request: ScheduleCopyTargetSave = isNew.value
        ? { kind: 'new', name: newPlan.name.trim(), startDate: startDate.value, endDate: endDate.value, content: result.content }
        : { kind: 'existing', record: targetRecord.value!, content: result.content }
      const response = await new Promise<{ error: string; detail?: ScheduleDetail }>(resolve => emit('save-target', request, (error, detail) => resolve({ error, detail })))
      message = response.error; saved = response.detail
      if (!message && !saved) message = '未获取到目标排班，请刷新后检查复制结果。'
    }
    if (message) { error.value = message; return }
    const name = targetName.value, firstDate = [...dates.value].sort()[0]!
    emit('update:modelValue', false)
    ElMessage.success(`已将 ${result.periodCount} 个时段复制到“${name}”的 ${result.targetCount} 处安排`)
    if (saved) emit('copied', saved, firstDate)
  } catch (cause) { error.value = cause instanceof Error ? cause.message : '复制失败，请稍后重试。' }
  finally { submitting.value = false }
}
</script>

<template>
  <ElDialog :model-value="modelValue" title="复制当天排班" width="680px" top="5vh" :style="{ maxWidth: 'calc(100vw - 32px)' }" class="schedule-copy-dialog responsive-dialog" :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving" @update:model-value="emit('update:modelValue', $event)">
    <form class="copy-day-form" @submit.prevent="save">
      <div class="copy-scroll-body">
        <section class="copy-source" aria-label="来源排班">
          <div class="source-heading"><div><span class="source-label">复制来源</span><strong>{{ employee?.name }}<small>{{ sourceDate }} {{ weekday(sourceDate) }}</small></strong></div><span class="source-total">{{ periods.length }} 段 · {{ source ? hours(cellMinutes(source, content.shifts)) : 0 }} 小时</span></div>
          <div class="source-periods"><div v-for="item in periods" :key="item.key" class="source-period" :class="`copy-color-${item.segment.color}`"><strong>{{ item.segment.label }}</strong><span>{{ minuteLabel(item.segment.startMinute) }} — {{ minuteLabel(item.segment.endMinute) }}</span><small v-if="item.segment.breakMinutes">休息 {{ item.segment.breakMinutes }} 分钟</small><small v-if="item.segment.note" class="period-note">{{ item.segment.note }}</small></div></div>
          <p v-if="source?.note" class="source-note">当天备注：{{ source.note }}</p>
        </section>
        <ElAlert v-if="error" :title="error" type="error" show-icon :closable="false" />
        <section class="target-picker">
          <div ref="targetPicker" class="target-label">
            <span>目标排班表</span>
            <ElSelect :model-value="targetId" aria-label="目标排班表" :disabled="saving" fit-input-width
              @change="selectTarget" @visible-change="targetListOpen = $event">
              <ElOption :value="record.id" :disabled="record.status === 'PUBLISHED'"
                :label="`当前：${record.name}（${record.startDate} — ${record.endDate}）${record.status === 'PUBLISHED' ? ' · 已发布' : ''}`" />
              <ElOption v-for="item in schedules.filter(item => item.id !== record.id)" :key="item.id" :value="item.id"
                :disabled="item.status === 'PUBLISHED'" :label="`${item.name}（${item.startDate} — ${item.endDate}）${item.status === 'PUBLISHED' ? ' · 已发布' : ''}`" />
              <ElOption :value="NEW_TARGET" label="＋ 新建下个周期" />
              <template #footer>
                <div ref="targetListFooter" class="target-list-actions" role="status">
                  <span v-if="listLoading">正在获取第 {{ listPage + 1 }} 页排班…</span>
                  <ElButton v-else-if="listError" text :disabled="saving" @click="loadSchedules(!listPage)">重试加载</ElButton>
                  <span v-else-if="hasMore">向下滚动加载下一页</span>
                  <span v-else>已到底部</span>
                </div>
              </template>
            </ElSelect>
          </div>
          <p v-if="listError" class="target-hint">{{ listError }} 仍可复制到当前排班或新建周期。</p>
          <fieldset v-if="isNew" :disabled="saving" class="new-target-fields"><label>目标排班名称<input v-model="newPlan.name" aria-label="目标排班名称" maxlength="120" required /></label><div class="new-target-dates"><CalendarDatePicker v-model="newPlan.startDate" label="目标周期开始日期" selection="date" min="0001-01-01" max="9998-12-31" :disabled="saving" manual /><CalendarDatePicker v-model="newPlan.endDate" label="目标周期结束日期" selection="date" :min="newPlan.startDate" max="9998-12-31" :disabled="saving" manual /></div><p class="target-hint">沿用来源员工名单，创建独立草稿；只复制所选日期的时段。周期最多 93 天。</p></fieldset>
          <p v-else-if="targetRecord" class="target-hint">{{ isCurrent ? '当前排班周期' : '目标排班周期' }}：{{ startDate }} — {{ endDate }}</p>
        </section>
        <p v-if="targetLoading" role="status" class="target-hint">正在读取目标员工和排班…</p>
        <ElAlert v-if="targetError" :title="targetError" type="error" :closable="false" show-icon><ElButton text :disabled="saving" @click="selectTarget(targetId)">重新加载目标排班</ElButton></ElAlert>
        <ElAlert v-if="targetLocked" title="目标排班已发布，请选择草稿或新建周期；也可先在目标表撤回为草稿。" type="warning" show-icon :closable="false" />
        <p v-if="!isCurrent && matchedEmployee && !targetLoading" class="match-hint">已找到对应员工：{{ matchedEmployee.name }}{{ matchedEmployee.number ? ` · ${matchedEmployee.number}` : '' }}，可以重新选择目标员工。</p>
        <template v-if="!isCurrent && baseContent && !matchedEmployee && !targetLoading">
          <p class="target-hint">未找到可确认的对应员工，请手动选择目标员工，或把来源员工加入目标排班。</p>
          <label class="add-source-option"><input v-model="addSource" type="checkbox" aria-label="把来源员工加入目标排班表" :disabled="saving || targetLocked || baseContent.employees.length >= 200" />把 {{ employee?.name }} 加入目标排班表{{ baseContent.employees.length >= 200 ? '（已达 200 位员工上限）' : '' }}</label>
        </template>
        <fieldset :disabled="saving || !ready">
          <div class="selection-heading"><span>目标员工 <small>已选 {{ employeeIds.length }} 位</small></span><div class="selection-actions"><button type="button" :disabled="!selfTargetId" @click="employeeIds = [selfTargetId]">仅本人</button><button type="button" @click="employeeIds = targetEmployees.filter(employee => employee.id !== selfTargetId).map(employee => employee.id)">其他员工</button><button type="button" @click="employeeIds = employeeIds.length === targetEmployees.length ? [] : targetEmployees.map(employee => employee.id)">{{ employeeIds.length === targetEmployees.length ? '取消全选员工' : '全选员工' }}</button></div></div>
          <div class="employee-choices"><label v-for="target in targetEmployees" :key="target.id" class="copy-choice"><input v-model="employeeIds" type="checkbox" :value="target.id" :aria-label="`目标员工 ${target.name}${target.number ? ` ${target.number}` : ''}`" /><span>{{ target.name }}<small>{{ target.number ? ` · ${target.number}` : '' }}{{ isCurrent && target.id === sourceEmployeeId ? '（来源）' : '' }}</small></span></label></div>
          <div class="selection-heading"><span>目标日期 <small>已选 {{ dates.length }} 天</small></span><div class="selection-actions"><button v-if="sourceDate >= startDate && sourceDate <= endDate" type="button" @click="dates = [sourceDate]">来源当天</button><button type="button" @click="dates = dates.length === allDates.length ? [] : [...allDates]">{{ dates.length === allDates.length ? '取消全选日期' : '全选日期' }}</button></div></div>
          <CalendarDatePicker v-model="dates" label="目标日期" selection="dates" :min="startDate" :max="endDate" :disabled="!rangeValid || saving" hide-label />
          <div class="copy-modes" role="group" aria-label="复制方式"><label :class="{ selected: mode === 'append' }"><input v-model="mode" type="radio" name="day-copy-mode" value="append" aria-label="追加时段" /><span><strong>追加时段</strong><small>保留已有时段，重叠时阻止复制</small></span></label><label :class="{ selected: mode === 'replace' }"><input v-model="mode" type="radio" name="day-copy-mode" value="replace" aria-label="替换当天排班" /><span><strong>替换当天排班</strong><small>用来源全部时段替换目标安排</small></span></label></div>
          <div class="copy-summary" aria-live="polite"><p v-if="targets.length">将把 <strong>{{ periods.length }} 个时段</strong>复制到“{{ targetName }}”的 <strong>{{ targets.length }} 处</strong>员工日期安排。</p><p v-else>选择目标员工和日期，一次复制当天全部工作时段。</p><small v-if="skipsSource">来源本人当天已自动跳过，源排班保持不变。</small><small v-else>时段名称、时间、休息、颜色和备注一起复制，后续可独立修改。</small><p v-if="existing.length" class="existing-notice" :class="{ replacing: mode === 'replace' }">{{ mode === 'replace' ? `将替换 ${existing.length} 处已有安排。` : `将保留 ${existing.length} 处已有安排并追加时段。` }}{{ mode === 'append' && restCount ? `其中 ${restCount} 处休息将改为工作。` : '' }}</p></div>
        </fieldset>
      </div>
      <div class="copy-footer"><ElButton :disabled="saving" @click="emit('update:modelValue', false)">取消</ElButton><ElButton native-type="submit" type="primary" :loading="saving" :disabled="!ready || !targets.length || !periods.length">复制并保存</ElButton></div>
    </form>
  </ElDialog>
</template>

<style scoped>
.copy-day-form { display: flex; flex-direction: column; max-height: calc(90dvh - 88px); }
.copy-scroll-body { display: grid; gap: 20px; min-height: 0; overflow-y: auto; padding: 2px; scrollbar-width: thin; }
.copy-day-form .copy-footer { flex-shrink: 0; padding-top: 14px; margin-top: 14px; border-top: 1px solid #edf1e7; }
.target-picker { display: grid; gap: 10px; }
.target-label, .new-target-fields label { display: grid; gap: 8px; color: #617653; font-size: 12px; }
.target-label :deep(.el-select__wrapper) { min-height: 39px; }
.new-target-fields input { width: 100%; min-width: 0; height: 39px; border: 1px solid #dde5d6; border-radius: 7px; padding: 0 10px; background: #fff; color: #536e46; font: inherit; font-size: 12px; }
.target-list-actions { text-align: center; color: #617469; font-size: 13px; }
.target-hint { margin: 0; color: #9ba68f; font-size: 11px; line-height: 1.8; }.match-hint { margin: -5px 0 0; color: #7b936b; font-size: 11px; line-height: 1.8; }
.copy-day-form .new-target-fields { padding: 14px; border: 1px solid #e4eadd; border-radius: 8px; background: #fafbf8; }.new-target-dates { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.add-source-option { display: flex; align-items: center; gap: 7px; color: #7c936d; font-size: 12px; line-height: 1.8; }
.copy-source { padding: 17px; border: 1px solid #e0e8d9; border-radius: 10px; background: #f8faf5; }
.source-heading { display: flex; justify-content: space-between; align-items: center; gap: 12px; }.source-heading > div { display: grid; gap: 8px; }.source-label { color: #97a28c; font-size: 10px; }.source-heading strong { color: #4f6c43; font-size: 14px; font-weight: 500; }.source-heading strong small { margin-left: 12px; color: #93a085; font-size: 11px; font-weight: 400; }.source-total { color: #7a916a; font-size: 12px; white-space: nowrap; }
.source-periods { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-top: 15px; max-height: 180px; overflow-y: auto; padding: 1px; }.source-period { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; padding: 10px; border-left: 2px solid var(--copy-color); border-radius: 5px; background: #fff; color: var(--copy-color); }.source-period strong { font-size: 12px; font-weight: 500; }.source-period > span { font-size: 11px; font-variant-numeric: tabular-nums; }.source-period small { color: #95a088; font-size: 10px; }.source-period .period-note { flex-basis: 100%; line-height: 1.6; overflow-wrap: anywhere; }.source-note { margin: 11px 0 0; color: #8e9c80; font-size: 11px; line-height: 1.8; }
.copy-color-green { --copy-color: #39866b; }.copy-color-blue { --copy-color: #4c83bd; }.copy-color-amber { --copy-color: #b1802f; }.copy-color-purple { --copy-color: #8e6abc; }.copy-color-rose { --copy-color: #ba6a86; }.copy-color-slate { --copy-color: #738394; }
.copy-day-form fieldset { display: grid; gap: 14px; border: 0; padding: 0; margin: 0; min-width: 0; }.selection-heading { display: flex; justify-content: space-between; align-items: center; gap: 10px; font-size: 12px; color: #617653; }.selection-heading > span { flex-shrink: 0; }.selection-heading small { font-size: 10px; color: #a2ad97; margin-left: 6px; }.selection-actions { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; justify-content: flex-end; }.selection-actions button { border: 0; padding: 2px 0; background: none; color: #829875; font: inherit; font-size: 11px; cursor: pointer; }
.employee-choices { display: flex; flex-wrap: wrap; gap: 8px; max-height: 138px; overflow-y: auto; padding: 2px; }.copy-choice { display: flex; align-items: center; gap: 7px; border: 1px solid #e0e7d9; border-radius: 6px; padding: 9px 11px; color: #718667; font-size: 12px; cursor: pointer; }.copy-choice small { color: #a0ad95; font-size: 10px; }.copy-choice:has(input:checked) { border-color: #a7bf99; background: #f0f6e9; }.copy-day-form input[type=checkbox], .copy-day-form input[type=radio] { accent-color: #25675a; width: 14px; height: 14px; margin: 0; flex-shrink: 0; }
.copy-modes { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; margin-top: 4px; }.copy-modes label { display: flex; align-items: flex-start; gap: 9px; padding: 14px 12px; border: 1px solid #e1e8da; border-radius: 8px; cursor: pointer; }.copy-modes label.selected { background: #f4f8ee; border-color: #b3c9a4; }.copy-modes input { margin-top: 1px; }.copy-modes strong { display: block; color: #627951; font-size: 12px; font-weight: 500; }.copy-modes small { display: block; margin-top: 7px; color: #9da991; font-size: 10px; line-height: 1.7; }
.copy-summary { padding: 13px 15px; background: #f6f8f1; border-radius: 7px; color: #829475; font-size: 12px; line-height: 1.8; }.copy-summary p { margin: 0; }.copy-summary strong { color: #4b7954; font-weight: 500; }.copy-summary > small { display: block; margin-top: 4px; color: #a0ac94; font-size: 10px; }.copy-summary p.existing-notice { margin-top: 9px; padding-top: 9px; border-top: 1px solid #e6ebdf; color: #8b987f; font-size: 11px; }.copy-summary p.replacing { color: #ac8549; }
.copy-footer { display: flex; justify-content: flex-end; gap: 3px; padding-top: 2px; }button:focus-visible, input:focus-visible, .copy-choice:has(input:focus-visible) { outline: 2px solid #88b4a1; outline-offset: 2px; }
@media (max-width: 760px) {
  .copy-day-form { max-height: calc(100dvh - 114px); }
  .copy-scroll-body { gap: 14px; }
  .copy-source { padding: 12px; }
  .source-heading, .selection-heading { align-items: flex-start; }
  .source-heading strong small, .selection-heading small { display: block; margin: 5px 0 0; }
  .source-periods { grid-template-columns: minmax(0, 1fr); max-height: 170px; }
  .target-label :deep(.el-select__wrapper), .new-target-fields input { min-height: 44px; font-size: 16px; }
  .new-target-dates, .copy-modes { grid-template-columns: minmax(0, 1fr); }
  .selection-actions { gap: 6px 10px; flex-wrap: wrap; }
  .selection-actions button { min-height: 32px; font-size: 12px; }
  .copy-choice, .copy-footer .el-button { min-height: 44px; }
}
</style>
