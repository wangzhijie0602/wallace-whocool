import { ref } from 'vue'
import { defineStore } from 'pinia'
import { fetchHealth } from '../api/health'

/** 保存最近一次健康检查结果，检查进行中时忽略重复触发。 */
export const useHealthStore = defineStore('health', () => {
  const status = ref<string | null>(null)
  const loading = ref(false)
  const error = ref('')

  async function check(): Promise<void> {
    if (loading.value) return
    loading.value = true
    error.value = ''
    status.value = null
    try {
      const health = await fetchHealth()
      status.value = health.status
    } catch {
      error.value = '无法连接后端，请确认后端服务已启动。'
    } finally {
      loading.value = false
    }
  }

  return { status, loading, error, check }
})
