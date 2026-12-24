<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElButton, ElPopover } from 'element-plus'
import { useRouter } from 'vue-router'
import { acknowledgeViewed, backgroundTasks, taskChangedEvent, taskLabels, taskResults, taskReadChannel, taskReadEvent, type TaskNotice } from '../api/background-tasks'
import { errorMessage } from '../api/errors'
import { useManyibaoStore } from '../stores/manyibao'

const BackgroundTaskResult = defineAsyncComponent(() => import('./BackgroundTaskResult.vue'))
const stores = useManyibaoStore()
const router = useRouter()
const title = '系统消息'
const labels = { QUEUED: '排队中', RUNNING: '处理中', SUCCEEDED: '已完成', FAILED: '失败' }
const time = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'short', timeStyle: 'short', timeZone: 'Asia/Shanghai' })
const open = ref(false)
const notices = ref<TaskNotice[]>([])
const selected = ref<TaskNotice>()
const expandedFailure = ref<string>()
const error = ref('')
const loading = ref(false)
const unread = computed(() => notices.value.filter(item => item.unread).length)
const storeNames = computed(() => new Map(stores.accounts.map(account =>
  [account.id, account.storeName || account.remark || account.username],
)))
const controller = new AbortController()
let stream: EventSource | undefined
let readChannel: BroadcastChannel | undefined
let poll: number | undefined
let refreshAgain = false
const readDuringRefresh = new Set<string>()

async function refresh() {
  if (controller.signal.aborted) return
  if (loading.value) {
    refreshAgain = true
    return
  }
  loading.value = true
  try {
    const { data } = await backgroundTasks.list(controller.signal)
    if (controller.signal.aborted) return
    // 响应可能比已读确认更早生成，防止旧列表把徽标恢复为未读。
    notices.value = data.map(item => readDuringRefresh.has(item.id) ? { ...item, unread: false } : item)
    error.value = ''
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    loading.value = false
    readDuringRefresh.clear()
    if (refreshAgain) {
      refreshAgain = false
      void refresh()
    }
  }
}

function refreshVisible() {
  if (!document.hidden) void refresh()
}

function disconnect() {
  stream?.close()
  stream = undefined
  taskResults.setConnected(false)
}

function syncSubscription() {
  if (document.hidden) {
    disconnect()
    return
  }
  void refresh()
  if (!stream && typeof EventSource !== 'undefined') {
    const source = backgroundTasks.subscribe()
    stream = source
    // 关闭后的旧连接仍可能有已排队事件，不能影响新会话的等待者。
    source.addEventListener('open', () => {
      if (stream === source) taskResults.setConnected(true)
    })
    source.addEventListener('error', () => {
      if (stream === source) taskResults.setConnected(false)
    })
    source.addEventListener('changed', () => {
      if (stream !== source) return
      taskResults.notify()
      void refresh()
    })
  }
}

function applyRead(id: string) {
  if (loading.value) readDuringRefresh.add(id)
  notices.value = notices.value.map(item => item.id === id ? { ...item, unread: false } : item)
}

function applyLocalRead(event: Event) {
  applyRead((event as CustomEvent<string>).detail)
}

function showFailure(item: TaskNotice) {
  expandedFailure.value = expandedFailure.value === item.id ? undefined : item.id
  if (item.unread && expandedFailure.value === item.id)
    acknowledgeViewed(item.id, controller.signal, () => open.value && expandedFailure.value === item.id)
}

function openResult(item: TaskNotice) {
  open.value = false
  if (item.ledgerId || (item.kind === 'INVENTORY_DETAIL' && item.documentId != null)) {
    selected.value = undefined
    const query = { notice: item.id }
    void router.push(item.ledgerId ? {
      name: 'inventory-ledger', params: { accountId: item.accountId, ledgerId: item.ledgerId }, query,
    } : {
      name: 'inventory-document', params: { accountId: item.accountId, documentId: item.documentId }, query,
    })
    return
  }
  selected.value = item
}

onMounted(() => {
  syncSubscription()
  poll = window.setInterval(refreshVisible, 15000)
  document.addEventListener('visibilitychange', syncSubscription)
  window.addEventListener(taskChangedEvent, refresh)
  window.addEventListener(taskReadEvent, applyLocalRead)
  if ('BroadcastChannel' in window) {
    readChannel = new BroadcastChannel(taskReadChannel)
    readChannel.onmessage = ({ data }) => { if (typeof data === 'string') applyRead(data) }
  }
})
onBeforeUnmount(() => {
  controller.abort()
  disconnect()
  taskResults.reset()
  window.clearInterval(poll)
  document.removeEventListener('visibilitychange', syncSubscription)
  window.removeEventListener(taskChangedEvent, refresh)
  window.removeEventListener(taskReadEvent, applyLocalRead)
  readChannel?.close()
})
</script>

<template>
  <ElPopover v-model:visible="open" trigger="click" placement="bottom-end" :width="350"
    popper-class="task-bell-popover" :show-arrow="false" @show="refresh">
    <template #reference>
      <button class="task-bell" type="button" :aria-label="unread ? `${title}，${unread} 条未读` : title"
        :aria-expanded="open" :title="title">
        <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"
          stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9m-8 12a2 2 0 0 0 4 0" />
        </svg>
        <span v-if="unread" class="task-bell-count" aria-hidden="true">{{ unread }}</span>
      </button>
    </template>
    <section aria-label="系统消息">
      <h2 class="task-inbox-title">{{ title }}</h2>
      <p v-if="error" role="status">{{ error }} <ElButton link @click="refresh">重试</ElButton></p>
      <p v-else-if="!notices.length" class="task-inbox-empty">{{ loading ? '正在读取消息…' : '暂无消息' }}</p>
      <ul v-if="notices.length" class="task-inbox-list">
        <li v-for="item in notices" :key="item.id" :class="{ unread: item.unread }">
          <div class="task-inbox-line">
            <strong>{{ item.ledgerName || taskLabels[item.kind] }}{{ item.businessDay ? ` · ${item.businessDay}` : '' }}</strong>
            <span :class="{ 'task-failed': item.status === 'FAILED' }">{{ labels[item.status] }}</span>
          </div>
          <div class="task-inbox-line task-inbox-meta">
            <span>{{ item.storeName || storeNames.get(item.accountId) || `门店 ${item.accountId}` }}</span>
            <time :datetime="item.finishedAt || item.createdAt">{{ time.format(new Date(item.finishedAt || item.createdAt)) }}</time>
          </div>
          <ElButton v-if="item.status === 'SUCCEEDED'" type="primary" link @click="openResult(item)">{{ item.ledgerId ? '打开台账' : '查看结果' }}</ElButton>
          <ElButton v-else-if="item.status === 'FAILED'" link :aria-expanded="expandedFailure === item.id"
            @click="showFailure(item)">查看失败原因</ElButton>
          <p v-if="expandedFailure === item.id" class="task-failed">{{ item.error }}</p>
        </li>
      </ul>
    </section>
  </ElPopover>
  <BackgroundTaskResult v-if="selected" :key="selected.id" :task="selected" @close="selected = undefined" />
</template>

<style scoped>
.task-bell {
  position: relative;
  display: grid;
  place-items: center;
  width: var(--header-control-size);
  height: var(--header-control-size);
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: #40594e;
  cursor: pointer;
}
.task-bell:hover, .task-bell[aria-expanded='true'] { background: #edf4ed; color: #25675a; }
.task-bell:focus-visible { outline: 2px solid #589d7b; outline-offset: 2px; }
.task-bell-count {
  position: absolute;
  top: 1px;
  right: 1px;
  min-width: 16px;
  padding: 0 3px;
  border-radius: 10px;
  background: #b3423a;
  color: #fff;
  font-size: 11px;
  line-height: 16px;
}
.task-inbox-title { margin: 2px 4px 8px; font-size: 16px; color: #193b32; }
.task-inbox-empty { padding: 10px 4px; color: #617469; }
.task-inbox-list {
  max-height: min(460px, 60dvh);
  overflow: auto;
  padding: 0;
  margin: 0;
  list-style: none;
}
.task-inbox-list li { padding: 10px 8px; border-top: 1px solid #e5ece7; }
.task-inbox-list li.unread { background: #f2f7f3; }
.task-inbox-line { display: flex; flex-wrap: wrap; justify-content: space-between; gap: 4px 10px; }
.task-inbox-meta { margin-top: 4px; font-size: 12px; color: #617469; }
.task-failed { color: #a43c36; }
</style>

<style>
.task-bell-popover.el-popper { max-width: calc(100vw - 24px); }
</style>
