<script lang="ts">
/** YYYY-MM 月份、包含起止日的 YYYY-MM-DD 日期范围，或不限制日期。 */
export type OrderDateFilter = string | [string, string] | null
type Selection = 'period' | 'date' | 'dates'
type SelectionValue<T extends Selection> = T extends 'date' ? string : T extends 'dates' ? string[] : OrderDateFilter
</script>

<script setup lang="ts" generic="T extends Selection = 'period'">
import { computed, ref, watch } from 'vue'
import { ElButton, ElDatePickerPanel, ElPopover, type PopoverInstance } from 'element-plus'

const props = defineProps<{
  label: string
  /** 日期筛选可按月或按日，单日和多日模式则直接打开日历。 */
  selection?: T
  rangeFirst?: boolean
  requiredDate?: boolean
  maxRangeDays?: number
  min?: string
  max?: string
  disabled?: boolean
  hideLabel?: boolean
  manual?: boolean
}>()
const model = defineModel<SelectionValue<T>>({ required: true })
const selection = computed(() => props.selection ?? 'period')
const open = ref(false)
const popover = ref<PopoverInstance>()
const modes = computed(() => props.rangeFirst ? ['range', 'month'] as const : ['month', 'range'] as const)
const mode = ref<'month' | 'range'>(Array.isArray(model.value) ? 'range' : typeof model.value === 'string' && model.value ? 'month' : modes.value[0])
const rangeAnchor = ref<Date | null>(null)
const DAY_MS = 86_400_000
const month = computed(() => selection.value === 'period' && typeof model.value === 'string' && model.value ? model.value : undefined)
const range = computed(() => selection.value === 'period' && Array.isArray(model.value) ? model.value : undefined)
const pickedDate = computed(() => selection.value === 'date' && typeof model.value === 'string' ? model.value : undefined)
const pickedDates = computed(() => selection.value === 'dates' && Array.isArray(model.value) ? model.value : [])
const hasValue = computed(() => Array.isArray(model.value) ? model.value.length > 0 : Boolean(model.value))
const text = computed(() => {
  if (pickedDate.value) return pickedDate.value
  if (pickedDates.value.length === 1) return pickedDates.value[0]!
  if (pickedDates.value.length > 1) return `已选 ${pickedDates.value.length} 天`
  if (range.value) return range.value.join(' 至 ')
  return month.value ? month.value.replace('-', '年') + '月' : props.requiredDate || selection.value !== 'period' ? '请选择日期' : '全部日期'
})
const calendarDefaultDate = computed(() => {
  const date = pickedDate.value || pickedDates.value[0] || range.value?.[0] || (month.value ? month.value + '-01' : undefined)
  if (date) return new Date(date + 'T00:00:00')
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date())
  const initial = props.min && today < props.min ? props.min : props.max && today > props.max ? props.max : today
  return new Date(initial + 'T00:00:00')
})
const openedCalendarDate = ref<Date>()
const manualStart = ref(''), manualEnd = ref('')
const manualError = ref('')

watch(mode, () => {
  // 月份和日期范围面板宽度不同，切换后重新定位，避免日历超出屏幕。
  if (open.value) void popover.value?.popperRef?.popperInstanceRef?.update()
}, { flush: 'post' })
watch(open, visible => {
  // 多选时固定本次打开的初始月份，避免点选后跳回第一项所在的月份。
  if (visible) openedCalendarDate.value = calendarDefaultDate.value
}, { flush: 'sync' })
watch([open, mode], () => { rangeAnchor.value = null }, { flush: 'sync' })
watch([open, mode], () => {
  if (!open.value || !props.manual) return
  manualStart.value = pickedDate.value || range.value?.[0] || ''
  manualEnd.value = range.value?.[1] || ''
  manualError.value = ''
})
watch(model, value => {
  if (value === null) {
    open.value = false
    mode.value = modes.value[0]
  } else if (selection.value === 'period' && !open.value) {
    mode.value = Array.isArray(value) ? 'range' : 'month'
  }
})
watch(() => props.disabled, disabled => { if (disabled) open.value = false })

function apply(value: string | string[] | null, close = true) {
  model.value = value as SelectionValue<T>
  if (close) open.value = false
}
function clear() {
  apply(selection.value === 'dates' ? [] : null)
}
function calendarChange([start, end]: [Date, Date | null]) {
  rangeAnchor.value = end ? null : start
}
function calendarDay(date: Date) {
  return Date.UTC(date.getFullYear(), date.getMonth(), date.getDate())
}
function disabledDate(date: Date) {
  const value = `${String(date.getFullYear()).padStart(4, '0')}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
  if (outsideBounds(value)) return true
  // 范围包含起止日，90 天的首尾日期最多相差 89 天。
  return Boolean(props.maxRangeDays && rangeAnchor.value
    && Math.abs(calendarDay(date) - calendarDay(rangeAnchor.value)) >= props.maxRangeDays * DAY_MS)
}
function outsideBounds(value: string) {
  return Boolean((props.min && value < props.min) || (props.max && value > props.max))
}
function validDay(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false
  const day = new Date(value + 'T00:00:00Z')
  return Number.isFinite(day.getTime()) && day.toISOString().slice(0, 10) === value && !outsideBounds(value)
}
function validRange(start: string, end: string) {
  const daysBetween = (Date.parse(end) - Date.parse(start)) / DAY_MS
  return validDay(start) && validDay(end) && daysBetween >= 0 && (!props.maxRangeDays || daysBetween < props.maxRangeDays)
}
function applyRange(value: [string, string] | null) {
  if (value && validRange(...value)) apply(value)
}
function applyDays(value: string | string[] | null) {
  if (selection.value === 'dates') apply(Array.isArray(value) ? value.filter(validDay) : [], false)
  else if (typeof value === 'string' && validDay(value)) apply(value)
}
function applyManual() {
  const start = manualStart.value.trim(), end = manualEnd.value.trim()
  if (selection.value === 'date' && validDay(start)) apply(start)
  else if (selection.value === 'period' && validRange(start, end)) apply([start, end])
  else manualError.value = '请输入可选范围内的有效日期（年-月-日）。'
}
</script>

<template>
  <div class="order-date-filter">
    <span v-if="!hideLabel">{{ label }}</span>
    <ElPopover ref="popover" v-model:visible="open" placement="bottom-start" trigger="click" role="group" width="auto"
      popper-class="store-month-popper responsive-date-range-popper" :popper-style="{ padding: '0' }"
      :popper-options="{ strategy: 'fixed', modifiers: [{ name: 'preventOverflow', options: { altAxis: true, tether: false, padding: 8 } }] }" :persistent="false">
      <template #reference>
        <ElButton class="order-date-trigger" :disabled="disabled" :aria-label="`选择${label}，${text}`" aria-haspopup="dialog"
          :aria-expanded="open">{{ text }}</ElButton>
      </template>
      <div class="order-date-calendar" role="dialog" :aria-label="label + '选择器'" @keydown.esc.stop="open = false">
        <div v-if="selection !== 'date'" class="order-date-modes" role="group" :aria-label="label + '筛选方式'">
          <template v-if="selection === 'period'">
            <ElButton v-for="item in modes" :key="item" text :type="mode === item ? 'primary' : 'default'" :aria-pressed="mode === item"
              @click="mode = item">{{ item === 'range' ? '按日' : '按月' }}</ElButton>
          </template>
          <ElButton v-if="hasValue" text class="order-date-clear" @click="clear">清除日期</ElButton>
          <ElButton v-if="selection === 'dates'" text type="primary" class="order-date-done" @click="open = false">完成</ElButton>
        </div>
        <div v-if="manual && (selection === 'date' || (selection === 'period' && mode === 'range'))"
          class="order-date-entry" @keydown.enter.stop.prevent="applyManual">
          <input v-model="manualStart" type="text" :aria-label="selection === 'date' ? label : '开始日期'"
            :placeholder="selection === 'date' ? '年-月-日' : '开始日期'" maxlength="10" />
          <input v-if="selection === 'period'" v-model="manualEnd" type="text" aria-label="结束日期" placeholder="结束日期" maxlength="10" />
          <ElButton type="primary" @click="applyManual">应用日期</ElButton>
          <p v-if="manualError" role="alert">{{ manualError }}</p>
        </div>
        <p v-if="selection === 'period' && mode === 'range' && maxRangeDays" class="order-date-limit">最多选择 {{ maxRangeDays }} 天（含起止日）</p>
        <ElDatePickerPanel v-if="selection === 'dates' || selection === 'date'" :type="selection"
          :model-value="selection === 'dates' ? pickedDates : pickedDate || undefined" value-format="YYYY-MM-DD" :border="false"
          :default-value="openedCalendarDate" :disabled-date="disabledDate" :show-confirm="false" :show-now="false"
          @update:model-value="applyDays" />
        <ElDatePickerPanel v-else-if="mode === 'range'" :model-value="range" type="daterange"
          value-format="YYYY-MM-DD" :border="false" :default-value="openedCalendarDate"
          :disabled-date="disabledDate" @calendar-change="calendarChange" @update:model-value="applyRange" />
        <ElDatePickerPanel v-else :model-value="month" type="month" value-format="YYYY-MM" :border="false"
          :default-value="openedCalendarDate" :disabled-date="disabledDate" @update:model-value="value => apply(value)" />
      </div>
    </ElPopover>
  </div>
</template>

<style scoped>
.order-date-filter { display:flex; flex-direction:column; gap:8px; min-width:0; font-size:13px; color:#617469; }
.order-date-trigger { width:100%; min-height:42px; height:auto; justify-content:flex-start; white-space:normal; text-align:start; }
.order-date-calendar { max-width:calc(100vw - 16px); max-height:calc(100dvh - 24px); overflow:auto; }
.order-date-modes { display:flex; padding:4px 12px; border-bottom:1px solid #e4ece6; }
.order-date-modes .el-button + .el-button { margin-left:0; }
.order-date-modes .order-date-clear { margin-left:auto; }
.order-date-modes .order-date-done { margin-inline-start:auto; }
.order-date-limit { margin: 8px 12px 0; font-size: 13px; color: #617469; }
.order-date-entry { display:flex; flex-wrap:wrap; gap:8px; padding:12px; border-bottom:1px solid #e4ece6; }
.order-date-entry input { flex:1 1 110px; min-width:0; border:1px solid #dce4d5; border-radius:6px; padding:8px; font:inherit; }
.order-date-entry p { width:100%; margin:0; color:#a43c32; }
@media (max-width: 760px) {
  .order-date-modes .el-button,.order-date-trigger,.order-date-entry .el-button { min-height:44px; }
  .order-date-entry input { min-height:44px; font-size:16px; }
}
</style>
