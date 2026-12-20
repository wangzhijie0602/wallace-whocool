<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue'
import { businessActions, type BusinessAction } from '../api/business-actions'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'

const props = defineProps<{ accountId: number }>()
const auth = useAuthStore()
const labels = { sales: '销售记录', inventory: '盘点台账', scrap: '报废记录', demand: '要货记录' }
const states = { PENDING: '待确认', EXECUTED: '已执行', CANCELLED: '已取消', EXPIRED: '已过期', STALE: '目标已变化' }
const examples = computed(() => {
  const items = Object.entries(labels).filter(([key]) => auth.can(key + ':access'))
    .map(([, label]) => ({ label, text: `把最新${label}改名为“午市复核”` }))
  if (auth.can('sales:access')) items.push({ label: '标记误报', text: '把净销量预警标记为误报' },
    { label: '撤销误报', text: '撤销净销量预警的误报标记' })
  return items
})
const command = ref('')
const useAi = ref(false)
const current = shallowRef<BusinessAction>()
const history = shallowRef<BusinessAction[]>()
const error = ref('')
const busy = ref(false)
const controller = new AbortController()
const { signal } = controller
onBeforeUnmount(() => controller.abort())
const time = (value: string) => new Date(value).toLocaleString('zh-CN', { hour12: false })
const title = (item: BusinessAction) => item.operation === 'RENAME' ? labels[item.module] + '改名' : '净销量预警'

function reset() {
  current.value = undefined
  history.value = undefined
  error.value = ''
  command.value = ''
  useAi.value = false
}

async function run(choice: 'preview' | 'confirm' | 'cancel' | 'history') {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (choice === 'history') {
      history.value = (await businessActions.history(props.accountId, signal)).data
      current.value = undefined
    } else if (choice === 'preview') {
      current.value = (await businessActions.preview(props.accountId, command.value.trim(), useAi.value, signal)).data
    } else if (current.value?.state === 'PENDING') {
      // 请求中断时不能假定写入失败。重试始终使用同一凭据，也可从历史核对结果。
      current.value = (await businessActions.decide(props.accountId, current.value.id, choice, signal)).data
    }
  } catch (cause) {
    if (!signal.aborted) error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section aria-label="本店业务操作" :aria-busy="busy">
    <header>
      <strong>{{ current ? states[current.state] : history ? '操作记录 · 最近 20 条' : '单条业务操作' }}</strong>
      <button v-if="!history || current" :disabled="busy" @click="run('history')">操作记录</button>
      <button v-if="current || history" :disabled="busy" @click="reset">新操作</button>
    </header>
    <p v-if="error" role="alert">{{ error }}</p>
    <article v-if="current" aria-live="polite">
      <strong>{{ title(current) }} · {{ current.username }}（账号 #{{ current.accountId }}）</strong>
      <p>{{ current.period }}</p>
      <small>编号 {{ current.targetId }} · 版本 {{ current.targetVersion }}</small>
      <div class="values">
        <p>变更前　{{ current.beforeValue || '未命名' }}</p>
        <strong>变更后　{{ current.afterValue }}</strong>
      </div>
      <p>{{ current.operation === 'RENAME' ? '仅修改这 1 条记录的名称，明细不变。' : '仅修改这 1 条预警的误报状态，销量不变。' }}</p>
      <template v-if="current.state === 'PENDING'">
        <p>请在 {{ time(current.expiresAt) }} 前确认。</p>
        <div class="choices">
          <button :disabled="busy" @click="run('cancel')">取消操作</button>
          <button class="primary" :disabled="busy" @click="run('confirm')">确认执行</button>
        </div>
      </template>
      <p v-else-if="current.state === 'EXPIRED' || current.state === 'STALE'">未执行，请重新生成预览。</p>
      <p v-else-if="current.decidedAt">{{ time(current.decidedAt) }} · {{ states[current.state] }}</p>
    </article>
    <template v-else-if="history">
      <p v-if="!history.length">暂无操作记录</p>
      <button v-for="item in history" :key="item.id" class="entry" @click="current = item">
        <strong>{{ title(item) }} · {{ states[item.state] }}</strong>
        <span>{{ item.afterValue }}</span>
        <small>{{ time(item.createdAt) }}</small>
      </button>
    </template>
    <template v-else>
      <p>点选示例再编辑。改名以对应列表第一条为准，新名称请用双引号括起。</p>
      <div class="examples">
        <button v-for="item in examples" :key="item.label" :disabled="busy" @click="command = item.text">{{ item.label }}</button>
      </div>
      <textarea v-model="command" :disabled="busy" rows="3" maxlength="240" aria-label="操作指令" :placeholder="examples[0]?.text" />
      <label><input v-model="useAi" type="checkbox" :disabled="busy">允许 AI 辅助识别其他改名句式</label>
      <small v-if="useAi">本地无法识别时，仅发送隐藏业务类型和新名称的受限句式，计入 AI 用量。</small>
      <button class="primary" :disabled="busy || !command.trim()" @click="run('preview')">生成预览</button>
      <small>确认后才生效。仅支持上述操作，不支持删除、批量或权限变更。</small>
    </template>
  </section>
</template>

<style scoped>
section { flex: 1; min-height: 0; overflow: auto; padding: 12px 20px 24px; color: #26483d; overflow-wrap: anywhere; }
header, .choices, .examples, label { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
header strong { margin-right: auto; font-size: 16px; }
button, textarea { font: inherit; color: #145941; border: 1px solid #cdded5; border-radius: 9px; background: white; }
button { padding: 5px 10px; min-height: 44px; cursor: pointer; }
button:disabled { opacity: .55; cursor: default; }
textarea { display: block; width: 100%; box-sizing: border-box; padding: 10px; margin-top: 12px; resize: vertical; }
label { min-height: 44px; cursor: pointer; }
.primary { width: 100%; background: #11614d; color: white; font-weight: 600; }
.choices button { flex: 1; }
article, .choices, .entry { margin-top: 12px; }
p, small { display: block; margin: 6px 0; color: #50675e; }
small { font-size: 13px; }
.values { padding: 10px 14px; margin: 12px 0; background: #eef7f2; border-radius: 10px; white-space: pre-wrap; }
.entry { display: grid; width: 100%; text-align: left; }
[role=alert] { color: #982b23; }
@media (max-width: 400px) {
  section { padding-inline: 12px; }
  button { padding-inline: 7px; }
  header { gap: 5px; }
}
</style>
