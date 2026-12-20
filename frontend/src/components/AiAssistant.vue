<script setup lang="ts">
import { computed, defineAsyncComponent, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElDrawer } from 'element-plus'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'
import type { AnalysisKind } from '../api/analysis'
import { useMediaQuery } from '../composables/useMediaQuery'
import { useAuthStore } from '../stores/auth'
import { useManyibaoStore } from '../stores/manyibao'

const ActionPanel = defineAsyncComponent(() => import('./BusinessActionPanel.vue'))
const KnowledgePanel = defineAsyncComponent(() => import('./StoreKnowledgePanel.vue'))
const ComparisonPanel = defineAsyncComponent(() => import('./StoreComparisonPanel.vue'))
const AlertPanel = defineAsyncComponent(() => import('./OperatingAlertPanel.vue'))
const ReplenishmentPanel = defineAsyncComponent(() => import('./ReplenishmentPanel.vue'))
const DailyPanel = defineAsyncComponent(() => import('./DailyReportPanel.vue'))
const Panel = defineAsyncComponent(() => import('./AiAssistantPanel.vue'))
const props = defineProps<{ accountId: number; standalone: boolean }>()
const emit = defineEmits<{ changeStore: [id: number] }>()
const route = useRoute()
const auth = useAuthStore()
const stores = useManyibaoStore()
const mobile = useMediaQuery('(max-width: 760px)')
const open = ref(false)
const modules = [
  { kind: 'inventory', label: '盘点差异' },
  { kind: 'marinade', label: '腌制消耗' },
  { kind: 'sales', label: '销售分析' },
  { kind: 'scrap', label: '报废分析' },
  { kind: 'demand', label: '进货价格' },
  { kind: 'replenishment', label: '智能要货' },
  { kind: 'correlation', label: '跨模块关联' },
] as const
const allowed = computed(() => modules.filter(({ kind }) => {
  if (kind === 'correlation') return auth.can('inventory:access') && auth.can('sales:access')
  if (kind === 'replenishment') return auth.can('demand:access') && auth.can('sales:access')
  return auth.can(`${kind}:access`)
}))
const canDaily = computed(() => allowed.value.some(item => item.kind !== 'marinade'))
const canAlerts = computed(() => auth.can('sales:access') || auth.can('inventory:access')
  || (auth.can('demand:access') && auth.can('goods:price:view')))
const canCompare = computed(() => !props.standalone && canAlerts.value && stores.accounts.length >= 2)
const kind = ref<AnalysisKind | 'actions' | 'knowledge' | 'comparison' | 'alerts' | 'daily' | 'replenishment'>('inventory')
const standaloneAccount = ref<ManyibaoAccount>()
const account = computed(() => stores.accounts.find(item => item.id === props.accountId) ?? standaloneAccount.value)
const accountLabel = (item: ManyibaoAccount) => [item.storeName || item.remark, item.username].filter(Boolean).join(' · ')

// 直接打开详情链接时没有全局门店列表。读取失败仍只显示链接中的账号编号。
watch([open, () => props.accountId], ([visible, id], _, onCleanup) => {
  standaloneAccount.value = undefined
  if (!visible || !props.standalone || account.value) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  void manyibaoApi.get(id, controller.signal).then(({ data }) => {
    if (!controller.signal.aborted && data.id === id) standaloneAccount.value = data
  }).catch(() => { /* 账号编号可独立标识当前范围。 */ })
}, { flush: 'sync' })

function show() {
  kind.value = allowed.value.find(item => route.meta.permission === `${item.kind}:access`)?.kind
    ?? allowed.value[0]!.kind
  open.value = true
}

function changeStore(event: Event) {
  const select = event.target as HTMLSelectElement
  const next = Number(select.value)
  // 等工作区完成未保存内容检查后才改变展示的门店。
  select.value = String(props.accountId)
  emit('changeStore', next)
}

watch(allowed, value => {
  if (kind.value === 'daily' || !value.some(item => item.kind === kind.value)) open.value = false
}, { flush: 'sync' })
</script>

<template>
  <button type="button" class="assistant-trigger" aria-label="AI 助手" title="AI 助手" aria-haspopup="dialog" @click="show">
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" aria-hidden="true">
      <path d="M10 4c1 6 3 8 9 9-6 1-8 3-9 9-1-6-3-8-9-9 6-1 8-3 9-9ZM19 1v7M15.5 4.5h7" />
    </svg>
    <span>AI<span class="wide"> 助手</span></span>
  </button>
  <ElDrawer v-model="open" title="AI 助手" class="ai-drawer" :size="mobile ? '100%' : '480px'"
    append-to-body destroy-on-close @close="open = false">
    <template #header="{ titleId }">
      <h2 :id="titleId">AI 助手</h2>
    </template>
    <div v-if="open" class="assistant-shell">
      <div class="scope">
        <label v-if="!standalone && stores.accounts.length > 1">
          <span>当前门店</span>
          <select :value="accountId" aria-label="助手当前门店" @change="changeStore">
            <option v-for="item in stores.accounts" :key="item.id" :value="item.id">
              {{ accountLabel(item) }}
            </option>
          </select>
        </label>
        <p v-else>当前门店 · {{ account ? accountLabel(account) : '账号 #' + accountId }}</p>
        <div class="modules" role="group" aria-label="分析范围">
          <button v-for="item in allowed" :key="item.kind" type="button" :aria-pressed="kind === item.kind"
            @click="kind = item.kind">{{ item.label }}</button>
          <button v-if="canDaily" type="button" :aria-pressed="kind === 'daily'" @click="kind = 'daily'">经营日报</button>
          <button v-if="canAlerts" type="button" :aria-pressed="kind === 'alerts'" @click="kind = 'alerts'">异常预警</button>
          <button v-if="canCompare" type="button" :aria-pressed="kind === 'comparison'" @click="kind = 'comparison'">门店对比</button>
          <button type="button" :aria-pressed="kind === 'knowledge'" @click="kind = 'knowledge'">门店知识库</button>
          <button v-if="canDaily" type="button" :aria-pressed="kind === 'actions'" @click="kind = 'actions'">业务操作</button>
        </div>
      </div>
      <!-- 账号或业务变更时销毁整个旧面板，同时终止列表、会话和模型请求。 -->
      <DailyPanel v-if="kind === 'daily'" :key="accountId" :account-id="accountId" />
      <template v-else-if="kind === 'comparison'">
        <ComparisonPanel v-if="canCompare" :key="[accountId, ...stores.accounts.map(a => a.id)].join('/')"
          :account-id="accountId" :accounts="stores.accounts" />
      </template>
      <ActionPanel v-else-if="kind === 'actions'" :key="accountId" :account-id="accountId" />
      <KnowledgePanel v-else-if="kind === 'knowledge'" :key="accountId" :account-id="accountId" />
      <AlertPanel v-else-if="kind === 'alerts'" :key="accountId" :account-id="accountId" />
      <ReplenishmentPanel v-else-if="kind === 'replenishment'" :key="accountId" :account-id="accountId" />
      <Panel v-else :key="`${accountId}:${kind}`" :account-id="accountId" :kind="kind" />
    </div>
  </ElDrawer>
</template>

<style scoped>
.assistant-trigger { display: inline-flex; align-items: center; justify-content: center; gap: 5px; height: var(--header-control-size); padding: 0 12px; color: #11614d; background: #edf7f1; font: inherit; font-weight: 650; border: 1px solid #cee5da; border-radius: 9px; white-space: nowrap; cursor: pointer; }
.assistant-trigger:hover { background: #def1e7; }
:global(.ai-drawer.el-drawer) { max-width: 100vw; height: 100dvh; --el-drawer-padding-primary: 20px; color: #243d34; }
:global(.ai-drawer .el-drawer__header) { margin-bottom: 0; padding-bottom: 12px; color: #193f30; align-items: center; }
:global(.ai-drawer .el-drawer__body) { padding: 0; overflow: hidden; }
:global(.ai-drawer .el-drawer__close-btn) { width: 44px; height: 44px; display: grid; place-items: center; }
h2 { font-size: 20px; margin: 0; font-weight: 650; }
.assistant-shell { height: 100%; display: flex; flex-direction: column; min-width: 0; font-size: 14px; line-height: 1.6; }
.scope { padding: 0 20px 14px; border-bottom: 1px solid #e1ebe5; }
label { display: flex; align-items: center; gap: 12px; color: #587065; }
select { flex: 1; min-width: 0; padding: 0 9px; border: 1px solid #d4e2da; border-radius: 8px; color: #203e31; background: #fff; font: inherit; min-height: 42px; }
p { margin: 0; color: #476155; overflow-wrap: anywhere; }
.modules { display: flex; background: #edf3ef; border-radius: 10px; padding: 4px; gap: 4px; margin-top: 12px; }
.modules button { flex: 1; min-height: 40px; cursor: pointer; background: transparent; border: 0; color: #4e655b; font: inherit; font-weight: 600; border-radius: 7px; }
.modules:has(button:nth-child(5)) { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); }
.modules button:nth-child(7):last-child, .modules button:nth-child(10):last-child { grid-column: 1 / -1; }
.modules [aria-pressed=true] { color: #0b6047; background: #fff; box-shadow: 0 1px 4px #193f3020; }
@media (max-height: 600px) {
  .assistant-shell { overflow-y: auto; }
}
@media (max-width: 980px) {
  .wide, .assistant-trigger svg { display: none; }
  .assistant-trigger { width: var(--header-control-size); padding: 0; font-size: 15px; }
}
@media (max-width: 760px) {
  .modules:has(button:nth-child(4)) { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .modules:has(button:nth-child(6)) { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .modules button { padding: 0 3px; }
  .modules button:nth-child(5):last-child { grid-column: 1 / -1; }
  .modules button, select { min-height: 44px; }
}
@media (max-width: 400px) {
  :global(.header-account:has(.assistant-trigger)) { gap: 4px; }
  :global(.header-account:has(.assistant-trigger) .header-store-select) { width: calc(100vw - 226px); padding-inline: 6px; }
}
</style>
