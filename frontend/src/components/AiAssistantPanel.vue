<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, ref } from 'vue'
import { analysisCopy } from './analysisCopy'
import AnalysisPriceReview from './AnalysisPriceReview.vue'
import InventoryAnalysisReview from './InventoryAnalysisReview.vue'
import { ElButton } from 'element-plus'
import type { AnalysisKind } from '../api/analysis'
import {
  analysisSources, listConversations, readConversation, deleteConversation,
  type AnalysisSource, type Conversation, type ConversationDetail, type TurnStatus,
} from '../api/ai-history'
import { errorMessage } from '../api/errors'
import { useAnalysisRun } from '../composables/useAnalysisRun'

const ForecastPanel = defineAsyncComponent(() => import('./MarinadeForecastPanel.vue'))
const forecasting = ref(false)
const props = defineProps<{ accountId: number; kind: AnalysisKind }>()
const inventory = computed(() => props.kind === 'inventory')
const copy = computed(() => analysisCopy[props.kind])
const statusNames: Record<TurnStatus, string> = {
  SUCCEEDED: '已完成', CANCELLED: '已停止', FAILED: '未完成', LOCAL: '本地统计', RUNNING: '生成中',
}
const run = useAnalysisRun()
const { loading, report, error: runError } = run
const history = ref(false)
const sources = ref<AnalysisSource[]>([])
const sessions = ref<Conversation[]>([])
const selected = ref<AnalysisSource>()
const session = ref<Conversation>()
const detail = ref<ConversationDetail>()
const listPage = ref(1)
const page = ref(1)
const pages = ref(1)
const busy = ref(false)
const error = ref('')
const confirming = ref(false)
const content = ref<HTMLElement>()
const facts = computed(() => report.value?.facts ?? detail.value?.facts)
const latest = computed(() => detail.value?.messages.items[0]?.status)
const action = computed(() => {
  if (runError.value || report.value?.retryable) return '重试'
  if (report.value) return report.value.analysis ? '追问核对步骤' : ''
  if (!session.value) return '开始分析'
  if (page.value !== 1 || !detail.value || latest.value === 'RUNNING') return ''
  return latest.value === 'SUCCEEDED' ? '追问核对步骤' : '重试'
})
const time = (value: string) => new Date(value).toLocaleString('zh-CN', { hour12: false, timeZone: 'Asia/Shanghai' })
let pending: AbortController | undefined
onBeforeUnmount(() => pending?.abort())

// 列表、详情和删除共享请求生命周期。旧响应不能改写切换后的页面。
async function request(work: (signal: AbortSignal) => Promise<void>) {
  pending?.abort()
  const controller = new AbortController()
  pending = controller
  busy.value = true
  error.value = ''
  try {
    await work(controller.signal)
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (pending === controller) {
      pending = undefined
      busy.value = false
    }
  }
}

function browse(showHistory: boolean, target = 1) {
  run.reset()
  selected.value = undefined
  session.value = undefined
  detail.value = undefined
  confirming.value = false
  history.value = showHistory
  listPage.value = target
  page.value = target
  void request(async signal => {
    if (showHistory) {
      const data = await listConversations(props.accountId, props.kind, target, signal)
      if (signal.aborted) return
      sessions.value = data.items
      pages.value = Math.ceil(data.total / data.size)
    } else {
      const data = await analysisSources(props.accountId, props.kind, target, signal)
      if (signal.aborted) return
      sources.value = data.items
      pages.value = Math.ceil(data.total / (data.size || 10))
    }
  })
}

function read(item: Conversation, target = 1) {
  run.reset()
  session.value = item
  selected.value = { id: item.recordId, version: item.version, period: item.period, name: item.topic }
  detail.value = undefined
  page.value = target
  confirming.value = false
  void request(async signal => {
    const data = await readConversation(props.accountId, props.kind, item.id, target, signal)
    if (signal.aborted) return
    detail.value = data
    pages.value = Math.ceil(data.messages.total / data.messages.size)
  })
}

function remove() {
  const id = session.value?.id
  if (!id || loading.value || busy.value) return
  confirming.value = false
  void request(async signal => {
    await deleteConversation(props.accountId, props.kind, id, signal)
    if (!signal.aborted) browse(true, sessions.value.length === 1 ? Math.max(1, listPage.value - 1) : listPage.value)
  })
}

function changePage(target: number) {
  if (session.value) read(session.value, target)
  else browse(history.value, target)
}

function generate() {
  if (!selected.value || busy.value || !action.value) return
  content.value?.scrollTo({ top: 0 })
  void run.generate(props.kind, props.accountId, selected.value, session.value?.id)
}

browse(false)
</script>

<template>
  <ForecastPanel v-if="forecasting && selected" :account-id="accountId" :source="selected" @back="forecasting = false" />
  <section v-else class="panel" aria-label="助手工作区">
    <div class="toolbar">
      <template v-if="selected">
        <button type="button" class="link" @click="browse(history, listPage)">‹ 返回{{ history ? '历史会话' : '记录列表' }}</button>
        <button v-if="kind === 'marinade' && !session && !loading && !report" class="link" type="button"
          @click="forecasting = true">次日预测 ›</button>
        <button v-else-if="session && !busy && !loading" type="button" class="link danger" @click="confirming = true">删除会话</button>
        <button v-else-if="report && !loading" type="button" class="link" @click="browse(true)">历史会话</button>
      </template>
      <template v-else>
        <h3>{{ history ? '历史会话' : '新分析' }}</h3>
        <button type="button" class="link" @click="browse(!history)">{{ history ? '新分析' : '历史会话' }} ›</button>
      </template>
    </div>
    <div ref="content" :key="(selected?.id ?? 'list') + page + history" class="content" :aria-busy="busy">
      <div v-if="confirming" class="confirm" role="alert">
        删除此会话的全部问答？原始记录会保留，删除后无法恢复。
        <div><ElButton @click="confirming = false">取消</ElButton><ElButton type="danger" @click="remove">确认删除</ElButton></div>
      </div>
      <p v-if="busy" role="status">正在处理…</p>
      <div v-else-if="error" role="alert" class="danger">
        {{ error }} <button type="button" class="link" @click="changePage(page)">重新加载</button>
      </div>
      <template v-else-if="!selected">
        <template v-if="!history">
          <div class="suggestion">
            <small>推荐问题</small>
            <h3>{{ copy.question }}</h3>
            <p>{{ copy.intro }}</p>
          </div>
          <h4>选择一份已保存的{{ copy.source }}</h4>
          <button v-for="source in sources" :key="source.id" type="button" class="row" @click="selected = source">
            <span><strong>{{ source.name }}</strong><small>{{ source.period }}</small></span><span aria-hidden="true">›</span>
          </button>
          <p v-if="!sources.length" class="empty">该门店暂无{{ copy.empty }}</p>
        </template>
        <template v-else>
          <p class="hint">按最近活动排序 · 仅保留最近 30 天内有更新的会话</p>
          <button v-for="item in sessions" :key="item.id" type="button" class="row" @click="read(item)">
            <span><strong>{{ item.period }}</strong><small>{{ time(item.updatedAt) }} · {{ statusNames[item.status] }}</small></span>
            <span aria-hidden="true">›</span>
          </button>
          <p v-if="!sessions.length" class="empty">当前门店在此业务下暂无会话。</p>
        </template>
      </template>
      <template v-else>
        <h3>{{ selected.name }}</h3>
        <p class="hint">{{ selected.period }} · 已保存版本 {{ selected.version }}</p>
        <p v-if="!session && !report?.analysis" class="question">{{ copy.question }}</p>
        <template v-if="!session && !report">
          <p v-if="inventory">对比同店本期和前两个月的已保存台账。金额仅向有单价权限的用户展示，不发送给模型。</p>
          <p v-else-if="kind === 'scrap' || kind === 'demand' || kind === 'correlation'">{{ copy.scope }}</p>
          <p v-else-if="kind === 'sales'">{{ copy.scope }}发送的摘要包含商品名称和数量统计。</p>
          <p v-else>仅分析这份已保存的腌制记录，不会修改数据或重新同步。</p>
        </template>
        <p v-if="loading" role="status">正在生成解读…</p>
        <div v-if="report?.analysis" class="answer"><small>DeepSeek 解读</small><p>{{ report.analysis }}</p></div>
        <p v-if="report?.notice" class="notice" role="status">{{ report.notice }}</p>
        <p v-if="runError" role="alert" class="danger">{{ runError }}</p>
        <template v-if="detail">
          <button v-if="!loading && page === 1 && (latest === 'RUNNING' || report)" type="button" class="link"
            @click="changePage(1)">刷新会话</button>
          <h4>历史问答 · 最新在前</h4>
          <article v-for="(turn, index) in detail.messages.items" :key="index">
            <p class="question">{{ turn.question }}</p>
            <div class="answer"><small>{{ statusNames[turn.status] }} · {{ time(turn.createdAt) }}</small>
              <p>{{ turn.answer || '正在生成，请稍后刷新会话。' }}</p>
            </div>
          </article>
        </template>
        <InventoryAnalysisReview v-if="inventory && facts" :review="facts.review" :amounts="report?.amountReview" />
        <AnalysisPriceReview v-if="kind === 'scrap' || kind === 'demand'" :kind="kind" :amounts="report?.amountReview" />
        <details v-if="facts" :open="!session">
          <summary>本地统计</summary>
          <p v-for="metric in facts.metrics" :key="metric.label">{{ metric.label }} · {{ metric.value }}</p>
          <p v-for="(line, index) in facts.details" :key="index">{{ line }}</p>
        </details>
      </template>
      <div v-if="!busy && !error && !loading && pages > 1 && (!selected || session)" class="pages">
        <ElButton :disabled="page === 1" @click="changePage(page - 1)">上一页</ElButton>
        <span>{{ page }} / {{ pages }}</span>
        <ElButton :disabled="page >= pages" @click="changePage(page + 1)">下一页</ElButton>
      </div>
    </div>
    <footer v-if="selected && !busy && !error && !confirming && (loading || action)">
      <small>启用 DeepSeek 后会发送统计摘要和相关问答。每次生成或追问最多扣 2 次额度（含工具核对），可能产生费用。会话保留 30 天，请人工核实。</small>
      <ElButton v-if="loading" @click="run.stop">停止生成</ElButton>
      <ElButton v-else type="primary" @click="generate">{{ action }}</ElButton>
    </footer>
  </section>
</template>

<style scoped>
.panel { flex: 1; min-height: 0; display: flex; flex-direction: column; background: #fbfcfb; overflow-wrap: anywhere; }
.toolbar, .pages { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.toolbar { padding: 6px 20px; }
.content { flex: 1; min-height: 0; padding: 0 20px 16px; overflow-y: auto; overscroll-behavior: contain; }
button { font: inherit; cursor: pointer; }
.link { padding: 0; border: none; background: none; color: #126249; font-weight: 600; min-height: 44px; }
.link:hover { text-decoration: underline; }
h3, h4, p { margin: 0; }
h3 { font-size: 17px; letter-spacing: .01em; }
h4 { margin: 18px 0 6px; font-weight: 600; }
p + p, small + p { margin-top: 5px; }
.hint, small, .empty { color: #526b60; }
small { font-size: 13px; display: block; }
.empty { padding: 26px 0; text-align: center; }
.suggestion { padding: 18px; background: linear-gradient(115deg,#e3f3eb,#f1f6ec); border: 1px solid #d3e8dc; border-radius: 14px; }
.suggestion small { color: #19654e; font-weight: 600; }
.suggestion h3 { color: #154f3c; margin: 5px 0; }
.suggestion p { color: #405f51; }
.row { display: flex; align-items: center; justify-content: space-between; width: 100%; gap: 14px; padding: 14px 4px; background: transparent; border: 0; border-bottom: 1px solid #dfe8e2; text-align: left; color: inherit; }
.row:hover { background: #eef6f1; }
.row strong { display: block; font-size: 15px; font-weight: 600; }
.row span:last-child { color: #507869; font-size: 22px; }
.pages { margin-top: 18px; }
.question, .answer, .notice, .confirm { margin: 14px 0; padding: 12px 14px; border-radius: 12px; }
.question { margin-left: auto; width: fit-content; max-width: 90%; color: #164a37; background: #dff0e6; border-bottom-right-radius: 3px; }
.answer, .notice { background: white; border: 1px solid #dce6df; white-space: pre-wrap; }
.answer { border-bottom-left-radius: 3px; }
.danger { color: #a63228; }
.confirm { background: #fdf1eb; }
.confirm div { display: flex; justify-content: flex-end; margin-top: 10px; }
details { border-top: 1px solid #dce6df; margin-top: 16px; color: #465e52; }
summary { padding: 12px 0; cursor: pointer; color: #214735; font-weight: 600; }
footer { background: #fff; border-top: 1px solid #e1ebe5; padding: 12px 20px max(16px, env(safe-area-inset-bottom)); }
footer .el-button--primary { --el-button-bg-color: #25675a; --el-button-border-color: #25675a; --el-button-hover-bg-color: #195449; --el-button-hover-border-color: #195449; }
footer .el-button { width: 100%; margin-top: 10px; min-height: 44px; }
@media (max-width: 760px) { .el-button { min-height: 44px; } }
@media (max-height: 550px) { .panel { overflow: auto; flex: none; } .content { overflow: visible; } }
</style>
