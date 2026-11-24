import { computed, onScopeDispose, ref, watch } from 'vue'
import { defineStore } from 'pinia'
import axios from 'axios'
import { authApi } from '../api/auth'
import { errorMessage } from '../api/errors'
import type { CurrentUser, LoginCredentials } from '../types/auth'

/** 管理当前身份。登录和退出会让此前发出的会话查询结果失效。 */
export const useAuthStore = defineStore('auth', () => {
  const user = ref<CurrentUser | null>(null)
  const sessionChecked = ref(false)
  const sessionError = ref('')
  const loggedIn = computed(() => user.value !== null)
  const debugPreferenceKey = computed(() => user.value?.superAdmin === true
    ? `wallace-whocool:show-debug:${user.value.id}`
    : null)
  const debugEnabled = ref(false)
  /** 仅在当前账号是超级管理员且主动开启调试时显示诊断用明细。 */
  const showDebugInfo = computed(() => debugPreferenceKey.value !== null && debugEnabled.value)
  function restoreDebugPreference(key: string | null) {
    try { debugEnabled.value = key !== null && localStorage.getItem(key) === 'true' }
    catch { debugEnabled.value = false }
  }
  watch(debugPreferenceKey, restoreDebugPreference, { flush: 'sync' })

  // 盘点台账可在新标签页打开，首页关闭调试后也要立即收起已打开的原始数据。
  function syncDebugPreference(event: StorageEvent) {
    const key = debugPreferenceKey.value
    if (key && (event.key === key || event.key === null)) restoreDebugPreference(key)
  }
  window.addEventListener('storage', syncDebugPreference)
  onScopeDispose(() => window.removeEventListener('storage', syncDebugPreference))

  /** 更新当前超级管理员的调试显示偏好，浏览器存储不可用时仍在当前会话生效。 */
  function setShowDebugInfo(enabled: boolean) {
    const key = debugPreferenceKey.value
    if (!key) return
    debugEnabled.value = enabled
    try {
      if (enabled) localStorage.setItem(key, 'true')
      else localStorage.removeItem(key)
    } catch { /* 当前会话继续使用内存中的偏好。 */ }
  }
  const can = (permission: string) =>
    user.value?.permissions.includes(permission) ?? false

  let pendingRefresh: Promise<void> | null = null
  let sessionVersion = 0

  function refresh(): Promise<void> {
    // 连续点击菜单时共享同一个查询，避免并发请求互相拖慢。
    if (pendingRefresh) return pendingRefresh
    const version = sessionVersion
    const request: Promise<void> = authApi
      .me()
      .then((response) => {
        if (version !== sessionVersion) return
        user.value = response.data
        sessionChecked.value = true
        sessionError.value = ''
      })
      .catch((error: unknown) => {
        // 退出或重新登录后，旧请求不能覆盖新的账号状态。
        if (version !== sessionVersion) return
        if (axios.isAxiosError(error) && error.response?.status === 401) {
          user.value = null
          sessionChecked.value = true
          sessionError.value = ''
          return
        }
        sessionError.value = errorMessage(error)
        throw error
      })
      .finally(() => {
        if (pendingRefresh === request) pendingRefresh = null
      })
    pendingRefresh = request
    return request
  }

  async function restoreSession() {
    // 首次打开或刷新浏览器时确认身份；已知会话不再阻塞页面切换。
    if (!sessionChecked.value) await refresh()
  }

  function replaceSession(currentUser: CurrentUser | null) {
    sessionVersion += 1
    pendingRefresh = null
    user.value = currentUser
    sessionChecked.value = true
    sessionError.value = ''
  }

  async function login(credentials: LoginCredentials) {
    replaceSession((await authApi.login(credentials)).data)
  }

  async function logout() {
    await authApi.logout()
    clear()
  }

  function clear() {
    replaceSession(null)
  }

  return {
    user,
    loggedIn,
    showDebugInfo,
    setShowDebugInfo,
    sessionChecked,
    sessionError,
    can,
    refresh,
    restoreSession,
    login,
    logout,
    clear,
    replaceSession,
  }
})
