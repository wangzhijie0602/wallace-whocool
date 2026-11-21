<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElDialog,
  ElEmpty,
  ElInput,
  ElMessage,
  ElMessageBox,
  ElOption,
  ElPagination,
  ElSelect,
  ElTag,
} from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import UserAccessEditor from '../components/UserAccessEditor.vue'
import { administrationApi } from '../api/administration'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'
import type { AccountOwner, CurrentUser, Role } from '../types/auth'
import { canAssignRole, canManageUser, roleName, userManagementPermission } from '../utils/roles'

const auth = useAuthStore()
const router = useRouter()
const users = ref<CurrentUser[]>([])
const roles = ref<Role[]>([])
const page = ref(1)
const total = ref(0)
const query = ref('')
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const dialogError = ref('')
const editingUser = ref<CurrentUser | null>(null)
const dialogTitles = {
  create: '创建用户',
  userCreated: '用户已创建',
  access: '用户角色与权限',
  password: '重置用户密码',
  passwordReset: '密码已重置',
  owner: '修改账号归属',
}
const mode = ref<keyof typeof dialogTitles | null>(null)
const eligibleOwners = ref<AccountOwner[]>([])
const selectedOwnerId = ref<number | null>(null)
const showGeneratedPassword = ref(false)
const credentialResult = ref<{ username: string; password: string } | null>(null)
const form = reactive({
  username: '',
  password: '',
  confirmation: '',
  roleIds: [] as number[],
})
const dialogOpen = computed({
  get: () => mode.value !== null,
  set: (value) => {
    if (!value) mode.value = null
  },
})
const canEdit = computed(() => auth.can(userManagementPermission))
const assignableRoles = computed(() =>
  roles.value.filter(role => canAssignRole(auth.user, role)),
)
const manageable = (user: CurrentUser) => canManageUser(auth.user, user)

let activeListRequest: AbortController | undefined

async function load() {
  // 搜索或翻页只接受最新结果，旧请求也不能清除新请求的加载状态。
  activeListRequest?.abort()
  const request = new AbortController()
  activeListRequest = request
  const { signal } = request
  loading.value = true
  error.value = ''
  try {
    const { data } = await administrationApi.users(page.value, query.value, signal)
    if (signal.aborted) return
    users.value = data.items
    total.value = data.total
    if (canEdit.value) {
      const { data: availableRoles } = await administrationApi.roles(signal)
      if (!signal.aborted) roles.value = availableRoles
    }
  } catch (cause) {
    if (!signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (activeListRequest === request) {
      activeListRequest = undefined
      loading.value = false
    }
  }
}

function search() {
  page.value = 1
  void load()
}

function open(
  kind: Exclude<keyof typeof dialogTitles, 'userCreated' | 'passwordReset'>,
  user: CurrentUser | null = null,
) {
  editingUser.value = user
  dialogError.value = ''
  form.username = ''
  form.roleIds = []
  clearDialogSecrets()
  mode.value = kind
}

function clearPassword() {
  form.password = ''
  form.confirmation = ''
  showGeneratedPassword.value = false
}

function clearDialogSecrets() {
  clearPassword()
  credentialResult.value = null
}

async function copyCredential(value: string, event: MouseEvent) {
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(value)
    } else {
      // 支持通过 HTTP 直连调试时的复制。
      const button = event.currentTarget as HTMLButtonElement
      const field = document.createElement('textarea')
      field.value = value
      field.readOnly = true
      field.style.position = 'fixed'
      field.style.opacity = '0'
      button.after(field)
      try {
        field.focus()
        field.select()
        if (!document.execCommand('copy')) throw new Error('Copy failed')
      } finally {
        field.remove()
        button.focus()
      }
    }
    ElMessage.success('已复制')
  } catch {
    ElMessage.error('复制失败，请选中标签内容后手动复制')
  }
}

function generatePassword() {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_'
  const bytes = crypto.getRandomValues(new Uint8Array(20))
  const password = Array.from(bytes, byte => alphabet.charAt(byte % alphabet.length)).join('')
  form.password = password
  form.confirmation = password
  showGeneratedPassword.value = true
  dialogError.value = ''
}

async function openOwner(user: CurrentUser) {
  open('owner', user)
  eligibleOwners.value = []
  selectedOwnerId.value = user.owner?.id ?? null
  saving.value = true
  try {
    eligibleOwners.value = (await administrationApi.eligibleOwners()).data
  } catch (cause) {
    dialogError.value = errorMessage(cause)
  } finally {
    saving.value = false
  }
}

async function saveOwner() {
  if (!editingUser.value || selectedOwnerId.value === null) return
  saving.value = true
  dialogError.value = ''
  try {
    await administrationApi.updateUserOwner(editingUser.value.id, selectedOwnerId.value)
    mode.value = null
    ElMessage.success('账号归属已更新')
    await load()
  } catch (cause) {
    dialogError.value = errorMessage(cause)
  } finally {
    saving.value = false
  }
}

async function reconcile() {
  await auth.refresh()
  if (canEdit.value) await load()
  else await router.replace({ name: 'profile' })
}

async function submit() {
  if (saving.value) return
  if (form.password !== form.confirmation) {
    dialogError.value = '两次输入的密码不一致。'
    return
  }
  saving.value = true
  dialogError.value = ''
  const password = form.password
  try {
    if (mode.value === 'create') {
      const { data: user } = await administrationApi.createUser({
        username: form.username,
        password,
        roleIds: form.roleIds,
      })
      credentialResult.value = { username: user.username, password }
      page.value = 1
      mode.value = 'userCreated'
    } else if (mode.value === 'password' && editingUser.value) {
      const { id, username } = editingUser.value
      await administrationApi.resetPassword(id, password)
      credentialResult.value = { username, password }
      mode.value = 'passwordReset'
    }
    clearPassword()
    await reconcile()
  } catch (cause) {
    dialogError.value = errorMessage(cause)
  } finally {
    saving.value = false
  }
}

async function accessSaved(user: CurrentUser) {
  editingUser.value = user
  users.value = users.value.map((item) => (item.id === user.id ? { ...item, ...user } : item))
  if (!canEdit.value) await router.replace({ name: 'profile' })
}

async function act(user: CurrentUser, action: 'status' | 'delete') {
  try {
    await ElMessageBox.confirm(
      action === 'delete'
        ? '确定永久删除「' +
            user.username +
            '」？账号、授权及其满意堡账号、盘点记录和台账将被移除，此操作不可撤销。'
        : user.enabled
          ? `确定封禁「${user.username}」？封禁会使该用户已有登录失效。`
          : `确定解封「${user.username}」？`,
      action === 'delete' ? '删除用户' : '调整账号状态',
      {
        confirmButtonText: action === 'delete' ? '确认删除' : '确定',
        cancelButtonText: '取消',
        type: 'warning',
      },
    )
  } catch {
    return
  }
  saving.value = true
  error.value = ''
  try {
    if (action === 'delete') {
      await administrationApi.deleteUser(user.id)
      if (users.value.length === 1 && page.value > 1) page.value -= 1
    } else await administrationApi.updateUserStatus(user.id, !user.enabled)
    ElMessage.success(action === 'delete' ? '用户已删除' : '账号状态已更新')
    await reconcile()
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    saving.value = false
  }
}

onMounted(load)
onBeforeUnmount(() => activeListRequest?.abort())
</script>

<template>
  <AppShell>
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="page-alert"
    />
    <section class="surface table-surface users-surface" aria-label="用户管理" :aria-busy="loading">
      <form class="table-toolbar" @submit.prevent="search">
        <div class="search-controls">
          <ElInput
            v-model="query"
            placeholder="搜索用户名"
            aria-label="搜索用户名"
            maxlength="100"
            clearable
          />
          <ElButton native-type="submit" :loading="loading" :disabled="saving"
            >搜索</ElButton
          >
        </div>
        <ElButton
          v-if="canEdit"
          type="primary"
          :disabled="loading || saving"
          @click="open('create')"
          >创建用户</ElButton
        >
      </form>
      <p v-if="loading" class="loading-label" role="status">正在加载用户…</p>
      <div class="table-scroll mobile-record-scroll">
        <table class="users-table mobile-record-list" role="table">
          <caption class="sr-only">
            工作空间用户列表
          </caption>
          <thead role="rowgroup">
            <tr role="row">
              <th role="columnheader" scope="col">用户</th>
              <th role="columnheader" scope="col">角色</th>
              <th role="columnheader" scope="col" class="status-column">状态</th>
              <th role="columnheader" v-if="auth.user?.superAdmin" scope="col">账号归属</th>
              <th role="columnheader" v-if="canEdit" scope="col" class="actions-column">操作</th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="user in users" :key="user.id">
              <td role="cell" data-mobile="title">
                <div class="user-cell"><strong>{{ user.username }}</strong></div>
              </td>
              <td role="cell" data-mobile="field" data-label="角色">
                <div class="tag-list">
                  <ElTag
                    v-for="role in user.roles"
                    :key="role"
                    effect="plain"
                    >{{ roleName(user, role) }}</ElTag
                  >
                </div>
              </td>
              <td role="cell" class="status-column" data-mobile="field" data-label="状态">
                <ElTag
                  :type="user.enabled ? 'success' : 'danger'"
                  effect="light"
                  >{{ user.enabled ? '正常' : '已封禁' }}</ElTag
                >
              </td>
              <td role="cell" v-if="auth.user?.superAdmin" data-mobile="field" data-label="账号归属">
                <div v-if="user.owner" class="user-cell">{{ user.owner.username }}</div>
                <span v-else class="muted">{{ user.superAdmin ? '—' : '未分配' }}</span>
              </td>
              <td role="cell" v-if="canEdit" class="actions-column" data-mobile="actions">
                <div v-if="manageable(user)" class="row-actions">
                  <ElButton
                    link
                    type="primary"
                    :disabled="saving || loading"
                    @click="open('access', user)"
                    >角色与权限</ElButton
                  >
                  <ElButton
                    v-if="auth.user?.superAdmin && !user.permissions.includes(userManagementPermission)"
                    link
                    type="primary"
                    :disabled="saving || loading"
                    @click="openOwner(user)"
                  >修改归属</ElButton>
                  <ElButton
                    link
                    type="primary"
                    :disabled="saving || loading"
                    @click="open('password', user)"
                    >重置密码</ElButton
                  >
                  <ElButton
                    link
                    :type="user.enabled ? 'danger' : 'primary'"
                    :disabled="saving || loading"
                    @click="act(user, 'status')"
                    >{{ user.enabled ? '封禁' : '解封' }}</ElButton
                  >
                  <ElButton
                    link
                    type="danger"
                    :disabled="saving || loading"
                    @click="act(user, 'delete')"
                    >删除</ElButton
                  >
                </div>
                <span v-else class="muted">{{
                  user.superAdmin ? '—' : '超出当前管理权限'
                }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <ElEmpty
        v-if="!users.length"
        :description="
          error ? '加载失败，请重新搜索' : loading ? '正在加载' : '没有找到用户'
        "
        :image-size="64"
      />
      <div class="table-pagination">
        <ElPagination
          v-model:current-page="page"
          :total="total"
          :page-size="20"
          layout="prev, pager, next"
          :disabled="loading || saving"
          @current-change="load"
        />
      </div>
    </section>
    <ElDialog
      v-model="dialogOpen"
      class="responsive-dialog management-dialog"
      :title="mode ? dialogTitles[mode] : ''"
      width="min(520px, 92vw)"
      :close-on-click-modal="!saving"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      @close="clearDialogSecrets"
    >
      <ElAlert
        v-if="dialogError"
        :title="dialogError"
        type="error"
        :closable="false"
        class="page-alert"
      />
      <UserAccessEditor
        v-if="mode === 'access' && editingUser"
        :key="editingUser.id"
        :user="editingUser"
        @saved="accessSaved"
        @busy="saving = $event"
      />
      <div v-else-if="credentialResult && (mode === 'userCreated' || mode === 'passwordReset')" class="account-form dialog-form">
        <div
          v-for="field in [
            { label: '用户名', value: credentialResult.username },
            { label: '密码', value: credentialResult.password },
          ]"
          :key="field.label"
          role="group"
          :aria-label="field.label"
        >
          <span>{{ field.label }}</span>
          <div class="credential-value">
            <ElTag type="success" effect="plain">{{ field.value }}</ElTag>
            <ElButton type="primary" size="small" :aria-label="`复制${field.label}`" @click="copyCredential(field.value, $event)">
              复制
            </ElButton>
          </div>
        </div>
        <div class="form-actions">
          <ElButton type="primary" @click="mode = null">关闭</ElButton>
        </div>
      </div>
      <form
        v-else-if="mode === 'owner'"
        class="account-form dialog-form"
        aria-label="修改账号归属"
        @submit.prevent="saveOwner"
      >
        <div class="owner-field">
          <label for="account-owner">归属</label>
          <ElSelect
            id="account-owner"
            v-model="selectedOwnerId"
            :disabled="saving"
            filterable
            placeholder="选择管理员"
          >
            <ElOption
              v-if="editingUser?.owner && !eligibleOwners.some(owner => owner.id === editingUser?.owner?.id)"
              :label="editingUser.owner.username"
              :value="editingUser.owner.id"
              disabled
            />
            <ElOption
              v-for="owner in eligibleOwners"
              :key="owner.id"
              :value="owner.id"
              :label="owner.username"
            />
          </ElSelect>
        </div>
        <div class="form-actions">
          <ElButton :disabled="saving" @click="mode = null">取消</ElButton>
          <ElButton
            type="primary"
            native-type="submit"
            :loading="saving"
            :disabled="selectedOwnerId === null || selectedOwnerId === editingUser?.owner?.id"
          >保存归属</ElButton>
        </div>
      </form>
      <form
        v-else-if="mode === 'create' || mode === 'password'"
        class="account-form dialog-form"
        :aria-label="mode === 'create' ? '创建用户' : '重置用户密码'"
        @submit.prevent="submit"
      >
        <template v-if="mode === 'create'">
          <label
            >用户名<input
              v-model.trim="form.username"
              required
              maxlength="254"
              autocomplete="off"
              :disabled="saving"
          /></label>
          <div v-if="assignableRoles.length" class="initial-role-field">
            <label for="initial-roles">初始角色</label>
            <ElSelect
              id="initial-roles"
              v-model="form.roleIds"
              placeholder="选择角色"
              placement="top-start"
              multiple
              filterable
              clearable
              :disabled="saving"
            >
              <ElOption v-for="role in assignableRoles" :key="role.id" :label="role.name" :value="role.id" />
            </ElSelect>
          </div>
        </template>
        <div class="password-field">
          <div class="password-label">
            <label for="user-password">{{ mode === 'create' ? '初始密码' : '新密码' }}</label>
            <ElButton link type="primary" :disabled="saving" @click="generatePassword">
              随机密码
            </ElButton>
          </div>
          <input
            id="user-password"
            v-model="form.password"
            :type="showGeneratedPassword ? 'text' : 'password'"
            required
            minlength="12"
            maxlength="128"
            autocomplete="new-password"
            :disabled="saving"
            @input="showGeneratedPassword = false"
          />
        </div>
        <label
          >确认密码<input
            v-model="form.confirmation"
            type="password"
            required
            minlength="12"
            maxlength="128"
            autocomplete="new-password"
            :disabled="saving"
        /></label>
        <div class="form-actions">
          <ElButton :disabled="saving" @click="mode = null">取消</ElButton>
          <ElButton
            type="primary"
            native-type="submit"
            :loading="saving"
            >{{ mode === 'create' ? '确认创建' : '确认重置' }}</ElButton
          >
        </div>
      </form>
    </ElDialog>
  </AppShell>
</template>

<style scoped>
.users-surface {
  margin-top: 20px;
}

.credential-value {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}

.credential-value .el-tag {
  min-width: 0;
  height: auto;
  min-height: 24px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  user-select: text;
}

.credential-value .el-button {
  flex-shrink: 0;
  height: 24px;
  margin-top: 0;
}

.owner-field,
.initial-role-field {
  display: grid;
  gap: 8px;
}

.owner-field label {
  font-size: 15px;
}

.password-field {
  display: grid;
  gap: 8px;
}

.password-label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.password-label .el-button {
  height: 32px;
  margin-top: 0;
}

@media (max-width: 760px) {
  .users-surface .table-toolbar { gap: 12px; padding: 16px; }
  .users-surface .search-controls { width: 100%; }
  .users-surface .search-controls .el-input { flex: 1; min-width: 0; }
  .users-surface .table-toolbar > .el-button { width: 100%; }
  .users-surface .table-toolbar .el-button,
  .users-surface .search-controls :deep(.el-input__wrapper) { min-height: 44px; }
  .search-controls :deep(.el-input__inner) { font-size: 16px; }
  .users-surface .row-actions { justify-content: flex-start; flex-wrap: wrap; gap: 0 12px; }
  .users-surface .row-actions .el-button + .el-button { margin-left: 0; }
  .users-surface .table-pagination { max-width: 100%; overflow-x: auto; justify-content: safe center; padding: 12px; }
  .credential-value { align-items: flex-start; }
  .password-label .el-button { min-height: 44px; }
}
</style>
