<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import type { AnalysisSource } from '../api/ai-history'
import { errorMessage } from '../api/errors'
import { forecastMarinade, type MarinadeForecast } from '../api/marinade'

const props = defineProps<{ accountId: number; source: AnalysisSource }>()
const emit = defineEmits<{ back: [] }>()
const plan = ref<MarinadeForecast>()
const drafts = ref<Record<string, { stock: string; demand: string }>>({})
const busy = ref(false)
const reviewing = ref(false)
const error = ref('')
const scroll = ref<HTMLElement>()
const controller = new AbortController()
onBeforeUnmount(() => controller.abort())

const target = computed(() => plan.value && new Date(plan.value.target + 'T00:00:00Z')
  .toLocaleDateString('zh-CN', { timeZone: 'UTC', weekday: 'long' }))
const remaining = computed(() => plan.value?.lines.filter(line => line.suggestion === null).length)

async function calculate(explain = false) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  const inputs = Object.fromEntries(Object.entries(drafts.value).map(([name, draft]) =>
    [name, { demand: draft.demand || null, stock: draft.stock || null }]))
  try {
    const data = await forecastMarinade(props.accountId, props.source.id, props.source.version,
      controller.signal, plan.value?.fingerprint, inputs, explain)
    if (controller.signal.aborted) return
    if (!plan.value) {
      drafts.value = Object.fromEntries(data.lines.map(line => [line.name, { demand: '', stock: '' }]))
    } else {
      reviewing.value = true
    }
    plan.value = data
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    busy.value = false
    await nextTick()
    scroll.value?.scrollTo({ top: 0 })
  }
}

function edit() {
  // 清单只对应上次提交的输入，编辑时不继续展示旧解读和建议。
  reviewing.value = false
  error.value = ''
  scroll.value?.scrollTo({ top: 0 })
}

void calculate()
</script>

<template>
  <section class="forecast" aria-label="次日腌制预测">
    <header>
      <button class="back" type="button" @click="emit('back')">‹ 返回腌制分析</button>
      <strong>次日腌制预测</strong>
    </header>
    <div ref="scroll" class="scroll">
      <p v-if="error" role="alert" class="warn">{{ error }}</p>
      <p v-if="busy" role="status">{{ reviewing ? '正在解读预测…' : '正在核对记录…' }}</p>
      <button v-if="!plan && !busy" type="button" @click="calculate()">重试</button>
      <template v-if="plan">
        <div class="summary">
          <strong>预测 {{ plan.target }} · {{ target }}</strong>
          <p>依据 {{ source.period }} 的理论消耗</p>
          <p v-if="reviewing">共 {{ plan.lines.length }} 项 · 待补充 {{ remaining }} 项</p>
          <p v-else>填写目标日仍可用的已腌制库存，没有请填 0。可手填需求覆盖预测。</p>
        </div>
        <p v-if="plan.incompleteDays || plan.issueDays" class="warn">
          近 56 天记录中，{{ plan.incompleteDays }} 天缺销售或未结束，{{ plan.issueDays }} 天配方或单位待核，已排除。
        </p>
        <details>
          <summary>预测与回测依据</summary>
          <p>近 7 天和近 4 周同星期分别取日均，需至少 5 天和 3 个同星期样本。零消耗有效，负数跳过。样本不足可手填需求或改选更完整的记录。</p>
          <p>对截至记录结束日的最近 28 天逐日回测，只用当日之前的记录。平均绝对误差越小越好，少于 3 次或误差相同取两项均值。</p>
          <p>建议新增 = 采用需求 − 可用库存，最低为 0。包向上取至 0.1，个和对向上取整。仅供人工复核。</p>
        </details>
        <template v-if="reviewing">
          <p v-if="plan.analysis" class="answer">{{ plan.analysis }}</p>
          <p v-if="plan.notice" role="status" class="warn">{{ plan.notice }}</p>
        </template>
        <form id="marinade-forecast" @submit.prevent="calculate()">
          <article v-for="line in plan.lines" :key="line.name" :aria-label="line.name">
            <h3>{{ line.name }}（{{ line.unit }}）</h3>
            <p class="result" v-if="reviewing && line.suggestion !== null">建议新增 {{ line.suggestion }} {{ line.unit }}</p>
            <p v-if="reviewing">{{ drafts[line.name].demand ? '采用手填需求' : '采用需求' }} {{ line.demand ?? '待补充' }} · 可用库存 {{ line.stock ?? '待补充' }}</p>
            <p v-if="reviewing && line.suggestion === null" class="warn">请补充{{ line.demand === null ? '需求' : '' }}{{ line.demand === null && line.stock === null ? '和' : '' }}{{ line.stock === null ? '库存' : '' }}后再试算。</p>
            <p :class="{ warn: line.prediction === null }">预测 {{ line.prediction ?? '—' }} · {{ reviewing && line.prediction === null ? '样本不足' : line.method }}</p>
            <div class="baselines">
              <div>近 7 天 · {{ line.recent.count }}/7<strong>{{ line.recent.average ?? '—' }}</strong></div>
              <div>同星期 · {{ line.weekday.count }}/4<strong>{{ line.weekday.average ?? '—' }}</strong></div>
            </div>
            <p class="muted">回测 {{ line.tests }} 天<span v-if="line.tests"> · 平均绝对误差（近 7 天 / 同星期）{{ line.recent.error }} / {{ line.weekday.error }}</span></p>
            <div v-if="!reviewing" class="inputs">
              <label>手填需求
                <input v-model.trim="drafts[line.name].demand" inputmode="decimal" pattern="[0-9]{1,10}([.][0-9]{1,2})?"
                  :disabled="busy" :placeholder="line.prediction ?? '待补充'" title="非负数，最多 10 位整数、2 位小数">
              </label>
              <label>可用库存
                <input v-model.trim="drafts[line.name].stock" inputmode="decimal" pattern="[0-9]{1,10}([.][0-9]{1,2})?"
                  :disabled="busy" placeholder="未知" title="非负数，最多 10 位整数、2 位小数">
              </label>
            </div>
          </article>
        </form>
      </template>
    </div>
    <footer v-if="plan">
      <template v-if="reviewing">
        <small v-if="!plan.analysis">解读会发送预测、库存和建议摘要，最多扣 2 次额度，可能产生费用。</small>
        <div class="actions">
          <button type="button" :disabled="busy" @click="edit">修改数量</button>
          <button v-if="!plan.analysis" type="button" class="primary" :disabled="busy" @click="calculate(true)">AI 解读预测</button>
        </div>
      </template>
      <template v-else>
        <small>试算不扣额度，退出预测后清空手填数量。</small>
        <button class="primary" type="submit" form="marinade-forecast" :disabled="busy">扣减库存并试算</button>
      </template>
    </footer>
  </section>
</template>

<style scoped>
.forecast { display: flex; flex-direction: column; flex: 1; min-height: 0; overflow-wrap: anywhere; color: #274739; }
header, .actions { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
header, footer { padding: 6px 20px; }
.scroll { overflow-y: auto; min-height: 0; flex: 1; padding: 0 20px 14px; }
button, input { min-height: 44px; font: inherit; color: inherit; border: 1px solid #c6dbd1; background: white; border-radius: 8px; }
button, summary { cursor: pointer; font-weight: 600; color: #126249; }
button:disabled { opacity: .55; cursor: default; }
.back { padding: 0; border: 0; }
.summary, .answer { padding: 12px; background: #eaf6f0; border-radius: 12px; white-space: pre-wrap; }
.summary strong, h3 { font-size: 16px; }
p, h3 { margin: 4px 0; }
summary { line-height: 44px; }
article { border: 1px solid #d8e5de; padding: 10px 12px; border-radius: 12px; margin-bottom: 12px; }
.baselines, .inputs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-top: 8px; }
.baselines div { background: #f2f6f4; padding: 6px 8px; border-radius: 8px; }
.baselines strong { display: block; font-size: 16px; }
input { scroll-margin-block: 24px; width: 100%; box-sizing: border-box; padding: 0 8px; font-size: 16px; }
.warn { color: #904515; }
.result { color: #126249; font-size: 17px; font-weight: 650; }
.muted, small { color: #526b60; font-size: 13px; }
footer { border-top: 1px solid #d8e5de; padding-bottom: max(12px, env(safe-area-inset-bottom)); }
footer button { width: 100%; margin-top: 6px; }
.primary { color: white; background: #11614d; }
@media (max-height: 600px) { .forecast { min-height: 380px; } }
</style>
