import { onBeforeUnmount, ref } from 'vue'
import { analyzeRecord, type AnalysisKind, type AnalysisReport } from '../api/analysis'
import { errorMessage } from '../api/errors'

/** 单个分析视图独占一次请求。停止可保留统计，离开视图则清空所有内容并忽略迟到响应。 */
export function useAnalysisRun() {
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
  }

  async function generate(kind: AnalysisKind, accountId: number, record: { id: string; version: number },
    conversationId?: string) {
    if (pending) return
    const controller = new AbortController()
    const previous = report.value
    pending = controller
    loading.value = true
    error.value = ''
    try {
      const data = await analyzeRecord(kind, accountId, record.id, record.version,
        controller.signal, partial => {
          if (pending === controller) report.value = partial
        }, previous?.conversationId ?? conversationId)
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

  onBeforeUnmount(reset)
  return { loading, error, report, stop, reset, generate }
}
