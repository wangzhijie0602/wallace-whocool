<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { isAxiosError } from 'axios'
import { ElButton } from 'element-plus'
import { dailyReport, type DailyReport } from '../api/daily-report'
import { acknowledgeTaskError, acknowledgeViewed } from '../api/background-tasks'
import { errorMessage } from '../api/errors'
import DailyReportContent from './DailyReportContent.vue'

const props = defineProps<{ accountId: number }>()
const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date())
const day = ref(today)
const report = shallowRef<DailyReport>()
const error = ref('')
const busy = ref(false)
const restricted = ref(false)
let active: AbortController | undefined

// 日期或门店切换时只停止等待，后台继续生成，迟到结果不得展示或标记已读。
function clear() {
  active?.abort()
  restricted.value = false
  report.value = undefined
  busy.value = false
  error.value = ''
}
watch(day, clear, { flush: 'sync' })
onBeforeUnmount(clear)

async function generate(refresh: boolean) {
  if (busy.value || !day.value || day.value > today) return
  clear()
  active = new AbortController()
  const { signal } = active
  busy.value = true
  try {
    const response = await dailyReport(props.accountId, day.value, refresh, signal)
    if (signal.aborted) return
    report.value = response.data
    acknowledgeViewed(response, signal, () => report.value === response.data)
  } catch (cause) {
    if (signal.aborted) return
    // 网络中断后优先找回已提交的任务，避免一次重试触发第二次付费生成。
    restricted.value = isAxiosError(cause) && cause.response?.status === 403
    error.value = errorMessage(cause)
    acknowledgeTaskError(cause, signal, () => Boolean(error.value))
  } finally {
    if (!signal.aborted) busy.value = false
  }
}
</script>

<template>
  <div class="daily-panel">
    <label>营业日<input v-model="day" type="date" :max="today" required /></label>
    <p v-if="!day || day > today" role="alert">请选择不晚于今天的营业日。</p>
    <p v-if="!report">汇总已授权的销售、进货、报废和盘点记录。不会重新同步上游。已有日报会直接打开，补录数据后可手动更新。</p>
    <p v-if="!report">启用 DeepSeek 后会发送日期、物料名称和数量摘要，不含价格。每次生成最多扣 2 次额度。日报在系统消息中保留 14 天。</p>
    <p v-if="busy" role="status">后台正在生成，关闭助手后可在系统消息查看。</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <ElButton type="primary" :loading="busy" :disabled="!day || day > today" @click="generate(Boolean(report || restricted))">
      {{ busy ? '正在生成' : report ? '更新日报' : restricted ? '按当前权限重新生成' : error ? '重试生成' : '生成或查看日报' }}
    </ElButton>
    <DailyReportContent v-if="report" :report="report" />
  </div>
</template>

<style scoped>
.daily-panel { min-height:0; overflow:auto; padding:16px 20px 28px; overflow-wrap:anywhere; }
label { display:flex; gap:12px; align-items:center; }
input { min-width:0; flex:1; min-height:44px; font:inherit; color:inherit; background:white; border:1px solid #c9dacf; border-radius:8px; padding:0 10px; }
p { color:#51685d; }
[role=alert] { color:#ac362e; }
.el-button { width:100%; min-height:44px; margin:14px 0; }
</style>
