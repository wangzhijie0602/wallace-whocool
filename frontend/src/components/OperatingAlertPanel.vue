<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { errorMessage } from '../api/errors'
import { explainAlert, scanAlerts, updateAlert, type AlertSection, type OperatingAlert } from '../api/operating-alerts'

const props = defineProps<{ accountId: number }>()
const sections = ref<AlertSection[]>([])
const answers = ref<Record<string, string>>({})
const busy = ref('')
const error = ref('')
const controller = new AbortController()
const states = { ACTIVE: '待核查', RECOVERED: '已恢复', DISMISSED: '已标误报' }
const active = computed(() => sections.value.reduce((n, s) => n + s.alerts.filter(a => a.state === 'ACTIVE').length, 0))

async function run(action: string, task: () => Promise<void>) {
  if (busy.value) return
  busy.value = action
  error.value = ''
  try {
    await task()
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    busy.value = ''
  }
}

async function scan() {
  answers.value = {}
  sections.value = []
  sections.value = await scanAlerts(props.accountId, controller.signal)
}

function feedback(alert: OperatingAlert) {
  return run('反馈', async () => {
    await updateAlert(props.accountId, alert, alert.state === 'ACTIVE', controller.signal)
    await scan()
  })
}

function explain(alert: OperatingAlert) {
  return run(alert.id, async () => {
    const result = await explainAlert(props.accountId, alert, controller.signal)
    answers.value[alert.id] = [result.analysis, result.notice].filter(Boolean).join('\n')
  })
}

onMounted(() => run('扫描', scan))
onBeforeUnmount(() => controller.abort())
</script>

<template>
  <section class="alerts" aria-label="经营异常预警">
    <div class="bar">
      <strong aria-live="polite">{{ busy === '扫描' ? '正在核查…' : `待核查 ${active} 项` }}</strong>
      <button :disabled="!!busy" @click="run('扫描', scan)">重新扫描</button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <div class="scroll">
      <p>按上海时间取昨日及以前的记录。对比最近 4 份等长、不重叠的历史，至少需 3 份。盘点每月取一份。</p>
      <p>扫描不消耗额度，点击 AI 解读会使用调用额度。</p>
      <section v-for="group in sections" :key="group.module" class="group">
        <h3>{{ group.title }}</h3>
        <p>{{ group.rule }}</p>
        <p v-if="group.latest">截至 {{ group.latest }} · 历史 {{ group.samples }} 份 · 可比 {{ group.comparable }}/{{ group.currentItems }} 项</p>
        <p v-if="!group.comparable">可比资料不足，无法判断本期异常。</p>
        <p v-else-if="!group.alerts.length">可比项均未触发预警。</p>
        <article v-for="a in group.alerts" :key="a.id" :class="{ pending: a.state === 'ACTIVE' }">
          <strong>{{ states[a.state] }} · {{ a.evidence.name }} {{ a.evidence.code }}</strong>
          <p v-if="!a.fresh" class="warning">本期未复核，以下为上次记录，不能据此判断恢复。</p>
          <p v-if="a.evidence.baseline != null" class="values">
            {{ a.direction === 'HIGH' ? '偏高' : a.direction === 'LOW' ? '偏低' : '正常' }}
            {{ a.evidence.current.value }}{{ a.evidence.unit }} · 中位数 {{ a.evidence.baseline }}{{ a.evidence.unit }}
          </p>
          <p>首次触发 {{ a.firstDay }}</p>
          <p v-if="a.state !== 'RECOVERED'">{{ a.check }}</p>
          <details>
            <summary>核查来源（本期及 {{ a.evidence.history.length }} 份历史）</summary>
            <div v-for="(s, index) in [a.evidence.current, ...a.evidence.history]" :key="s.id" class="source">
              {{ index ? '历史' : '本期' }} {{ s.start }}{{ s.start === s.end ? '' : ' 至 ' + s.end }}
              <b v-if="s.value != null">{{ s.value }}{{ a.evidence.unit }}</b>
              <p>记录 {{ s.id }}</p>
              <p v-if="s.salesId">同期销售 {{ s.salesId }}</p>
            </div>
          </details>
          <div v-if="a.state !== 'RECOVERED'" class="actions">
            <button v-if="a.state === 'ACTIVE' && a.fresh" :disabled="!!busy" @click="explain(a)">
              {{ busy === a.id ? '解读中…' : 'AI 解读' }}
            </button>
            <button :disabled="!!busy" @click="feedback(a)">{{ a.state === 'ACTIVE' ? '标记误报' : '撤销误报' }}</button>
          </div>
          <p v-if="answers[a.id]" class="answer">{{ answers[a.id] }}</p>
        </article>
      </section>
    </div>
  </section>
</template>

<style scoped>
.alerts { padding: 0 20px; display: flex; flex-direction: column; flex: 1; min-height: 0; color: #294b3f; font-size: 14px; line-height: 1.6; overflow-wrap: anywhere; }
.scroll { overflow-y: auto; padding: 2px 4px 24px 0; }
.bar, .actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.bar { justify-content: space-between; padding: 8px 0; }
button { min-height: 44px; padding: 0 12px; cursor: pointer; border: 1px solid #bdd8cd; background: white; color: #0b6047; border-radius: 8px; font: inherit; }
button:disabled { opacity: .6; cursor: wait; }
.bar button { color: white; background: #11614d; }
p { margin: 4px 0; color: #52695e; }
.group { border-top: 1px solid #dde8e3; margin-top: 14px; }
h3 { margin: 12px 0 2px; font-size: 16px; }
article { padding: 12px; margin-top: 10px; border-radius: 10px; background: #f2f7f4; }
.pending { background: #fff7e9; }
.pending strong, .warning, [role=alert] { color: #934415; }
.values { font-weight: 650; color: #213e34; }
summary { cursor: pointer; color: #11614d; line-height: 44px; }
.source { border-top: 1px solid #d9dfdb; padding: 6px 0; font-size: 13px; }
.answer { white-space: pre-wrap; margin-top: 12px; }
@media (max-width: 480px) { .alerts { padding: 0 14px; } }
@media (max-height: 600px) { .alerts { min-height: 360px; } }
</style>
