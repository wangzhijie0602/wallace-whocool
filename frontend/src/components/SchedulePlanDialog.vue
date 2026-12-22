<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { ElButton, ElDialog } from 'element-plus'
import { errorMessage } from '../api/errors'
import { previewSchedule, type SchedulePreview, type StaffingNeed } from '../api/schedule'
import type { ScheduleCell, ScheduleDetail, ScheduleShift } from '../types/schedule'

const props = defineProps<{ detail: ScheduleDetail; dates: string[]; initialDate: string; saving: boolean; saveError: string }>()
const emit = defineEmits<{ close: []; apply: [cells: ScheduleCell[]] }>()
const { employees, shifts } = props.detail.content
const positions = [...new Set(employees.map(e => e.position))]
const date = ref(props.initialDate)
const rest = ref(600)
const needs = ref<StaffingNeed[]>([])
const result = ref<SchedulePreview>()
const error = ref('')
const loading = ref(false)
const busy = computed(() => props.saving || loading.value)
const controller = new AbortController()
onBeforeUnmount(() => controller.abort())
const shiftsById = new Map(shifts.map(s => [s.id, s]))
const current = computed(() => new Map(props.detail.content.cells.filter(c => c.date === date.value).map(c => [c.employeeId, c])))
const missing = computed(() => result.value?.draft.coverage.reduce((total, c) => total + c.missing, 0))
function shiftText(s: ScheduleShift) {
  return `${s.name} ${s.startTime}–${s.endTime < s.startTime ? '次日' : ''}${s.endTime}`
}
function addNeed() {
  for (const position of positions) {
    for (const shift of shifts) {
      if (needs.value.some(n => n.position === position && n.shiftId === shift.id)) continue
      needs.value.push({ position, shiftId: shift.id, count: 1, available: [] })
      return
    }
  }
}
addNeed()
function assigned(need: StaffingNeed) {
  return employees.filter(e => e.position === need.position && result.value?.draft.additions
    .some(c => c.employeeId === e.id && c.shiftIds.includes(need.shiftId))).map(e => e.number ? `${e.name}（${e.number}）` : e.name).join('、')
}
async function preview(explain: boolean) {
  if (busy.value) return
  error.value = ''
  if (new Set(needs.value.map(n => JSON.stringify([n.position, n.shiftId]))).size !== needs.value.length) {
    error.value = '同岗位同班次请合并填写人数'
    return
  }
  loading.value = true
  try {
    result.value = await previewSchedule(props.detail.record, date.value, rest.value, needs.value, explain, controller.signal)
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <ElDialog :model-value="true" title="AI 排班辅助" width="min(620px, 96vw)" top="4vh"
    :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving" @close="emit('close')">
    <form id="schedule-preview" class="planner" @submit.prevent="preview(false)">
      <fieldset v-if="!result" :disabled="busy">
        <div class="fields">
          <label>上班日期<select v-model="date" @change="needs.forEach(n => n.available = [])">
            <option v-for="d in dates" :key="d">{{ d }}</option>
          </select></label>
          <label>最短班间休息（分钟）<input v-model.number="rest" required type="number" min="0" max="1440"></label>
        </div>
        <p>仅检查本表。每人当日最多补一班，保留已有安排。需求人数包含已排同岗位、同模板的员工。</p>
        <section v-for="(n, i) in needs" :key="i">
          <div class="row"><strong>需求 {{ i + 1 }}</strong>
            <button v-if="needs.length > 1" type="button" @click="needs.splice(i, 1)">移除</button>
          </div>
          <div class="fields">
            <label>岗位<select v-model="n.position" @change="n.available = []">
              <option v-for="pos in positions" :key="pos" :value="pos">{{ pos || '未填岗位' }}</option>
            </select></label>
            <label>需求人数<input v-model.number="n.count" required type="number" min="1" max="200"></label>
          </div>
          <label>班次<select v-model="n.shiftId" @change="n.available = []">
            <option v-for="s in shifts" :key="s.id" :value="s.id">{{ shiftText(s) }}</option>
          </select></label>
          <p>勾选全班可用员工，未勾选不新增</p>
          <div class="choices">
            <label v-for="e in employees.filter(e => e.position === n.position)" :key="e.id">
              <input v-model="n.available" type="checkbox" :value="e.id" :disabled="current.has(e.id)">
              {{ e.name }} {{ e.number }}
              <span v-if="current.has(e.id)">{{ current.get(e.id)?.rest ? '休息' : '已有安排' }}</span>
            </label>
          </div>
        </section>
        <ElButton v-if="needs.length < Math.min(200, positions.length * shifts.length)" @click="addNeed">添加需求</ElButton>
      </fieldset>
      <template v-else>
        <strong>{{ date }} · 新增 {{ result.draft.additions.length }} 人 · 缺 {{ missing }} 人次</strong>
        <p>最短班间休息 {{ rest }} 分钟。请核对跨日安排和表外班次，确认后仅保存草稿。</p>
        <section v-for="(c, i) in result.draft.coverage" :key="i">
          <strong>{{ needs[i]!.position || '未填岗位' }} · {{ shiftText(shiftsById.get(needs[i]!.shiftId)!) }}</strong>
          <p>需求 {{ needs[i]!.count }} · 已排 {{ c.existing }} · 勾选 {{ needs[i]!.available.length }} · 符合 {{ c.eligible }}</p>
          <p>新增 {{ assigned(needs[i]!) || '无' }}</p>
          <p v-if="c.missing" class="warn">
            缺 {{ c.missing }} 人
            <span v-if="c.occupied"> · 已有安排或休息 {{ c.occupied }} 人</span>
            <span v-if="c.blocked"> · 休息或跨日冲突 {{ c.blocked }} 人</span>
            <span v-if="c.eligible > c.assigned"> · 已分配到其他班次 {{ c.eligible - c.assigned }} 人</span>
            <span v-if="needs[i]!.available.length + c.existing < needs[i]!.count"> · 勾选人数不足</span>
          </p>
        </section>
        <p v-if="result.analysis || result.notice" class="answer">{{ result.analysis }} {{ result.notice }}</p>
        <ElButton :loading="loading" :disabled="saving" @click="preview(true)">AI 解读（消耗额度）</ElButton>
      </template>
    </form>
    <template #footer>
      <p v-if="error || saveError" role="alert" class="warn">{{ error || saveError }}</p>
      <div class="actions">
        <ElButton v-if="result" :disabled="busy" @click="result = undefined; error = ''">调整条件</ElButton>
        <ElButton v-else :disabled="busy" @click="emit('close')">取消</ElButton>
        <ElButton v-if="result" type="primary" :disabled="busy || !result.draft.additions.length"
          @click="emit('apply', result.draft.additions)">确认保存草稿</ElButton>
        <ElButton v-else type="primary" form="schedule-preview" native-type="submit" :loading="loading">生成草案</ElButton>
      </div>
    </template>
  </ElDialog>
</template>

<style scoped>
.planner { max-height: calc(90dvh - 166px); overflow: auto; padding: 0 4px; line-height: 1.6; overflow-wrap: anywhere; }
fieldset { min-width: 0; margin: 0; padding: 0; border: none; }
section { background: #f3f7f5; padding: 12px; border-radius: 10px; margin: 12px 0; }
.fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
label { display: block; min-width: 0; }
select, input[type=number] { width: 100%; height: 44px; padding: 0 8px; margin: 4px 0; border: 1px solid #bfd3cb; border-radius: 6px; font: inherit; background: white; box-sizing: border-box; }
.choices, .row, .actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.choices label { display: flex; align-items: center; min-height: 44px; gap: 6px; }
.row { justify-content: space-between; }
.row button { border: none; background: transparent; color: #994323; min-height: 44px; }
.actions { justify-content: flex-end; }
.actions .el-button, .planner .el-button { margin: 0; min-height: 44px; }
p { margin: 6px 0; }
strong { color: #155842; }
.warn { color: #954314; }
.answer { white-space: pre-wrap; }
@media (max-width: 460px) { .fields { grid-template-columns: 1fr; gap: 4px; } }
</style>
