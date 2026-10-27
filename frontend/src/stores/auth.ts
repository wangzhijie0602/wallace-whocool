import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import axios from 'axios'
import { authApi } from '../api/auth'
import { errorMessage } from '../api/errors'
import type { CurrentUser, LoginCredentials } from '../types/auth'

export const useAuthStore = defineStore('auth', () => {
  const user = ref<CurrentUser | null>(null)
  const sessionChecked = ref(false)
  const sessionError = ref('')
  const loggedIn = computed(() => user.value !== null)
  const catalogAdmin = computed(() => user.value?.username === 'admin' && user.value.enabled && user.value.superAdmin)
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
    catalogAdmin,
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
