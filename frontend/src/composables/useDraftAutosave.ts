import { isAxiosError } from 'axios'
import { ElMessageBox } from 'element-plus'
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { errorMessage } from '../api/errors'
import { http } from '../api/http'
import { useAuthStore } from '../stores/auth'

const interval = 30_000
const conflictMessage = '服务器上的记录已更新，本机草稿已保留。可刷新页面重新核对，或放弃草稿使用服务器版本。'
const draftId = () => crypto.getRandomValues(new Uint32Array(4)).join('-')

interface Draft {
  timestamp: number
  version: number
  baseline: string
  submitted?: string
  raw: string
}

/** 预取关闭页面时使用的 CSRF 令牌。普通保存仍由 Axios 获取当前令牌。 */
function createExitRequest() {
  let csrf: { headerName: string; token: string } | undefined
  let loading = false
  return {
    prepare() {
      if (csrf || loading) return
      loading = true
      void http.get<{ headerName: string; token: string }>('/auth/csrf')
        .then(({ data }) => { csrf = data })
        .catch(() => {})
        .finally(() => { loading = false })
    },
    put<ResponseData>(url: string, body: object): Promise<ResponseData> | undefined {
      const data = JSON.stringify(body)
      // 浏览器限制尚未完成的 keepalive 请求体总大小，较大的草稿留待下次打开提交。
      if (!csrf || new TextEncoder().encode(data).byteLength > 65_536) return
      return fetch(http.getUri({ url }), {
        method: 'PUT',
        body: data,
        headers: { 'Content-Type': 'application/json', [csrf.headerName]: csrf.token },
        credentials: 'include',
        keepalive: true,
      }).then(async response => {
        if (!response.ok) throw response
        return await response.json() as ResponseData
      })
    },
  }
}

interface AutosaveOptions<Payload extends object> {
  read: () => string
  restore: (raw: string) => void
  prepare: () => Payload | null
  signature?: (payload: Payload) => string
  save: (version: number, payload: Payload, exit?: ReturnType<typeof createExitRequest>['put']) => Promise<number> | undefined
}

/** 即时缓存编辑，定时提交有效内容，并保留版本冲突或尚未确认的草稿。 */
export function useDraftAutosave<Payload extends object>(options: AutosaveOptions<Payload>) {
  const signature = (payload: Payload | null) =>
    payload === null ? 'null' : (options.signature ?? JSON.stringify)(payload)
  const auth = useAuthStore()
  const exitRequest = createExitRequest()
  const dirty = ref(false)
  const saving = ref(false)
  const conflict = ref(false)
  const error = ref('')
  const storageError = ref(false)
  let timer: ReturnType<typeof setInterval>
  let owner: NonNullable<typeof auth.user>['id'] | undefined
  let prefix = '', key = '', cached: string | null = null
  let baseline = '', version = 0, submitted: string | undefined
  let task: Promise<boolean> | undefined
  const sameUser = () => Boolean(prefix && auth.user?.id === owner)

  function cache(raw: string | null) {
    storageError.value = false
    try {
      // 其他标签页可能正在编辑同一记录。只替换或清除本页上次看到的草稿。
      if (localStorage.getItem(key) !== cached) {
        key = prefix + draftId()
        cached = null
      }
      if (raw === null) localStorage.removeItem(key)
      else {
        const draft: Draft = { timestamp: Date.now(), version, baseline, submitted, raw }
        raw = JSON.stringify(draft)
        localStorage.setItem(key, raw)
      }
      cached = raw
    } catch {
      storageError.value = raw !== null
    }
  }

  function changed() {
    if (!sameUser()) return
    const payload = options.prepare()
    const current = payload && signature(payload)
    dirty.value = current !== baseline || (submitted !== undefined && submitted !== baseline)
    if (!dirty.value) {
      error.value = ''
      conflict.value = false
    }
    cache(dirty.value ? options.read() : null)
    if (dirty.value) exitRequest.prepare()
  }

  function open(record: string, serverVersion: number) {
    prefix = ''
    owner = auth.user?.id
    dirty.value = false
    error.value = ''
    conflict.value = false
    storageError.value = false
    submitted = undefined
    if (!record || owner === undefined) return
    prefix = `wallace-whocool:draft:v1:${owner}:${record}:`
    version = serverVersion
    baseline = signature(options.prepare())
    key = prefix + draftId()
    cached = null
    let latest: Draft | undefined
    try {
      for (let index = 0; index < localStorage.length; index++) {
        const candidate = localStorage.key(index)
        if (!candidate?.startsWith(prefix)) continue
        const value = localStorage.getItem(candidate)
        if (!value) continue
        let draft: Draft
        try {
          draft = JSON.parse(value)
          JSON.parse(draft.raw)
        } catch { continue }
        if (typeof draft?.raw !== 'string' || typeof draft.baseline !== 'string'
          || !Number.isInteger(draft.version) || !Number.isFinite(draft.timestamp)
          || (latest && latest.timestamp > draft.timestamp)) continue
        latest = draft
        key = candidate
        cached = value
      }
    } catch {
      storageError.value = true
    }
    if (!latest) return
    options.restore(latest.raw)
    // 刷新后若已读取到本页提交的内容，可安全续存尚未提交的后续修改。
    if (latest.version !== version && latest.baseline !== baseline && latest.submitted !== baseline
      && signature(options.prepare()) !== baseline) {
      conflict.value = true
      error.value = conflictMessage
      version = latest.version
      baseline = latest.baseline
    } else if (latest.version === version && latest.submitted !== baseline) {
      // 紧接着刷新时，上次离页请求仍可能在途。保留其提交内容以便再次打开时比对。
      submitted = latest.submitted
    }
    changed()
  }

  async function flush(onExit = false): Promise<boolean> {
    if (task) return task
    if (!sameUser() || !dirty.value || conflict.value) return false
    const payload = options.prepare()
    if (!payload) return false
    const expectedVersion = version
    const request = options.save(expectedVersion, payload, onExit ? exitRequest.put : undefined)
    if (!request) return false
    const snapshot = signature(payload)
    submitted = snapshot
    cache(options.read())
    saving.value = true
    error.value = ''
    task = request.then(nextVersion => {
      version = nextVersion
      baseline = snapshot
      submitted = undefined
      return true
    }).catch(cause => {
      const stale = (isAxiosError(cause) && cause.response?.status === 409)
        || (cause instanceof Response && cause.status === 409)
      if (stale && expectedVersion !== version) {
        // 同页重命名已确认推进版本，下一轮可使用该版本提交填写内容。
        submitted = undefined
        return false
      }
      conflict.value = stale
      error.value = conflict.value ? conflictMessage : errorMessage(cause)
      return false
    }).finally(() => {
      task = undefined
      saving.value = false
      changed()
    })
    return task
  }

  async function leave() {
    // 若离开时已有请求在途，等待其版本，再提交期间新增的编辑。
    while (await flush()) {
      if (!dirty.value) break
    }
    if (!dirty.value || !storageError.value) return true
    try {
      await ElMessageBox.confirm('本机草稿缓存不可用，离开后未提交的修改可能丢失。', '保存草稿失败', {
        confirmButtonText: '离开',
        cancelButtonText: '继续编辑',
        type: 'warning',
      })
      return true
    } catch { return false }
  }

  function beforeUnload(event: BeforeUnloadEvent) {
    if (!dirty.value || !storageError.value) return
    event.preventDefault()
    event.returnValue = ''
  }
  const pageHide = () => { void flush(true) }
  async function reloadServer() {
    try {
      await ElMessageBox.confirm('放弃当前浏览器的草稿并重新读取服务器记录？', '使用服务器版本', {
        confirmButtonText: '放弃草稿',
        cancelButtonText: '继续编辑',
        type: 'warning',
      })
    } catch { return }
    if (sameUser()) cache(null)
    dirty.value = false
    window.location.reload()
  }
  function updateVersion(nextVersion: number) {
    if (nextVersion !== version + 1) return
    version = nextVersion
    if (conflict.value) {
      conflict.value = false
      error.value = ''
      submitted = undefined
    }
    changed()
  }
  onMounted(() => {
    timer = setInterval(() => { void flush() }, interval)
    window.addEventListener('beforeunload', beforeUnload)
    window.addEventListener('pagehide', pageHide)
  })
  onBeforeUnmount(() => {
    clearInterval(timer)
    window.removeEventListener('beforeunload', beforeUnload)
    window.removeEventListener('pagehide', pageHide)
    if (!error.value) pageHide()
  })
  return { dirty, saving, conflict, error, storageError, open, changed, flush, leave, reloadServer, updateVersion }
}
