<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElButton } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import { errorMessage } from '../api/errors'
import { analyzeEfficiency, type EfficiencyReport, type WorkHoursRecord } from '../api/work-hours'
import { scheduleApi } from '../api/schedule'
import type { ScheduleRecord } from '../types/schedule'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'

const props = defineProps<{ record: WorkHoursRecord }>()
const auth = useAuthStore()
const open = ref(false)
const busy = ref('')
const error = ref('')
const plans = ref<ScheduleRecord[]>([])
const stores = ref<ManyibaoAccount[]>([])
const planPage = ref(0)
const storePage = ref(0)
const morePlans = ref(true)
const moreStores = ref(true)
const planId = ref('')
const storeId = ref<number | ''>('')
const confirmed = ref(false)
const report = ref<EfficiencyReport>()
const selectedPlan = computed(() => plans.value.find(p => p.id === planId.value))
const selectedStore = computed(() => stores.value.find(s => s.id === storeId.value))
let controller: AbortController | undefined
onBeforeUnmount(() => controller?.abort())

// 所选门店不跟随导航栏默认门店，切换后重新确认，避免把旧解读展示在新来源下。
watch(storeId, () => { confirmed.value = false }, { flush: 'sync' })
watch([planId, storeId, confirmed], () => { report.value = undefined; error.value = '' })

async function run(action: string, task: (signal: AbortSignal) => Promise<void>) {
  if (busy.value) return
  busy.value = action
  error.value = ''
  controller = new AbortController()
  try {
    await task(controller.signal)
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    busy.value = ''
  }
}

function loadPlans() {
  return run('plans', async signal => {
    const { data } = await scheduleApi.list(planPage.value + 1, signal)
    plans.value.push(...data.items.filter(p => p.status === 'PUBLISHED'
      && p.startDate <= props.record.startDate && p.endDate >= props.record.endDate))
    morePlans.value = ++planPage.value * data.size < data.total
  })
}

function loadStores() {
  return run('stores', async signal => {
    const { data } = await manyibaoApi.list(storePage.value + 1, '', signal)
    stores.value.push(...data.items)
    moreStores.value = ++storePage.value * 20 < data.total
  })
}

function analyze(explain: boolean) {
  return run(explain ? 'explain' : 'summary', async signal => {
    report.value = undefined
    report.value = await analyzeEfficiency(props.record, selectedPlan.value, selectedStore.value?.id, confirmed.value, explain, signal)
  })
}

function toggle() {
  open.value = !open.value
  if (open.value) void analyze(false)
  else controller?.abort()
}
</script>

<template>
  <section class="efficiency" aria-label="工时与人效分析">
    <ElButton :aria-expanded="open" @click="toggle">{{ open ? '收起分析' : 'AI 工时与人效分析' }}</ElButton>
    <div v-if="open" class="body">
      <h3>工时与人效分析</h3>
      <p class="period">{{ record.startDate }}<template v-if="record.endDate !== record.startDate"> 至 {{ record.endDate }}</template></p>
      <p>默认只统计本表。可选取本人已发布的排班核对出勤，或确认门店后按同期净销量计算人效。</p>
      <div class="sources">
        <div v-if="auth.can('schedules:access')">
          <label>同期排班
            <select v-model="planId" :disabled="!!busy">
              <option value="">不核对排班</option>
              <option v-for="p in plans" :key="p.id" :value="p.id">{{ p.name }} · {{ p.startDate }} 至 {{ p.endDate }}</option>
            </select>
          </label>
          <ElButton v-if="morePlans" :disabled="!!busy" @click="loadPlans">{{ planPage ? '继续查找排班' : '查找已发布排班' }}</ElButton>
          <p v-if="planPage && !plans.length">已查范围内没有覆盖完整期间的已发布排班。</p>
          <p v-if="selectedPlan">
            <span class="range">{{ selectedPlan.name }} · {{ selectedPlan.startDate }} 至 {{ selectedPlan.endDate }}</span>
            请确认班表范围相同，且工号对应考勤 UserId。
          </p>
        </div>
        <div v-if="auth.can('sales:access')">
          <label>销售门店
            <select v-model="storeId" :disabled="!!busy">
              <option value="">不关联销售</option>
              <option v-for="s in stores" :key="s.id" :value="s.id">{{ s.storeName || s.remark }} · {{ s.username }}</option>
            </select>
          </label>
          <ElButton v-if="moreStores" :disabled="!!busy" @click="loadStores">{{ storePage ? '加载更多门店' : '查找销售门店' }}</ElButton>
          <p v-if="storePage && !stores.length">没有可用门店。</p>
          <label v-if="storeId" class="confirm"><input v-model="confirmed" type="checkbox" :disabled="!!busy">
            <span>我确认本表仅含{{ selectedStore?.storeName || selectedStore?.username }}的完整考勤，考勤日与销售营业日一致。</span></label>
        </div>
      </div>
      <div class="actions">
        <ElButton type="primary" :disabled="!!busy || (!!storeId && !confirmed)" :loading="busy === 'summary'" @click="analyze(false)">核对统计</ElButton>
        <ElButton :disabled="!!busy || !report" :loading="busy === 'explain'" @click="analyze(true)">AI 解读（消耗额度）</ElButton>
      </div>
      <p v-if="error" role="alert">{{ error }}</p>
      <div v-if="report" aria-live="polite">
        <dl>
          <div v-for="m in report.facts.metrics" :key="m.label"><dt>{{ m.label }}</dt><dd>{{ m.value }}</dd></div>
        </dl>
        <p v-for="line in report.facts.details" :key="line">{{ line }}</p>
        <p v-if="report.salesId">同期最新销售记录 · {{ report.salesId }}</p>
        <p v-if="report.analysis" class="answer">{{ report.analysis }}</p>
        <p v-if="report.notice">{{ report.notice }}</p>
      </div>
    </div>
  </section>
</template>

<style scoped>
.efficiency { margin: 0 0 18px; font-size: 14px; line-height: 1.6; overflow-wrap: anywhere; color: #435e53; }
.body { background: #f4f8f6; border-radius: 12px; padding: 16px; margin-top: 10px; }
h3 { margin: 0; font-size: 16px; color: #155842; }
p { margin: 8px 0; }
.sources, dl { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
select { display: block; width: 100%; padding: 0 8px; min-height: 44px; border: 1px solid #bfd3cb; border-radius: 7px; background: white; font: inherit; margin: 5px 0; }
.range { display: none; }
.period { font-variant-numeric: tabular-nums; }
.confirm { display: flex; align-items: center; gap: 8px; min-height: 44px; cursor: pointer; }
.actions { display: flex; gap: 8px; flex-wrap: wrap; margin-top: 14px; }
.efficiency .el-button { margin: 0; min-height: 44px; }
dl { grid-template-columns: repeat(auto-fit, minmax(130px, 1fr)); }
dl div, .answer { background: white; padding: 10px; border-radius: 8px; }
dd { margin: 0; font-weight: bold; font-size: 20px; color: #155842; }
.answer { white-space: pre-wrap; }
[role=alert] { color: #973c21; }
@media (max-width: 700px) {
  .sources { grid-template-columns: 1fr; }
  .range { display: block; color: #155842; }
  dl { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; }
  .body { padding: 10px; }
  .actions .el-button { flex: 1 0 auto; }
}
</style>
