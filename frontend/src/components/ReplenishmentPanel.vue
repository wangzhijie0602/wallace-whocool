<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { analysisSources, type AnalysisSource } from '../api/ai-history'
import { errorMessage } from '../api/errors'
import { loadBasis, previewPlan, type Basis, type Draft, type Plan } from '../api/replenishment'

const props = defineProps<{ accountId: number }>()
const sources = ref<AnalysisSource[]>([])
const page = ref(1)
const pages = ref(1)
const sale = ref('')
const basis = ref<Basis>()
const drafts = ref<Draft[]>([])
const cycle = ref(3)
const plan = ref<Plan>()
const checked = ref<string[]>([])
const busy = ref(false)
const error = ref('')
const scroller = ref<HTMLElement>()
const controller = new AbortController()
onBeforeUnmount(() => controller.abort())

const fields = [
  ['daily', '预期日耗'], ['safety', '安全库存'], ['stock', '可用现存'], ['transit', '周期内在途'], ['life', '到货剩余保质期（天）'],
] as const
const entries = computed(() => drafts.value.map((draft, index) => {
  const item = basis.value!.items[index]
  return { draft, item, pack: item.packs.find(p => p.code === draft.pack), line: plan.value?.lines[index] }
}))
const counts = computed(() => ({
  positive: plan.value?.lines.filter(line => line.packs !== null && line.packs !== '0').length,
  missing: plan.value?.lines.filter(line => line.packs === null).length,
}))

// 同一面板串行处理，切换门店或关闭时销毁草稿并终止请求。
async function request(work: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await work()
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    busy.value = false
    await nextTick()
    if (scroller.value) scroller.value.scrollTop = 0
  }
}

function list(next: number) {
  return request(async () => {
    const result = await analysisSources(props.accountId, 'sales', next, controller.signal)
    sources.value = result.items
    page.value = next
    pages.value = Math.ceil(result.total / result.size)
  })
}
void list(1)

function select(id: string) {
  return request(async () => {
    const data = await loadBasis(props.accountId, id, controller.signal)
    basis.value = data
    sale.value = id
    cycle.value = 3
    drafts.value = data.items.map(item => ({
      code: item.code, pack: item.packs.length === 1 ? item.packs[0].code : '',
      stock: '', transit: '', daily: '', safety: '0', life: '',
    }))
  })
}

function calculate(explain: boolean) {
  return request(async () => {
    plan.value = await previewPlan(props.accountId, sale.value, basis.value!.fingerprint, cycle.value,
      drafts.value, explain, controller.signal)
  })
}

function back() {
  error.value = ''
  checked.value = []
  if (plan.value) plan.value = undefined
  else {
    drafts.value = []
    basis.value = undefined
    void list(page.value)
  }
  if (scroller.value) scroller.value.scrollTop = 0
}
</script>

<template>
  <section class="planner" aria-label="智能要货建议">
    <header>
      <button v-if="basis" :disabled="busy" @click="back">{{ plan ? '‹ 修改数量' : '‹ 重选销售' }}</button>
      <strong>{{ plan ? '人工复核清单' : '智能要货建议' }}</strong>
    </header>
    <div ref="scroller" class="scroll">
      <p v-if="error" role="alert" class="warn">{{ error }}</p>
      <p v-if="busy" role="status">{{ plan ? '正在生成解读…' : '正在读取并核对数据…' }}</p>
      <template v-if="!basis">
        <p>选择有代表性的销售记录。按当前配方和含首尾的自然日估算日耗，再填写可用库存。不会自动下单。</p>
        <button v-for="source in sources" :key="source.id" class="source" :disabled="busy" @click="select(source.id)">
          <strong>{{ source.name }}</strong><span>{{ source.period }}</span>
        </button>
        <p v-if="!busy && !error && !sources.length">请先在销售页保存销售记录。</p>
        <div v-if="pages > 1 || error" class="pages">
          <button v-if="error" :disabled="busy" @click="list(page)">刷新列表</button>
          <template v-if="pages > 1">
            <button :disabled="busy || page === 1" @click="list(page - 1)">上一页</button>
            {{ page }} / {{ pages }}
            <button :disabled="busy || page >= pages" @click="list(page + 1)">下一页</button>
          </template>
        </div>
      </template>
      <template v-else>
        <p>{{ basis.period }} · {{ basis.days }} 天 · {{ drafts.length }} 种物料</p>
        <p v-if="basis.issues" class="warn">{{ basis.issues }} 行商品未匹配或配方不完整，可能遗漏物料。已停用历史日均，请手填预期日耗。</p>
        <p v-if="basis.categories" class="warn">{{ basis.categories }} 组分类直计商品未参与配方折算。</p>
        <p v-if="!drafts.length">没有可折算的物料，请核对配方或重选销售记录。</p>
        <template v-else-if="plan">
          <p class="summary">配送 {{ cycle }} 天 · 建议补货 {{ counts.positive }} 项 · 待补充 {{ counts.missing }} 项</p>
          <p v-if="plan.analysis" class="answer"><strong>AI 复核提示</strong>{{ plan.analysis }}</p>
          <p v-if="plan.notice" role="status" class="warn">{{ plan.notice }}</p>
          <p>核对到货日期、保质期和整包余量。勾选仅在本次清单有效，不会下单。</p>
          <article v-for="{ item, draft, pack, line } in entries" :key="item.code">
            <strong>{{ item.name }} · {{ item.code }}</strong>
            <template v-if="line">
              <h3>{{ line.packs === null ? '待补充' : line.packs === '0' ? '无需补货' :
                '建议 ' + line.packs + ' ' + pack?.unit + '（' + line.quantity + ' ' + item.unit + '）' }}</h3>
              <p v-if="pack">{{ pack.code }} · 每{{ pack.unit }} {{ pack.size }} {{ item.unit }}</p>
              <p>日耗 {{ draft.daily || item.daily || '未知' }} · 安全库存 {{ draft.safety || '未知' }} · 现存 {{ draft.stock || '未知' }} · 在途 {{ draft.transit || '未知' }}（{{ item.unit }}）</p>
              <p v-if="line.gap !== null">周期预期 {{ line.expected }} · 缺口 {{ line.gap }}（{{ item.unit }}）</p>
              <p v-if="draft.life">到货剩余保质期 {{ draft.life }} 天</p>
              <p v-for="warning in line.warnings" :key="warning" class="warn">{{ warning }}</p>
              <label v-if="line.packs !== null" class="check"><input v-model="checked" type="checkbox" :value="item.code">已人工复核</label>
            </template>
          </article>
        </template>
        <form v-else id="replenishment-form" @submit.prevent="calculate(false)">
          <label class="cycle">配送周期（天）<input v-model.number="cycle" :disabled="busy" type="number" min="1" max="365" required></label>
          <p>周期日耗合计 + 安全库存 − 现存 − 在途，正缺口按整包向上取整。预期日耗留空沿用历史日均，没有库存或在途请填 0。</p>
          <fieldset v-for="{ item, draft } in entries" :key="item.code" :disabled="busy">
            <legend>{{ item.name }} · {{ item.code }}（{{ item.unit }}）</legend>
            <p v-if="item.daily === null" class="warn">日均不可用，请填写预期日耗。</p>
            <p v-else>历史日均约 {{ item.daily }} {{ item.unit }}</p>
            <label v-if="item.packs.length">配送规格
              <select v-model="draft.pack">
                <option value="">请选择</option>
                <option v-for="p in item.packs" :key="p.code" :value="p.code">{{ p.code }} · {{ p.size }} {{ item.unit }}/{{ p.unit }}</option>
              </select>
            </label>
            <p v-else class="warn">缺少可换算的配送规格，本项无法试算。</p>
            <div class="inputs">
              <label v-for="[key, title] in fields" :key="key">{{ title }}
                <input v-model.trim="draft[key]" :inputmode="key === 'life' ? 'numeric' : 'decimal'"
                  :pattern="key === 'life' ? '([0-9]{1,4}|[12][0-9]{4}|3[0-5][0-9]{3}|36[0-4][0-9]{2}|36500)' : '[0-9]{1,12}([.][0-9]{1,8})?'"
                  :title="key === 'life' ? '请输入 0 至 36500 的整数' : '请输入非负数，最多 12 位整数、8 位小数'"
                  :placeholder="key === 'daily' ? item.daily ?? '待补充' : '未知'">
              </label>
            </div>
          </fieldset>
        </form>
      </template>
    </div>
    <footer v-if="basis && drafts.length">
      <template v-if="plan">
        <small>已核 {{ checked.length }} 项。解读发送前 12 项数量摘要及统计，最多扣 2 次额度，可能产生费用。</small>
        <button v-if="!plan.analysis" :disabled="busy" @click="calculate(true)">AI 解读清单</button>
      </template>
      <template v-else>
        <small>仅本地试算，不扣额度。重选、切换业务或关闭后清空。</small>
        <button form="replenishment-form" type="submit" :disabled="busy">生成复核清单</button>
      </template>
    </footer>
  </section>
</template>

<style scoped>
.planner { min-height: 0; flex: 1; display: flex; flex-direction: column; overflow-wrap: anywhere; color: #274739; }
header, .pages, .cycle, .check { display: flex; align-items: center; gap: 10px; }
header, footer { padding: 8px 20px; }
header { min-height: 44px; justify-content: space-between; }
.scroll { overflow-y: auto; min-height: 0; padding: 0 20px 12px; flex: 1; }
button, input, select { box-sizing: border-box; font: inherit; color: inherit; border-radius: 8px; background: white; min-height: 44px; }
button { border: 0; color: #11614d; cursor: pointer; font-weight: 600; }
button:disabled { opacity: .55; cursor: default; }
input, select { width: 100%; min-width: 0; border: 1px solid #bed5ca; padding: 6px 8px; font-size: 16px; }
.cycle input { width: 90px; }
label, small { color: #526c5e; }
.check { min-height: 44px; }
.check input { width: 20px; accent-color: #11614d; }
.source, fieldset, article { box-sizing: border-box; width: 100%; min-width: 0; border: 1px solid #d3e4db; border-radius: 12px; padding: 12px; margin: 12px 0; text-align: left; }
.source span, .answer strong { display: block; font-weight: 400; color: #557668; }
.source:hover { background: #edf7f1; }
.inputs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-top: 8px; }
.inputs label:last-child { grid-column: 1 / -1; }
legend { font-weight: 650; max-width: 100%; }
p { margin: 6px 0; }
h3 { color: #11614d; margin: 4px 0; }
.summary, .answer { padding: 10px; background: #edf7f1; border-radius: 10px; white-space: pre-wrap; }
.warn { color: #914815; }
footer { border-top: 1px solid #d3e4db; padding-bottom: max(12px, env(safe-area-inset-bottom)); }
footer button { width: 100%; margin-top: 6px; background: #11614d; color: white; }
@media (max-height: 600px) {
  .planner { min-height: 360px; }
}
</style>
