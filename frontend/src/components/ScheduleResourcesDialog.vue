<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog, ElMessage, ElMessageBox } from 'element-plus'
import type { ScheduleContent, ScheduleEmployee, ScheduleShift, ShiftColor } from '../types/schedule'
import { cloneContent, hours, shiftMinutes } from '../utils/schedule'

const props = defineProps<{ modelValue: boolean; mode: 'employees' | 'shifts'; content: ScheduleContent; busy: boolean; error: string }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; save: [content: ScheduleContent] }>()
const employees = ref<ScheduleEmployee[]>([]), shifts = ref<ScheduleShift[]>([]), localError = ref('')
const colors: { value: ShiftColor; label: string; hex: string }[] = [
  { value: 'green', label: '绿色', hex: '#39866b' }, { value: 'blue', label: '蓝色', hex: '#4c83bd' },
  { value: 'amber', label: '橙色', hex: '#bd8732' }, { value: 'purple', label: '紫色', hex: '#8e6abc' },
  { value: 'rose', label: '粉色', hex: '#ba6a86' }, { value: 'slate', label: '灰色', hex: '#738394' },
]
watch(() => props.modelValue, open => {
  if (!open) return
  const content = cloneContent(props.content)
  employees.value = content.employees; shifts.value = content.shifts; localError.value = ''
})
function addEmployee() {
  employees.value.push({ id: crypto.randomUUID(), name: '', number: '', position: '' })
}
function addShift() {
  shifts.value.push({ id: crypto.randomUUID(), name: '', startTime: '08:00', endTime: '16:00', breakMinutes: 60, color: colors[shifts.value.length % colors.length]!.value })
}
async function removeEmployee(employee: ScheduleEmployee) {
  const count = props.content.cells.filter(cell => cell.employeeId === employee.id).length
  if (count) {
    try {
      await ElMessageBox.confirm(`移除“${employee.name}”会在保存后清除其 ${count} 天的安排。`, '移除员工', { confirmButtonText: '移除', cancelButtonText: '取消', type: 'warning' })
    } catch { return }
  }
  employees.value = employees.value.filter(value => value.id !== employee.id)
}
function removeShift(shift: ScheduleShift) {
  if (props.content.cells.some(cell => cell.shiftIds.includes(shift.id))) {
    ElMessage.warning('该班次已有排班，请先清除相关安排再移除班次'); return
  }
  shifts.value = shifts.value.filter(value => value.id !== shift.id)
}
function save() {
  localError.value = ''
  const content = cloneContent(props.content)
  if (props.mode === 'employees') {
    if (employees.value.some(employee => !employee.name.trim())) { localError.value = '请填写每位员工的姓名。'; return }
    const numbers = employees.value.map(employee => employee.number.trim().toLowerCase()).filter(Boolean)
    if (new Set(numbers).size !== numbers.length) { localError.value = '员工工号不能重复。'; return }
    content.employees = employees.value.map(employee => ({ ...employee, name: employee.name.trim(), number: employee.number.trim(), position: employee.position.trim() }))
    content.cells = content.cells.filter(cell => content.employees.some(employee => employee.id === cell.employeeId))
  } else {
    if (shifts.value.some(shift => !shift.name.trim() || !shift.startTime || !shift.endTime || shift.startTime === shift.endTime
      || !Number.isInteger(shift.breakMinutes) || shift.breakMinutes < 0 || shiftMinutes(shift) <= 0)) {
      localError.value = '请完整填写班次；上下班时间不能相同，休息时长必须小于班次时长。'; return
    }
    if (new Set(shifts.value.map(shift => shift.name.trim())).size !== shifts.value.length) { localError.value = '班次名称不能重复。'; return }
    content.shifts = shifts.value.map(shift => ({ ...shift, name: shift.name.trim() }))
  }
  emit('save', content)
}
</script>

<template>
  <ElDialog :model-value="modelValue" :title="mode === 'employees' ? '员工管理' : '班次设置'" width="760px" class="schedule-resource-dialog responsive-dialog" :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy" @update:model-value="emit('update:modelValue', $event)">
    <form @submit.prevent="save">
      <p class="resource-description">{{ mode === 'employees' ? '维护当前排班表的员工名单，员工无需注册网站账号。复制排班时会沿用这份名单。' : '设置班次时间与休息时长。结束时间早于开始时间时，自动按次日下班计算；调整会应用到当前排班表。' }}</p>
      <ElAlert v-if="localError || error" :title="localError || error" type="error" :closable="false" show-icon class="page-alert" />
      <fieldset :disabled="busy" class="resource-fieldset">
        <template v-if="mode === 'employees'">
          <div v-if="!employees.length" class="resource-empty">添加第一位员工，开始安排工作。</div>
          <div class="resource-rows">
            <div v-for="(employee, index) in employees" :key="employee.id" class="employee-edit-row">
              <span class="row-index">{{ String(index + 1).padStart(2, '0') }}</span>
              <label>姓名 <span>*</span><input v-model="employee.name" :aria-label="`员工姓名 ${index + 1}`" maxlength="60" placeholder="员工姓名" required /></label>
              <label>工号<input v-model="employee.number" :aria-label="`员工工号 ${index + 1}`" maxlength="40" placeholder="选填" /></label>
              <label>岗位<input v-model="employee.position" :aria-label="`员工岗位 ${index + 1}`" maxlength="60" placeholder="如：前台、后厨" /></label>
              <button type="button" class="remove-resource" :aria-label="`移除员工 ${employee.name || index + 1}`" @click="removeEmployee(employee)">×</button>
            </div>
          </div>
          <ElButton class="add-resource" :disabled="employees.length >= 200" @click="addEmployee">＋ 添加员工</ElButton>
          <span class="resource-count">{{ employees.length }} / 200 位</span>
        </template>
        <template v-else>
          <div v-if="!shifts.length" class="resource-empty">添加班次，设置上班和下班时间。</div>
          <div class="resource-rows">
            <div v-for="(shift, index) in shifts" :key="shift.id" class="shift-edit-row">
              <div class="shift-fields">
                <label class="shift-name">班次名称<input v-model="shift.name" :aria-label="`班次名称 ${index + 1}`" maxlength="24" required placeholder="如：早班" /></label>
                <label>上班<input v-model="shift.startTime" :aria-label="`上班时间 ${index + 1}`" type="time" required /></label>
                <label>下班<input v-model="shift.endTime" :aria-label="`下班时间 ${index + 1}`" type="time" required /></label>
                <label>休息 / 分钟<input v-model.number="shift.breakMinutes" :aria-label="`休息分钟 ${index + 1}`" type="number" min="0" max="1438" required /></label>
                <button type="button" class="remove-resource" :aria-label="`移除班次 ${shift.name || index + 1}`" @click="removeShift(shift)">×</button>
              </div>
              <div class="shift-details">
                <div class="color-options" role="group" :aria-label="`班次颜色 ${index + 1}`">
                  <label v-for="color in colors" :key="color.value" class="color-choice" :class="{ selected: shift.color === color.value }" :style="{ '--swatch': color.hex }">
                    <input v-model="shift.color" type="radio" :name="`color-${shift.id}`" :value="color.value" :aria-label="color.label" /><span aria-hidden="true">{{ shift.color === color.value ? '✓' : '' }}</span>
                  </label>
                </div>
                <span v-if="shift.startTime && shift.endTime && shiftMinutes(shift) > 0" class="shift-duration">{{ shift.endTime < shift.startTime ? '次日下班 · ' : '' }}计 {{ hours(shiftMinutes(shift)) }} 小时</span>
              </div>
            </div>
          </div>
          <ElButton class="add-resource" :disabled="shifts.length >= 24" @click="addShift">＋ 添加班次</ElButton>
          <span class="resource-count">{{ shifts.length }} / 24 个</span>
        </template>
      </fieldset>
      <div class="resource-footer"><ElButton :disabled="busy" @click="emit('update:modelValue', false)">取消</ElButton><ElButton native-type="submit" type="primary" :loading="busy">保存{{ mode === 'employees' ? '员工' : '班次' }}</ElButton></div>
    </form>
  </ElDialog>
</template>

<style scoped>
.resource-description { margin: 0 0 22px; color: #738176; font-size: 13px; line-height: 1.8; }
.resource-fieldset { border: 0; margin: 0; padding: 0; min-width: 0; }
.resource-rows { max-height: 52vh; overflow-y: auto; padding: 2px; }
.employee-edit-row { display: grid; grid-template-columns: 24px 1fr 1fr 1.2fr 28px; gap: 12px; align-items: end; padding: 14px 0; border-bottom: 1px solid #edf0eb; }
label { display: grid; gap: 8px; color: #52675c; font-size: 12px; }
label > span:not([aria-hidden]) { color: #c05c57; }
input:not([type=radio]) { min-width: 0; width: 100%; height: 39px; padding: 0 10px; border: 1px solid #dce4dd; border-radius: 7px; background: #fff; color: #203c37; font: inherit; font-size: 13px; }
input:focus-visible, button:focus-visible { outline: 2px solid #8bb5a3; outline-offset: 2px; }
.row-index { padding-bottom: 13px; color: #8a988f; font-size: 11px; }
.remove-resource { height: 39px; padding: 0; background: transparent; border: 0; color: #a16461; font-size: 23px; cursor: pointer; }
.add-resource { margin: 18px 0 2px; }
.resource-count { margin-left: 14px; font-size: 12px; color: #859187; }
.resource-empty { padding: 38px 12px; text-align: center; background: #f8faf7; border-radius: 8px; color: #859187; }
.resource-footer { display: flex; justify-content: flex-end; gap: 4px; margin-top: 28px; }
.shift-edit-row { padding: 16px 0; border-bottom: 1px solid #edf0eb; }
.shift-fields { display: grid; grid-template-columns: 1.3fr 1fr 1fr .9fr 28px; align-items: end; gap: 12px; }
.shift-details { display: flex; align-items: center; justify-content: space-between; margin-top: 12px; gap: 12px; }
.color-options { display: flex; gap: 8px; }
.color-choice { position: relative; width: 23px; height: 23px; border-radius: 50%; background: var(--swatch); cursor: pointer; }
.color-choice input { position: absolute; opacity: 0; inset: 0; cursor: pointer; margin: 0; width: 100%; height: 100%; }
.color-choice span { display: grid; place-items: center; height: 100%; color: #fff; font-size: 12px; pointer-events: none; }
.color-choice:has(input:focus-visible), .color-choice.selected { outline: 2px solid var(--swatch); outline-offset: 2px; }
.shift-duration { color: #7b897e; font-size: 12px; }
@media (max-width: 760px) {
  .resource-description { margin-bottom: 12px; }
  label { font-size: 13px; }
  input:not([type=radio]) { min-height: 44px; font-size: 16px; }
  .employee-edit-row, .shift-fields { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) 36px; }
  .remove-resource { width: 36px; height: 44px; }
  .resource-footer .el-button, .add-resource { min-height: 44px; }
  .shift-details, .color-options { flex-wrap: wrap; }
  .color-choice { width: 32px; height: 32px; }
}
@media(max-width: 600px) {
  .employee-edit-row { grid-template-columns: 1fr 1fr 28px; gap: 10px; }
  .row-index { display: none; }
  .employee-edit-row label:nth-of-type(3) { grid-column: 1 / 3; }
  .employee-edit-row .remove-resource { grid-column: 3; grid-row: 1; }
  .shift-fields { grid-template-columns: 1fr 1fr 28px; }
  .shift-name { grid-column: 1 / 3; }
  .shift-fields .remove-resource { grid-column: 3; grid-row: 1; }
}
</style>
