<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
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
import { administrationApi } from '../api/administration'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'
import type { CurrentUser, Role } from '../types/auth'

const auth = useAuthStore()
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
const selectedRoleIds = ref<number[]>([])
const dialogOpen = computed({
  get: () => editingUser.value !== null,
  set: (value: boolean) => {
    if (!value) editingUser.value = null
  },
})
const canEdit = computed(() => auth.can('users:write'))
const roleLabel = (code: string) =>
  roles.value.find((role) => role.code === code)?.name ||
  (code === 'ADMIN' ? '管理员' : '普通用户')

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

function editRoles(user: CurrentUser) {
  selectedRoleIds.value = roles.value
    .filter((role) => user.roles.includes(role.code))
    .map((role) => role.id)
  dialogError.value = ''
  editingUser.value = user
}

async function saveRoles() {
  if (!editingUser.value) return
  saving.value = true
  dialogError.value = ''
  try {
    await administrationApi.updateUserRoles(
      editingUser.value.id,
      selectedRoleIds.value,
    )
    editingUser.value = null
    ElMessage.success('角色已更新')
    await auth.refresh()
    if (auth.can('users:read')) await load()
  } catch (cause) {
    dialogError.value = errorMessage(cause)
  } finally {
    saving.value = false
  }
}

async function changeStatus(user: CurrentUser) {
  try {
    await ElMessageBox.confirm(
      `确定${user.enabled ? '禁用' : '启用'}「${user.displayName}」的账号？`,
      '调整账号状态',
      { confirmButtonText: '确定', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  saving.value = true
  error.value = ''
  try {
    await administrationApi.updateUserStatus(user.id, !user.enabled)
    ElMessage.success('账号状态已更新')
    await auth.refresh()
    if (auth.can('users:read')) await load()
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
      <p class="description">管理工作空间中的用户账号和角色。</p>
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
        <div>
          <h2>
            全部用户
            <span class="count-label">{{ total }}</span>
          </h2>
        </div>
        <div class="search-controls">
          <ElInput
            v-model="query"
            placeholder="搜索姓名或登录账号"
            aria-label="搜索姓名或登录账号"
            maxlength="100"
            clearable
          />
          <ElButton native-type="submit" :loading="loading">搜索</ElButton>
        </div>
      </form>
      <p v-if="loading" class="loading-label" role="status">正在加载用户…</p>
      <div class="table-scroll">
        <table class="users-table">
          <caption class="sr-only">工作空间用户列表</caption>
          <thead>
            <tr>
              <th scope="col">用户</th>
              <th scope="col">角色</th>
              <th scope="col">状态</th>
              <th scope="col">注册时间</th>
              <th v-if="canEdit" scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="user in users" :key="user.id">
              <td>
                <div class="user-cell">
                  <strong>{{ user.displayName }}</strong>
                  <small>{{ user.email || user.username }}</small>
                </div>
              </td>
              <td>
                <div class="tag-list">
                  <ElTag v-for="role in user.roles" :key="role" effect="plain">
                    {{ roleLabel(role) }}
                  </ElTag>
                </div>
              </td>
              <td>
                <ElTag :type="user.enabled ? 'success' : 'info'" effect="light">
                  {{ user.enabled ? '正常' : '已禁用' }}
                </ElTag>
              </td>
              <td>
                {{ new Date(user.createdAt).toLocaleDateString('zh-CN') }}
              </td>
              <td v-if="canEdit">
                <div class="row-actions">
                  <ElButton
                    link
                    type="primary"
                    :disabled="saving || loading"
                    @click="editRoles(user)"
                  >
                    设置角色
                  </ElButton>
                  <ElButton
                    link
                    :type="user.enabled ? 'danger' : 'primary'"
                    :disabled="saving || loading"
                    @click="changeStatus(user)"
                  >
                    {{ user.enabled ? '禁用' : '启用' }}
                  </ElButton>
                </div>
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
          :disabled="loading"
          @current-change="load"
        />
      </div>
    </section>
    <ElDialog
      v-model="dialogOpen"
      title="设置用户角色"
      width="min(440px, 92vw)"
      :close-on-click-modal="!saving"
      :close-on-press-escape="!saving"
      :show-close="!saving"
    >
      <p class="description">
        {{ editingUser?.displayName }} ·
        {{ editingUser?.email || editingUser?.username }}
      </p>
      <ElAlert
        v-if="dialogError"
        :title="dialogError"
        type="error"
        :closable="false"
        class="page-alert"
      />
      <fieldset class="checkbox-stack" :disabled="saving">
        <legend class="sr-only">用户角色</legend>
        <label v-for="role in roles" :key="role.id" class="checkbox-option">
          <input v-model="selectedRoleIds" type="checkbox" :value="role.id" />
          <span>{{ role.name }}</span>
        </label>
      </fieldset>
      <template #footer>
        <ElButton :disabled="saving" @click="dialogOpen = false">取消</ElButton>
        <ElButton
          type="primary"
          :loading="saving"
          :disabled="selectedRoleIds.length === 0"
          @click="saveRoles"
        >
          保存角色
        </ElButton>
      </template>
    </ElDialog>
  </AppShell>
</template>
