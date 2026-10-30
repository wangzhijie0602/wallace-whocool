<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElDialog,
  ElEmpty,
  ElInput,
  ElMessage,
  ElMessageBox,
  ElPagination,
  ElTag,
} from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import UserAccessEditor from '../components/UserAccessEditor.vue'
import { administrationApi } from '../api/administration'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'
import type { CurrentUser, Role } from '../types/auth'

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
const mode = ref<'create' | 'access' | 'password' | null>(null)
const form = reactive({
  email: '',
  displayName: '',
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
const canEdit = computed(() => auth.can('users:write'))
const assignableRoles = computed(() =>
  roles.value.filter(
    (role) =>
      role.code !== 'SUPER_ADMIN' &&
      (auth.user?.superAdmin || role.code !== 'ADMIN'),
  ),
)
const roleLabel = (code: string) =>
  roles.value.find((role) => role.code === code)?.name ||
  { SUPER_ADMIN: '超级管理员', ADMIN: '管理员', USER: '普通用户' }[code] ||
  code
const manageable = (user: CurrentUser) =>
  canEdit.value &&
  !user.superAdmin &&
  !user.roles.includes('SUPER_ADMIN') &&
  (auth.user?.superAdmin || !user.roles.includes('ADMIN'))

async function load() {
  loading.value = true
  error.value = ''
  try {
    const result = await administrationApi.users(page.value, query.value)
    users.value = result.data.items
    total.value = result.data.total
    if (canEdit.value) roles.value = (await administrationApi.roles()).data
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  void load()
}

function open(
  kind: 'create' | 'access' | 'password',
  user: CurrentUser | null = null,
) {
  editingUser.value = user
  dialogError.value = ''
  form.email = ''
  form.displayName = ''
  form.password = ''
  form.confirmation = ''
  form.roleIds = roles.value
    .filter((role) => role.code === 'USER')
    .map((role) => role.id)
  mode.value = kind
}

async function reconcile() {
  await auth.refresh()
  if (auth.can('users:read')) await load()
  else await router.replace({ name: 'profile' })
}

async function submit() {
  if (form.password !== form.confirmation) {
    dialogError.value = '两次输入的密码不一致。'
    return
  }
  saving.value = true
  dialogError.value = ''
  try {
    if (mode.value === 'create') {
      await administrationApi.createUser({
        email: form.email,
        displayName: form.displayName,
        password: form.password,
        roleIds: form.roleIds,
      })
      ElMessage.success('用户已创建')
      page.value = 1
    } else if (editingUser.value) {
      await administrationApi.resetPassword(editingUser.value.id, form.password)
      ElMessage.success('密码已重置，该用户已有登录已失效')
    }
    mode.value = null
    form.password = ''
    form.confirmation = ''
    await reconcile()
  } catch (cause) {
    dialogError.value = errorMessage(cause)
  } finally {
    saving.value = false
  }
}

async function accessSaved(user: CurrentUser) {
  editingUser.value = user
  users.value = users.value.map((item) => (item.id === user.id ? user : item))
  if (!auth.can('users:read')) await router.replace({ name: 'profile' })
}

async function act(user: CurrentUser, action: 'status' | 'delete') {
  try {
    await ElMessageBox.confirm(
      action === 'delete'
        ? '确定永久删除「' +
            user.displayName +
            '」？账号、授权及其满意堡账号、盘点记录和台账将被移除，此操作不可撤销。'
        : '确定' +
            (user.enabled ? '封禁' : '解封') +
            '「' +
            user.displayName +
            '」？封禁会使该用户已有登录失效。',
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
</script>

<template>
  <AppShell>
    <section class="page-heading">
      <p class="eyebrow">账号与访问</p>
      <h1>用户管理</h1>
      <p class="description">
        创建用户、维护授权与登录安全。内置 admin 负责管理其他管理员。
      </p>
    </section>
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="page-alert"
    />
    <section class="surface table-surface" :aria-busy="loading">
      <form class="table-toolbar" @submit.prevent="search">
        <h2>
          全部用户 <span class="count-label">{{ total }}</span>
        </h2>
        <div class="search-controls">
          <ElInput
            v-model="query"
            placeholder="搜索姓名或登录账号"
            aria-label="搜索姓名或登录账号"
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
      <div class="table-scroll">
        <table class="users-table">
          <caption class="sr-only">
            工作空间用户列表
          </caption>
          <thead>
            <tr>
              <th scope="col">用户</th>
              <th scope="col">角色</th>
              <th scope="col">状态</th>
              <th scope="col">创建时间</th>
              <th v-if="canEdit" scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="user in users" :key="user.id">
              <td>
                <div class="user-cell">
                  <strong>{{ user.displayName }}</strong
                  ><small>{{ user.email || user.username }}</small
                  ><small v-if="user.superAdmin">固定登录名：admin</small>
                </div>
              </td>
              <td>
                <div class="tag-list">
                  <ElTag
                    v-for="role in user.roles"
                    :key="role"
                    effect="plain"
                    >{{ roleLabel(role) }}</ElTag
                  >
                </div>
              </td>
              <td>
                <ElTag
                  :type="user.enabled ? 'success' : 'danger'"
                  effect="light"
                  >{{ user.enabled ? '正常' : '已封禁' }}</ElTag
                >
              </td>
              <td>
                {{ new Date(user.createdAt).toLocaleDateString('zh-CN') }}
              </td>
              <td v-if="canEdit">
                <div v-if="manageable(user)" class="row-actions">
                  <ElButton
                    link
                    type="primary"
                    :disabled="saving || loading"
                    @click="open('access', user)"
                    >角色与权限</ElButton
                  >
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
                  user.superAdmin ? '内置账号，受保护' : '仅超级管理员可管理'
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
      :title="
        mode === 'create'
          ? '创建用户'
          : mode === 'password'
            ? '重置用户密码'
            : '用户角色与权限'
      "
      width="min(520px, 92vw)"
      :close-on-click-modal="!saving"
      :close-on-press-escape="!saving"
      :show-close="!saving"
    >
      <p v-if="editingUser" class="description">
        {{ editingUser.displayName }} ·
        {{ editingUser.email || editingUser.username }}
      </p>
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
      <form
        v-else
        class="account-form dialog-form"
        :aria-label="mode === 'create' ? '创建用户' : '重置用户密码'"
        @submit.prevent="submit"
      >
        <template v-if="mode === 'create'">
          <label
            >显示名称<input
              v-model="form.displayName"
              required
              minlength="2"
              maxlength="40"
              autocomplete="off"
              :disabled="saving"
          /></label>
          <label
            >邮箱<input
              v-model="form.email"
              required
              type="email"
              maxlength="254"
              autocomplete="off"
              :disabled="saving"
          /></label>
          <fieldset class="checkbox-stack" :disabled="saving">
            <legend>初始角色</legend>
            <label
              v-for="role in assignableRoles"
              :key="role.id"
              class="checkbox-option"
            >
              <input
                v-model="form.roleIds"
                type="checkbox"
                :value="role.id"
              /><span>{{ role.name }}</span>
            </label>
          </fieldset>
        </template>
        <p v-if="mode === 'password'" class="muted">
          重置后该用户的所有已有登录都会失效，请将新密码告知本人。
        </p>
        <label
          >{{ mode === 'create' ? '初始密码' : '新密码'
          }}<input
            v-model="form.password"
            type="password"
            required
            minlength="12"
            maxlength="128"
            autocomplete="new-password"
            :disabled="saving"
        /></label>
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
            :disabled="mode === 'create' && !form.roleIds.length"
            >{{ mode === 'create' ? '确认创建' : '确认重置' }}</ElButton
          >
        </div>
      </form>
    </ElDialog>
  </AppShell>
</template>
