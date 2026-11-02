<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import WorkHoursRecordName from '../components/WorkHoursRecordName.vue'
import WorkHoursResults from '../components/WorkHoursResults.vue'
import { workHoursApi, type WorkHoursDetail, type WorkHoursRecord } from '../api/work-hours'
import { errorMessage } from '../api/errors'

const route = useRoute(), report = ref<WorkHoursDetail | null>(null), loading = ref(false), error = ref('')
let alive = true, generation = 0, controller: AbortController | undefined
async function load() {
  controller?.abort(); controller = new AbortController(); const token = ++generation
  report.value = null; loading.value = true; error.value = ''
  try {
    const { data } = await workHoursApi.get(String(route.params.recordId), controller.signal)
    if (alive && token === generation) { report.value = data; document.title = `${data.record.name} · 工时` }
  } catch (cause) { if (alive && token === generation) error.value = errorMessage(cause) }
  finally { if (alive && token === generation) loading.value = false }
}
function renamed(record: WorkHoursRecord) { if (report.value?.record.id === record.id) { report.value = { ...report.value, record }; document.title = `${record.name} · 工时` } }
watch(() => route.params.recordId, load, { immediate: true })
onBeforeUnmount(() => { alive = false; generation++; controller?.abort(); document.title = '华莱士弧酷' })
</script>

<template>
  <AppShell hide-navigation>
    <div class="hours-back"><RouterLink class="text-link" to="/work-hours">← 我的工时</RouterLink><span v-if="report" class="hours-saved">已保存</span></div>
    <section class="surface hours-detail" :aria-busy="loading">
      <p v-if="loading" class="description" role="status">正在读取工时结果…</p>
      <template v-else-if="error"><ElAlert :title="error" type="error" :closable="false" show-icon /><ElButton class="hours-retry" @click="load">重试</ElButton></template>
      <template v-else-if="report">
        <h2 class="hours-record-title"><WorkHoursRecordName :key="report.record.id" :record="report.record" @renamed="renamed" /></h2>
        <p class="hours-source">{{ report.record.startDate }} 至 {{ report.record.endDate }} · 来源：{{ report.record.sourceFilename }}</p>
        <div class="hours-stats">
          <div><span>员工</span><strong>{{ report.record.employeeCount }}<small>人</small></strong></div>
          <div><span>计薪工时</span><strong>{{ report.record.totalHours }}<small>小时</small></strong></div>
          <div><span>夜宵工时</span><strong>{{ report.record.nightHours }}<small>小时</small></strong></div>
          <div v-if="report.calculation.tripleDates.length"><span>三薪工时</span><strong>{{ report.record.tripleHours }}<small>小时</small></strong></div>
          <div><span>高低温补贴</span><strong>{{ report.record.subsidyDays * 3 }}<small>元 / {{ report.record.subsidyDays }} 天</small></strong></div>
          <div><span>异常打卡</span><strong :class="{ 'hours-anomaly': report.record.anomalyCount }">{{ report.record.anomalyCount }}<small>条</small></strong></div>
        </div>
        <WorkHoursResults :report="report" />
      </template>
    </section>
  </AppShell>
</template>

<style scoped>
.hours-back { display: flex; align-items: center; justify-content: space-between; margin-bottom: 20px; }
.hours-saved { color: #4f7960; font-size: 13px; }
.hours-detail { min-width: 0; }
.hours-record-title { font-size: 22px; line-height: 1.6; }
.hours-source { margin: 10px 0 26px; color: #75827b; font-size: 13px; line-height: 1.8; overflow-wrap: anywhere; }
.hours-stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(145px, 1fr)); gap: 16px; margin-bottom: 30px; }
.hours-stats > div { padding: 18px; background: #f5f8f3; border-radius: 9px; }
.hours-stats span { display: block; font-size: 13px; color: #6b7d73; margin-bottom: 12px; }
.hours-stats strong { font-size: 25px; font-weight: 600; overflow-wrap: anywhere; }
.hours-stats small { margin-left: 6px; font-size: 12px; font-weight: 400; color: #75827b; }
.hours-stats .hours-anomaly { color: #ac6932; }
.hours-retry { margin-top: 18px; }
@media (max-width: 600px) { .hours-stats { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; } .hours-stats > div { padding: 14px; } }
</style>
