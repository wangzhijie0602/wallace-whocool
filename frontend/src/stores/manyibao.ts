import { computed, ref, watch } from 'vue'
import { defineStore } from 'pinia'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'
import { errorMessage } from '../api/errors'
import { useAuthStore } from './auth'

/** 在当前网站用户的会话中维护可见门店和共享选择。 */
export const useManyibaoStore = defineStore('manyibao', () => {
  const auth = useAuthStore()
  const accounts = ref<ManyibaoAccount[]>([])
  const selectedId = ref<number>()
  const selectedAccount = computed(() => accounts.value.find(account => account.id === selectedId.value))
  const loading = ref(false)
  const error = ref('')
  const managerOpen = ref(false)
  let loaded = false
  let activeRequest: AbortController | undefined
  let requestedId: number | undefined
  let pending: Promise<void> | undefined
  const storageKey = () => `wallace-whocool:store:${auth.user?.id}`

  function rememberedId() {
    try {
      const id = Number(localStorage.getItem(storageKey()))
      return Number.isSafeInteger(id) && id > 0 ? id : undefined
    } catch { return undefined }
  }

  function remember() {
    if (!auth.user) return
    try {
      if (selectedId.value) localStorage.setItem(storageKey(), String(selectedId.value))
      else localStorage.removeItem(storageKey())
    } catch { /* 浏览器禁用存储时，仍可在当前会话切换门店。 */ }
  }

  function select(id: number) {
    if (!accounts.value.some(account => account.id === id)) return
    selectedId.value = id
    requestedId = undefined
    error.value = ''
    remember()
  }

  function resolveSelection(id: number | undefined, strict = false) {
    const account = accounts.value.find(account => account.id === id)
    if (strict && !account) {
      selectedId.value = undefined
      error.value = '该满意堡账号不存在或无权访问，请重新选择。'
      return
    }
    // 显式目标一旦成功解析，就作为普通选择保存。之后删除该门店时可以回退。
    if (strict) requestedId = undefined
    selectedId.value = account?.id ?? accounts.value[0]?.id
    error.value = ''
    remember()
  }

  function refresh(): Promise<void> {
    activeRequest?.abort()
    const controller = new AbortController()
    activeRequest = controller
    const { signal } = controller
    loading.value = true
    error.value = ''
    const request = (async () => {
      try {
        const all: ManyibaoAccount[] = []
        for (let page = 1; ; page++) {
          const { data } = await manyibaoApi.list(page, '', signal)
          if (signal.aborted) return
          all.push(...data.items)
          if (all.length >= data.total || !data.items.length) break
        }
        const previous = selectedAccount.value
        accounts.value = all.map(account => account.id === previous?.id
          ? { ...account, storeName: account.storeName || previous.storeName } : account)
        // 显式链接指向的门店不存在时，刷新也不能自动改用其他门店。
        resolveSelection(requestedId ?? selectedId.value ?? rememberedId(), requestedId !== undefined)
        loaded = true
      } catch (cause) {
        if (!signal.aborted) error.value = errorMessage(cause)
      } finally {
        if (activeRequest === controller) {
          activeRequest = undefined
          loading.value = false
          pending = undefined
        }
      }
    })()
    pending = request
    return request
  }

  // 路由只传入显式账号链接；普通页面跳转沿用已选门店，不重复查询账号列表。
  function initialize(value?: unknown): Promise<void> {
    if (value === undefined) {
      requestedId = undefined
    } else {
      const id = typeof value === 'string' && /^\d+$/.test(value) ? Number(value) : NaN
      requestedId = Number.isSafeInteger(id) && id > 0 ? id : NaN
    }
    if (loaded) {
      if (requestedId !== undefined) resolveSelection(requestedId, true)
      else if (!selectedId.value) resolveSelection(rememberedId())
      return Promise.resolve()
    }
    return pending ?? refresh()
  }

  watch(() => auth.user?.id, () => {
    // 先停掉旧账号的分页，再清理状态，避免迟到的响应影响新会话。
    activeRequest?.abort()
    activeRequest = undefined
    pending = undefined
    requestedId = undefined
    loaded = false
    accounts.value = []
    selectedId.value = undefined
    loading.value = false
    managerOpen.value = false
    error.value = ''
  }, { flush: 'sync' })

  return { accounts, selectedId, selectedAccount, loading, error, managerOpen, select, initialize, refresh }
})
