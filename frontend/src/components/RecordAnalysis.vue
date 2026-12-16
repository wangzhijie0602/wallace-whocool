<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElButton, ElDialog } from 'element-plus'
import { analyzeRecord, type AnalysisKind, type AnalysisReport } from '../api/analysis'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'

const props = defineProps<{
  kind: AnalysisKind
  accountId: number
  record: { id: string; version: number; name: string }
  disabled?: boolean
}>()
const auth = useAuthStore()
const inventory = computed(() => props.kind === 'inventory')
const allowed = computed(() => auth.can('ai:use') && auth.can(inventory.value ? 'inventory:access' : 'marinade:access'))
const title = computed(() => inventory.value ? '盘点差异分析' : '腌制消耗分析')
const open = ref(false)
const loading = ref(false)
const error = ref('')
const report = ref<AnalysisReport>()
let pending: AbortController | undefined

function stop() {
  pending?.abort()
  pending = undefined
  loading.value = false
  if (report.value) {
    report.value = { ...report.value, analysis: '', notice: '已停止生成，未完成的解读不会用于追问。', retryable: true }
  } else {
    error.value = '已停止生成。'
  }
}

function reset() {
  pending?.abort()
  pending = undefined
  loading.value = false
  report.value = undefined
  error.value = ''
  open.value = false
}

// 撤权或切换用户、门店和记录时立即丢弃旧结果，避免迟到响应覆盖当前分析。
watch([allowed, () => auth.user?.id, () => props.accountId, () => props.kind, () => props.record.id, () => props.record.version,
  () => props.disabled], reset, { flush: 'sync' })
onBeforeUnmount(reset)

async function generate() {
  if (!allowed.value || props.disabled || pending) return
  const controller = new AbortController()
  const previous = report.value
  pending = controller
  loading.value = true
  error.value = ''
  try {
    const data = await analyzeRecord(props.kind, props.accountId, props.record.id, props.record.version,
      controller.signal, partial => {
        if (pending === controller) report.value = partial
      }, previous?.conversationId)
    if (pending === controller) report.value = data
  } catch (cause) {
    if (pending === controller) {
      if (report.value && report.value !== previous) {
        report.value = { ...report.value, analysis: '', notice: '分析连接已中断，请重试。', retryable: true }
      } else error.value = errorMessage(cause)
    }
  } finally {
    if (pending === controller) {
      pending = undefined
      loading.value = false
    }
  }
}
</script>

<template>
  <ElButton v-if="allowed" class="analysis-trigger" type="primary" plain :disabled="disabled"
    :title="disabled && inventory ? '等待台账保存成功后再分析' : title" @click="open = true">
    AI 分析
  </ElButton>
  <ElDialog v-if="allowed" v-model="open" :title="title" width="min(620px, 94vw)" append-to-body align-center
    destroy-on-close :close-on-click-modal="false" class="record-analysis" @close="reset">
    <div class="analysis-body" :aria-busy="loading">
      <p class="record">{{ record.name }}<template v-if="report"> · {{ report.facts.period }}</template></p>
      <template v-if="!report">
        <h3>{{ inventory ? '哪些物料值得优先复核？' : '哪些品类的消耗波动值得关注？' }}</h3>
        <p v-if="inventory">按已保存的台账统计调整后差异，列出正、负差异各前 5 行，并标出无法计算的行数。</p>
        <p v-else>按当前配方折算每日理论消耗，查看各品类的日均、峰值和负值天数。无销售记录的日期不计入日均。</p>
        <p class="privacy">点击开始后，如已配置 DeepSeek，将向其发送日期、物料名称、单位和数量统计。不会发送账号、价格、备注或原始单据。分析不会修改记录。统计摘要和问答在本系统保存，最后一次分析或追问后保留 30 天。</p>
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
        <section v-if="report.facts.details.length">
          <h3>{{ inventory ? '调整后差异明细' : '理论消耗明细' }}</h3>
          <p v-if="!inventory">按当前配方折算，日均仅计有销售的日期。</p>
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
