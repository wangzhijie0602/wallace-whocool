<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useAuthStore } from '../stores/auth'
import type { ManyibaoAccount } from '../api/manyibao'
import { compareStores, type StoreComparison } from '../api/store-comparison'
import { errorMessage } from '../api/errors'

const props = defineProps<{ accountId: number; accounts: ManyibaoAccount[] }>()
const auth = useAuthStore()
const options = computed(() => [
  { id: 'sales', title: '净销量', allow: auth.can('sales:access'), note: '含退货。全店合计与单品分别比较，按商品编码归并。' },
  { id: 'scrap', title: '报废率', allow: auth.can('scrap:access') && auth.can('sales:access'),
    note: '审批通过的报废数量除以同期销售按当前配方折算的耗用量。差值为百分点。' },
  { id: 'inventory', title: '盘点差异', allow: auth.can('inventory:access'), note: '按盘点日比较调整后差异 N 的绝对值，已包含报废。' },
  { id: 'demand', title: '标准进价', allow: auth.can('demand:access') && auth.can('goods:price:view'),
    note: '配送金额除以标准数量，排除混合规格与无效价格。仅本地核对，不调用模型。' },
].filter(o => o.allow))
const metric = ref(options.value[0]!.id)
const yesterday = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(Date.now() - 86400000)
const start = ref(yesterday)
const end = ref(yesterday)
const selected = ref([props.accountId])
const single = computed(() => metric.value === 'inventory')
const names = computed(() => selected.value.map(id => props.accounts.find(a => a.id === id)!))
const label = (a: ManyibaoAccount) => [a.storeName || a.remark, a.username].filter(Boolean).join(' · ')
const result = shallowRef<StoreComparison>()
const error = ref('')
const busy = ref(false)
const limit = ref(10)
const expanded = ref(true)
let active: AbortController | undefined

// 来源变化立即丢弃上次报告，包括已显示的价格。旧请求完成时也不能写回。
function clear() {
  active?.abort()
  busy.value = false
  result.value = undefined
  error.value = ''
  limit.value = 10
}
watch([start, end, selected, metric, options], clear, { flush: 'sync' })
onBeforeUnmount(clear)

async function compare(explain: boolean) {
  if (busy.value || selected.value.length < 2) return
  clear()
  const until = single.value ? start.value : end.value
  if (!start.value || !until || until < start.value || until > yesterday || Date.parse(until) - Date.parse(start.value) >= 31 * 86400000) {
    error.value = '请选择上海时间昨日及以前、最多 31 天的期间'
    return
  }
  busy.value = true
  active = new AbortController()
  const { signal } = active
  try {
    const data = await compareStores(selected.value, metric.value, start.value, until, explain, signal)
    if (signal.aborted) return
    result.value = data
    expanded.value = false
  } catch (cause) {
    if (!signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (!signal.aborted) busy.value = false
  }
}
</script>

<template>
  <section class="comparison" aria-label="多门店经营对比">
    <button class="toggle" :aria-expanded="expanded" @click="expanded = !expanded">
      {{ options.find(o => o.id === metric)?.title }} · {{ selected.length }} 家门店
      <span>{{ expanded ? '收起条件' : '调整条件' }}</span>
    </button>
    <div v-if="expanded" class="filters">
      <label>对比指标<select v-model="metric"><option v-for="o in options" :key="o.id" :value="o.id">{{ o.title }}</option></select></label>
      <div class="dates">
        <label>{{ single ? '盘点日' : '开始日期' }}<input v-model="start" type="date" :max="yesterday"></label>
        <label v-if="!single">结束日期<input v-model="end" type="date" :max="yesterday"></label>
      </div>
      <p>选 2 至 6 家门店。仅取起止日一致的最新记录，最多 31 天。</p>
      <div class="stores">
        <label v-for="a in accounts" :key="a.id">
          <input v-model="selected" type="checkbox" :value="a.id"
            :disabled="a.id === accountId || (selected.length >= 6 && !selected.includes(a.id))">
          {{ label(a) }}
        </label>
      </div>
    </div>
    <p v-else>{{ start }}{{ !single && start !== end ? ' 至 ' + end : '' }}</p>
    <p>{{ options.find(o => o.id === metric)?.note }}</p>
    <div class="actions">
      <button class="primary" :disabled="busy || selected.length < 2" @click="compare(false)">{{ busy ? '正在核对…' : '核对数据' }}</button>
      <button v-if="metric !== 'demand' && result?.summary.rows.length" @click="compare(true)">AI 解读（消耗额度）</button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-if="result">
      <h3>样本覆盖 · {{ result.summary.title }}</h3>
      <p v-for="(s, i) in result.summary.sources" :key="i">
        门店 {{ i + 1 }} · {{ label(names[i]!) }} · {{ s.note || s.items + ' 项有效' }}
      </p>
      <details>
        <summary>核查来源</summary>
        <p v-for="(s, i) in result.summary.sources" :key="i">
          门店 {{ i + 1 }} · {{ s.id || '无可用原件' }}<span v-if="s.salesId"> · 销售 {{ s.salesId }}</span>
        </p>
      </details>
      <p>可比 {{ result.summary.rows.length }} 项，另有 {{ result.summary.excluded }} 项仅一家有效。缺项不计零。</p>
      <p v-if="result.analysis" class="answer">{{ result.analysis }}</p>
      <p v-if="result.notice">{{ result.notice }}</p>
      <p v-if="!result.summary.rows.length">没有至少两家门店可比的同口径数据。</p>
      <p v-else>差值为本店减中位数。{{ metric !== 'demand' ? 'AI 仅解读前 10 项。' : '' }}</p>
      <article v-for="(row, i) in result.summary.rows.slice(0, limit)" :key="i">
        <strong>第 {{ i + 1 }} 项 · {{ row.name }} {{ row.code }}</strong>
        <p>覆盖 {{ row.coverage }}/{{ selected.length }} 店 · 中位数 {{ row.median }}{{ row.unit }}</p>
        <div v-for="(point, j) in row.points" :key="j" class="point">
          <span>门店 {{ j + 1 }}</span>
          <span v-if="point.value == null">无可比值</span>
          <template v-else>
            <b>{{ point.value }}{{ row.unit }}</b>
            <span>{{ Number(point.delta) > 0 ? '+' : '' }}{{ point.delta }}{{ metric === 'scrap' ? ' 个百分点' : row.unit }}</span>
          </template>
        </div>
      </article>
      <button v-if="result.summary.rows.length > limit" @click="limit += 10">显示更多</button>
    </template>
  </section>
</template>

<style scoped>
.comparison { flex: 1; min-height: 0; overflow-y: auto; padding: 12px 20px 24px; color: #315348; overflow-wrap: anywhere; }
button, select, input[type=date] { min-height: 44px; border: 1px solid #bfd5ca; border-radius: 8px; background: white; color: #105d48; font: inherit; padding: 0 10px; box-sizing: border-box; }
button, summary { cursor: pointer; }
button:disabled { opacity: .55; cursor: default; }
.toggle { display: flex; width: 100%; align-items: center; justify-content: space-between; font-weight: 650; }
.primary { background: #11614d; color: white; }
.filters { padding-top: 10px; }
select, input[type=date] { display: block; min-width: 0; width: 100%; margin-top: 4px; }
.dates, .actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 10px; }
.dates label { flex: 1 1 148px; min-width: 0; }
.stores { max-height: 165px; overflow: auto; }
.stores label { display: flex; gap: 8px; align-items: center; min-height: 44px; cursor: pointer; }
p { margin: 7px 0; }
summary { line-height: 44px; color: #11614d; }
article, .answer { background: #f1f7f4; padding: 12px; border-radius: 10px; margin: 10px 0; }
.answer { white-space: pre-wrap; }
.point { display: grid; grid-template-columns: 54px 1fr 1fr; gap: 6px; padding: 6px 0; border-top: 1px solid #dce7e1; }
.point span:last-child { text-align: right; }
[role=alert] { color: #963f11; }
@media (max-height: 600px) { .comparison { min-height: 360px; } }
@media (max-width: 480px) { .comparison { padding: 10px 14px 24px; } }
</style>
