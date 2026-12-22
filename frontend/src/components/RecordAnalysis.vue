<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { analysisCopy } from './analysisCopy'
import AnalysisPriceReview from './AnalysisPriceReview.vue'
import InventoryAnalysisReview from './InventoryAnalysisReview.vue'
import { ElButton, ElDialog } from 'element-plus'
import type { AnalysisKind } from '../api/analysis'
import { useAnalysisRun } from '../composables/useAnalysisRun'
import { useAuthStore } from '../stores/auth'

const props = defineProps<{
  kind: AnalysisKind
  accountId: number
  record: { id: string; version: number; name: string }
  disabled?: boolean
}>()
const auth = useAuthStore()
const inventory = computed(() => props.kind === 'inventory')
const allowed = computed(() => auth.can('ai:use') && auth.can(`${props.kind}:access`))
const copy = computed(() => analysisCopy[props.kind])
const open = ref(false)
const run = useAnalysisRun()
const { loading, error, report, stop } = run

function reset() {
  run.reset()
  open.value = false
}

// 撤权或切换用户、门店和记录时立即丢弃旧结果，避免迟到响应覆盖当前分析。
watch([allowed, () => auth.user?.id, () => props.accountId, () => props.kind, () => props.record.id, () => props.record.version,
  () => props.disabled], reset, { flush: 'sync' })

function generate() {
  if (allowed.value && !props.disabled) void run.generate(props.kind, props.accountId, props.record)
}
</script>

<template>
  <ElButton v-if="allowed" class="analysis-trigger" type="primary" plain :disabled="disabled"
    :title="disabled && inventory ? '等待台账保存成功后再分析' : copy.title" @click="open = true">
    AI 分析
  </ElButton>
  <ElDialog v-if="allowed" v-model="open" :title="copy.title" width="min(620px, 94vw)" append-to-body align-center
    destroy-on-close :close-on-click-modal="false" class="record-analysis" @close="reset">
    <div class="analysis-body" :aria-busy="loading">
      <p class="record">{{ record.name }}<template v-if="report"> · {{ report.facts.period }}</template></p>
      <template v-if="!report">
        <h3>{{ copy.question }}</h3>
        <p>{{ copy.scope }}</p>
        <p class="privacy">点击开始后，如已配置 DeepSeek，将向其发送日期、{{ kind === 'sales' ? '商品名称' : '物料名称、单位' }}和数量统计。不会发送账号、价格、备注或原始单据。分析只读。核对统计口径时会再请求一次模型，每次生成或追问最多扣 2 次额度。统计摘要和问答在本系统保存，最后一次分析或追问后保留 30 天。</p>
      </template>
      <template v-else>
        <dl class="metrics">
          <div v-for="item in report.facts.metrics" :key="item.label">
            <dt>{{ item.label }}</dt><dd>{{ item.value }}</dd>
          </div>
        </dl>
        <section v-if="report.analysis" class="insights">
          <h3>DeepSeek 解读</h3>
          <p>{{ report.analysis }}</p>
          <small>AI 生成，仅供参考，请结合原始记录核实。</small>
        </section>
        <p v-if="report.notice" role="status" class="privacy">{{ report.notice }}</p>
        <InventoryAnalysisReview v-if="inventory" :review="report.facts.review" :amounts="report.amountReview" />
        <AnalysisPriceReview v-if="kind === 'scrap' || kind === 'demand'" :kind="kind" :amounts="report.amountReview" />
        <section v-if="report.facts.details.length">
          <h3>{{ copy.details }}</h3>
          <p v-if="kind === 'marinade'">按当前配方折算，日均仅计有销售的日期。</p>
          <ul><li v-for="(line, index) in report.facts.details" :key="index">{{ line }}</li></ul>
        </section>
      </template>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <p v-if="loading" role="status">{{ report?.analysis ? '正在生成解读…' : '正在分析已保存的数据…' }}</p>
    </div>
    <template #footer>
      <ElButton v-if="loading" @click="stop">停止生成</ElButton>
      <ElButton v-else @click="reset">关闭</ElButton>
      <ElButton v-if="!loading && (!report || report.retryable || report.analysis)" type="primary" @click="generate">
        {{ report?.analysis ? '追问核对步骤' : report || error ? '重试' : '开始分析' }}
      </ElButton>
    </template>
  </ElDialog>
</template>

<style scoped>
.analysis-trigger { margin-left: 0; }
.analysis-body { max-height: min(64dvh, 640px); overflow-y: auto; overflow-wrap: anywhere; line-height: 1.7; color: #31483e; }
.record, small { color: #587065; }
p, h3, ul, dl, dd { margin: 0; }
h3 { margin: 14px 0 6px; font-size: 16px; color: #193f30; }
.privacy, .insights { padding: 14px; margin-top: 14px; background: #f2f7f4; border-radius: 12px; }
.insights h3 { margin-top: 0; }
.insights p { white-space: pre-wrap; margin-bottom: 8px; }
.metrics { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; margin-top: 12px; }
.metrics div { background: #edf5f0; padding: 10px 12px; border-radius: 10px; }
.metrics dt { font-size: 13px; }
.metrics dd { color: #146346; font-size: 22px; font-weight: 650; line-height: 1.35; }
ul { list-style: none; padding: 0; }
li { padding: 9px 0; border-bottom: 1px solid #e1ebe5; }
.error { color: #ac362e; margin-top: 12px; }
@media (max-width: 760px) {
  .metrics { grid-template-columns: repeat(2, 1fr); }
  .analysis-trigger, :global(.record-analysis .el-button) { min-height: 44px; }
  .analysis-body { max-height: calc(100dvh - 180px); }
}
</style>
