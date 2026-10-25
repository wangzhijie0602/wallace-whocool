import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import axios from 'axios'
import { authApi } from '../api/auth'
import type { CurrentUser, LoginCredentials } from '../types/auth'

export const useAuthStore = defineStore('auth', () => {
  const user = ref<CurrentUser | null>(null)
  const loggedIn = computed(() => user.value !== null)
  const can = (permission: string) =>
    user.value?.permissions.includes(permission) ?? false

  async function refresh() {
    try {
      user.value = (await authApi.me()).data
    } catch (error) {
      if (axios.isAxiosError(error) && error.response?.status === 401)
        user.value = null
      else throw error
    }
  }

  async function login(credentials: LoginCredentials) {
    user.value = (await authApi.login(credentials)).data
  }

  async function logout() {
    await authApi.logout()
    clear()
  }

  function clear() {
    user.value = null
  }

  return { user, loggedIn, can, refresh, login, logout, clear }
})
